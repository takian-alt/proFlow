package com.neuroflow.app.data.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** Pure lightweight event record so interval reconstruction is 100% JVM unit-testable. */
data class RawUsageEvent(
    val packageName: String,
    val timestampMillis: Long,
    val isForeground: Boolean,
    val isBackgroundOrStop: Boolean
)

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
        const val MIN_BLIP_MS = 3_000L
        const val MAX_UNCLOSED_TAIL_MS = 30 * 60_000L
        const val UNCLASSIFIED_CANDIDATE_MIN_MINUTES = 15

        private val SYSTEM_IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.oneplus.launcher",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending"
        )

        /**
         * Pure deterministic interval reconstructor from ordered UsageEvents.
         * Ignores < 3s micro-blips, caps unclosed tails conservatively at 30 minutes,
         * and merges gaps <= 10s within the same app.
         */
        fun reconstructIntervals(
            events: List<RawUsageEvent>,
            windowStartMillis: Long,
            windowEndMillis: Long,
            excludedPackages: Set<String>
        ): Map<String, List<Pair<Long, Long>>> {
            if (events.isEmpty() || windowEndMillis <= windowStartMillis) return emptyMap()
            val sorted = events
                .filter { it.timestampMillis in windowStartMillis..windowEndMillis }
                .sortedBy { it.timestampMillis }

            var activePkg: String? = null
            var activeStart: Long = 0L
            val perPackage = linkedMapOf<String, MutableList<Pair<Long, Long>>>()

            fun closeActive(endMs: Long) {
                val pkg = activePkg ?: return
                val clampedEnd = endMs.coerceIn(activeStart, windowEndMillis)
                if (pkg !in excludedPackages && (clampedEnd - activeStart) >= MIN_BLIP_MS) {
                    perPackage.getOrPut(pkg) { mutableListOf() }.add(activeStart to clampedEnd)
                }
                activePkg = null
                activeStart = 0L
            }

            for (ev in sorted) {
                when {
                    ev.isForeground -> {
                        if (activePkg != null && activePkg != ev.packageName) {
                            closeActive(ev.timestampMillis)
                        }
                        if (activePkg == null) {
                            activePkg = ev.packageName
                            activeStart = ev.timestampMillis
                        }
                    }
                    ev.isBackgroundOrStop -> {
                        if (activePkg == ev.packageName) {
                            closeActive(ev.timestampMillis)
                        }
                    }
                }
            }

            // Cap unclosed foreground tail conservatively at 30 minutes or windowEnd
            if (activePkg != null) {
                val tailEnd = minOf(windowEndMillis, activeStart + MAX_UNCLOSED_TAIL_MS)
                closeActive(tailEnd)
            }

            // Merge adjacent intervals for each package if gap <= 10 seconds
            return perPackage.mapValues { (_, list) ->
                val merged = mutableListOf<Pair<Long, Long>>()
                for ((s, e) in list.sortedBy { it.first }) {
                    val last = merged.lastOrNull()
                    if (last != null && s <= last.second + 10_000L) {
                        merged[merged.lastIndex] = last.first to maxOf(last.second, e)
                    } else {
                        merged.add(s to e)
                    }
                }
                merged
            }
        }

        fun buildSnapshotsForDay(
            epochDay: Long,
            intervalsByPackage: Map<String, List<Pair<Long, Long>>>,
            rulesByPackage: Map<String, AppCategoryRuleEntity>,
            prefs: UserPreferences,
            labelResolver: (String) -> String,
            nowMillis: Long,
            zoneId: ZoneId
        ): List<DailyAppUsageSnapshotEntity> {
            val distracting = prefs.distractingPackages.ifEmpty { BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES }
            val peakStart = (if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart).coerceIn(0, 23)
            val peakEnd = (if (prefs.effectivePeakEnd in 0..23) prefs.effectivePeakEnd else prefs.peakEnergyEnd).coerceIn(0, 23)

            val snapshots = mutableListOf<DailyAppUsageSnapshotEntity>()
            for ((pkg, spans) in intervalsByPackage) {
                val rule = rulesByPackage[pkg]
                if (rule?.bucket == "IGNORED") continue

                val totalMs = spans.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
                val totalMinutes = (totalMs / 60_000L).toInt()
                if (totalMinutes <= 0) continue

                val resolvedBucket = when {
                    rule != null -> rule.bucket
                    pkg in distracting -> TimeBucket.WASTED_LEAK.code
                    totalMinutes >= UNCLASSIFIED_CANDIDATE_MIN_MINUTES -> "UNCLASSIFIED"
                    else -> continue // Skip minor incidental system/utility usage < 15m
                }

                val peakMs = spans.sumOf { (s, e) ->
                    val midHour = Instant.ofEpochMilli((s + e) / 2L).atZone(zoneId).hour
                    val inPeak = if (peakStart <= peakEnd) midHour in peakStart until peakEnd else (midHour >= peakStart || midHour < peakEnd)
                    if (inPeak) (e - s).coerceAtLeast(0L) else 0L
                }
                val peakMinutes = (peakMs / 60_000L).toInt()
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
            return snapshots
        }
    }

    /**
     * Lazily refreshes Today's app usage snapshot (throttled to once per 2 min unless [force] is true)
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
            val rawEvents = queryRawUsageEvents(usm, dayStart, queryEnd)
            val intervalsByPkg = reconstructIntervals(
                events = rawEvents,
                windowStartMillis = dayStart,
                windowEndMillis = queryEnd,
                excludedPackages = excluded
            )
            val snapshots = buildSnapshotsForDay(
                epochDay = epochDay,
                intervalsByPackage = intervalsByPkg,
                rulesByPackage = rulesByPkg,
                prefs = prefs,
                labelResolver = ::resolveAppLabel,
                nowMillis = nowMillis,
                zoneId = zoneId
            )

            if (snapshots.isNotEmpty()) {
                snapshotDao.upsertAll(snapshots)
            }
        }
    }

    private fun queryRawUsageEvents(
        usm: UsageStatsManager,
        startMillis: Long,
        endMillis: Long
    ): List<RawUsageEvent> {
        if (endMillis <= startMillis) return emptyList()
        val result = mutableListOf<RawUsageEvent>()
        runCatching {
            val usageEvents = usm.queryEvents(startMillis, endMillis)
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                val pkg = event.packageName ?: continue
                @Suppress("DEPRECATION")
                val isFg = event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                @Suppress("DEPRECATION")
                val isBg = event.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND ||
                    event.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                    event.eventType == UsageEvents.Event.ACTIVITY_STOPPED ||
                    event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                if (isFg || isBg) {
                    result.add(
                        RawUsageEvent(
                            packageName = pkg,
                            timestampMillis = event.timeStamp,
                            isForeground = isFg,
                            isBackgroundOrStop = isBg
                        )
                    )
                }
            }
        }
        return result
    }

    private fun buildExcludedPackages(): Set<String> {
        val excluded = SYSTEM_IGNORED_PACKAGES.toMutableSet()
        excluded.add(context.packageName)
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolveInfo = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            resolveInfo?.activityInfo?.packageName?.let { excluded.add(it) }
        }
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
