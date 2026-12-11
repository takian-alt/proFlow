package com.neuroflow.app.data.usage

import android.app.KeyguardManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.timeusage.TimeBucket
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DailyAppUsageSyncService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val snapshotDao: DailyAppUsageSnapshotDao,
    private val appRuleDao: AppCategoryRuleDao,
    private val preferencesDataStore: UserPreferencesDataStore
) {
    private val lastTodaySyncMillis = AtomicLong(0L)

    companion object {
        const val MIN_TODAY_SYNC_INTERVAL_MS = 2 * 60_000L
        const val MIN_BLIP_MS = UsageTimelineAnalyzer.MIN_BLIP_MS
        const val MAX_UNCLOSED_TAIL_MS = UsageTimelineAnalyzer.DEFAULT_MAX_UNCLOSED_TAIL_MS
        const val UNCLASSIFIED_CANDIDATE_MIN_MINUTES = 15

        private val SYSTEM_IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending"
        )

        /**
         * Pure deterministic interval reconstructor from ordered [RawUsageEvent]s.
         * Delegates to [UsageTimelineAnalyzer.reconstructIntervals] so global screen-off/lock
         * events, multi-activity component transitions, pre-window midnight seeding, blip
         * filtering (< 3s), and <= 10s gap merging stay consistent across the entire app.
         */
        fun reconstructIntervals(
            events: List<RawUsageEvent>,
            windowStartMillis: Long,
            windowEndMillis: Long,
            excludedPackages: Set<String>,
            maxUnclosedTailMillis: Long = MAX_UNCLOSED_TAIL_MS,
            isScreenCurrentlyActive: Boolean = true
        ): Map<String, List<Pair<Long, Long>>> = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            excludedPackages = excludedPackages,
            maxUnclosedTailMillis = maxUnclosedTailMillis,
            isScreenCurrentlyActive = isScreenCurrentlyActive
        )

        fun buildSnapshotsForDay(
            epochDay: Long,
            intervalsByPackage: Map<String, List<Pair<Long, Long>>>,
            rulesByPackage: Map<String, AppCategoryRuleEntity>,
            prefs: UserPreferences,
            labelResolver: (String) -> String,
            nowMillis: Long,
            zoneId: ZoneId,
            fallbackAggregatedMillisByPackage: Map<String, Long> = emptyMap()
        ): List<DailyAppUsageSnapshotEntity> {
            val distracting = prefs.distractingPackages.ifEmpty { BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES }
            val peakStart = (if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart).coerceIn(0, 23)
            val peakEnd = (if (prefs.effectivePeakEnd in 0..23) prefs.effectivePeakEnd else prefs.peakEnergyEnd).coerceIn(0, 23)

            val snapshots = mutableListOf<DailyAppUsageSnapshotEntity>()
            val processedPackages = mutableSetOf<String>()

            for ((pkg, spans) in intervalsByPackage) {
                processedPackages.add(pkg)
                val rule = rulesByPackage[pkg]
                if (rule?.bucket == "IGNORED") continue

                val totalMs = spans.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
                val totalMinutes = UsageTimelineAnalyzer.roundToAccurateMinutes(totalMs)
                if (totalMinutes <= 0) continue

                val resolvedBucket = when {
                    rule != null -> rule.bucket
                    pkg in distracting -> TimeBucket.WASTED_LEAK.code
                    totalMinutes >= UNCLASSIFIED_CANDIDATE_MIN_MINUTES -> "UNCLASSIFIED"
                    else -> continue // Skip minor incidental utility usage < 15m
                }

                val peakMs = spans.sumOf { (s, e) ->
                    val midHour = Instant.ofEpochMilli((s + e) / 2L).atZone(zoneId).hour
                    val inPeak = if (peakStart <= peakEnd) midHour in peakStart until peakEnd else (midHour >= peakStart || midHour < peakEnd)
                    if (inPeak) (e - s).coerceAtLeast(0L) else 0L
                }
                val peakMinutes = UsageTimelineAnalyzer.roundToAccurateMinutes(peakMs).coerceAtMost(totalMinutes)
                val intervalsJson = JSONArray().apply {
                    spans.forEach { (s, e) ->
                        put(JSONArray().apply {
                            put(s)
                            put(e)
                        })
                    }
                }.toString()

                val label = rule?.appLabel?.takeIf { it.isNotBlank() } ?: labelResolver(pkg)
                snapshots.add(
                    DailyAppUsageSnapshotEntity(
                        id = "${epochDay}_${pkg}",
                        epochDay = epochDay,
                        packageName = pkg,
                        appLabel = label,
                        bucket = resolvedBucket,
                        totalDurationMinutes = totalMinutes,
                        peakWindowMinutes = peakMinutes,
                        intervalsJson = intervalsJson,
                        syncedAtMillis = nowMillis
                    )
                )
            }

            // Ring-buffer fallback: if raw UsageEvents were purged by Android/OEM for an older day,
            // fall back to INTERVAL_DAILY aggregated totals for packages not already reconstructed.
            for ((pkg, totalMs) in fallbackAggregatedMillisByPackage) {
                if (pkg in processedPackages) continue
                val rule = rulesByPackage[pkg]
                if (rule?.bucket == "IGNORED") continue

                val totalMinutes = UsageTimelineAnalyzer.roundToAccurateMinutes(totalMs)
                if (totalMinutes <= 0) continue

                val resolvedBucket = when {
                    rule != null -> rule.bucket
                    pkg in distracting -> TimeBucket.WASTED_LEAK.code
                    totalMinutes >= UNCLASSIFIED_CANDIDATE_MIN_MINUTES -> "UNCLASSIFIED"
                    else -> continue
                }

                val label = rule?.appLabel?.takeIf { it.isNotBlank() } ?: labelResolver(pkg)
                snapshots.add(
                    DailyAppUsageSnapshotEntity(
                        id = "${epochDay}_${pkg}",
                        epochDay = epochDay,
                        packageName = pkg,
                        appLabel = label,
                        bucket = resolvedBucket,
                        totalDurationMinutes = totalMinutes,
                        peakWindowMinutes = 0,
                        intervalsJson = "[]",
                        syncedAtMillis = nowMillis
                    )
                )
            }

            return snapshots
        }
    }

    /**
     * Lazily refreshes Today's app usage snapshot (throttled to once per 2 min unless [forceToday] is true)
     * and backfills any un-snapshotted days within the last [lookbackDays] days.
     */
    suspend fun syncRecentDays(
        lookbackDays: Int = 7,
        forceToday: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (!BehavioralSupportService.hasUsagePermission(context)) return@withContext
        val nowMillis = System.currentTimeMillis()
        val lastSync = lastTodaySyncMillis.get()
        if (!forceToday && (nowMillis - lastSync) < MIN_TODAY_SYNC_INTERVAL_MS) {
            return@withContext
        }
        lastTodaySyncMillis.set(nowMillis)

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isScreenCurrentlyActive = (pm?.isInteractive ?: true) && !(km?.isKeyguardLocked ?: false)

        val prefs = preferencesDataStore.preferencesFlow.first()
        val rulesByPkg = appRuleDao.getAll().associateBy { it.packageName }
        val zoneId = ZoneId.systemDefault()
        val todayDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val excluded = buildExcludedPackages()

        for (offset in 0 until lookbackDays.coerceIn(1, 10)) {
            val targetDate = todayDate.minusDays(offset.toLong())
            val epochDay = targetDate.toEpochDay()
            val isToday = offset == 0

            // Skip past days that already have a final post-midnight snapshot
            val dayStart = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val dayEnd = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            if (!isToday) {
                val lastDaySync = snapshotDao.getLastSyncedAtForDay(epochDay)
                if (lastDaySync != null && lastDaySync >= dayEnd) continue
            }

            val queryEnd = if (isToday) nowMillis else dayEnd
            // Query 2 hours before midnight so sessions crossing midnight are accurately seeded
            val queryStartWithSeed = (dayStart - UsageTimelineAnalyzer.PRE_WINDOW_SEED_LOOKBACK_MS).coerceAtLeast(0L)
            val rawEvents = UsageTimelineAnalyzer.queryRawUsageEvents(usm, queryStartWithSeed, queryEnd)
            val intervalsByPkg = reconstructIntervals(
                events = rawEvents,
                windowStartMillis = dayStart,
                windowEndMillis = queryEnd,
                excludedPackages = excluded,
                maxUnclosedTailMillis = if (isToday && isScreenCurrentlyActive) {
                    UsageTimelineAnalyzer.LIVE_INTERACTIVE_MAX_TAIL_MS
                } else {
                    MAX_UNCLOSED_TAIL_MS
                },
                isScreenCurrentlyActive = isToday && isScreenCurrentlyActive
            )

            // If Android/OEM pruned raw UsageEvents for an older day, fall back to INTERVAL_DAILY totals
            val fallbackTotals = if (intervalsByPkg.isEmpty()) {
                UsageTimelineAnalyzer.queryAggregatedDailyFallbackMillis(usm, dayStart, queryEnd, excluded)
            } else {
                emptyMap()
            }

            val snapshots = buildSnapshotsForDay(
                epochDay = epochDay,
                intervalsByPackage = intervalsByPkg,
                rulesByPackage = rulesByPkg,
                prefs = prefs,
                labelResolver = ::resolveAppLabel,
                nowMillis = nowMillis,
                zoneId = zoneId,
                fallbackAggregatedMillisByPackage = fallbackTotals
            )

            if (isToday && (rawEvents.isNotEmpty() || fallbackTotals.isNotEmpty())) {
                // Clear stale Today rows (e.g. newly IGNORED apps) before upserting fresh snapshots
                snapshotDao.deleteForDay(epochDay)
            }
            if (snapshots.isNotEmpty()) {
                snapshotDao.upsertAll(snapshots)
            }
        }
    }

    private fun buildExcludedPackages(): Set<String> {
        val excluded = SYSTEM_IGNORED_PACKAGES.toMutableSet()
        excluded.add(context.packageName)
        excluded.addAll(UsageTimelineAnalyzer.resolveLauncherPackages(context))
        return excluded
    }

    private fun resolveAppLabel(packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        }.getOrElse {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
