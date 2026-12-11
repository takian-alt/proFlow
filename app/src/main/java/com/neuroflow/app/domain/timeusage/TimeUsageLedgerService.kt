package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.sleep.OvernightSleepDetector
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.ProtectedSlotClock
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

data class WindowBounds(
    val startMillis: Long,
    val endMillis: Long,
    val isTodayPartial: Boolean,
    val remainingTodayMinutes: Int,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val dayCount: Int
)

interface TimeUsageLedgerService {

    fun resolveWindow(
        selection: TimeRangeSelection,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        earliestRecordedEpochDay: Long? = null
    ): WindowBounds

    fun computePendingProtectedSlots(
        protectedSlots: List<ProtectedTimeSlot>,
        activityLogs: List<TimeActivityLogEntity>,
        epochDay: Long,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<PendingProtectedSlotItem>

    fun evaluateDueProtectedSlotPopup(
        protectedSlots: List<ProtectedTimeSlot>,
        activityLogs: List<TimeActivityLogEntity>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        snoozedRefIds: Set<String> = emptySet()
    ): PendingProtectedSlotItem?

    fun computeReport(
        selection: TimeRangeSelection,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        tasks: List<TaskEntity>,
        goals: List<GoalEntity> = emptyList(),
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        appUsageSnapshots: List<DailyAppUsageSnapshotEntity>,
        appCategoryRules: List<AppCategoryRuleEntity>,
        protectedSlots: List<ProtectedTimeSlot>,
        prefs: UserPreferences,
        activeFocusSession: FocusService.Companion.ActiveFocusSession? = null,
        weightedSmape: Float = 0f,
        smapeGrade: String = "Calibrating",
        planningCalibrationFactor: Float = 1.0f
    ): TimeUsageReport
}

@Singleton
class DefaultTimeUsageLedgerService @Inject constructor(
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService()
) : TimeUsageLedgerService {

    companion object {
        private const val PRIORITY_CONFIRMED_SLEEP_RECOVERY = 500
        private const val PRIORITY_WASTED_LEAK = 400
        private const val PRIORITY_DEEP_FOCUS = 300
        private const val PRIORITY_LIFE_ROUTINE = 200
        private const val PRIORITY_ESTIMATED_SLEEP = 100
        private const val PRIORITY_INVISIBLE = 0

        private const val MINUTE_MS = 60_000L
        private const val SLOT_POST_MIDNIGHT_GRACE_MS = 2 * 3_600_000L
        private val DAY_LABEL_FMT = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
        private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
    }

    private data class LedgerInterval(
        val startMillis: Long,
        val endMillis: Long,
        val bucket: TimeBucket,
        val priority: Int,
        val title: String,
        val groupKey: String,
        val sourceRef: LedgerBlockRef,
        val packageName: String? = null,
        val subtype: String = "",
        val notes: String = "",
        val isAutoSnapshot: Boolean = false,
        val isEstimated: Boolean = false
    )

    override fun resolveWindow(
        selection: TimeRangeSelection,
        nowMillis: Long,
        zoneId: ZoneId,
        earliestRecordedEpochDay: Long?
    ): WindowBounds {
        val todayDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val todayStart = todayDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val tomorrowStart = todayDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val remainingTodayMinutes = ((tomorrowStart - nowMillis).coerceAtLeast(0L) / MINUTE_MS).toInt()

        return when (selection.preset) {
            TimeRangePreset.TODAY -> WindowBounds(
                startMillis = todayStart,
                endMillis = maxOf(todayStart, nowMillis),
                isTodayPartial = true,
                remainingTodayMinutes = remainingTodayMinutes,
                startEpochDay = todayDate.toEpochDay(),
                endEpochDay = todayDate.toEpochDay(),
                dayCount = 1
            )

            TimeRangePreset.CUSTOM_DATE -> {
                val targetDay = selection.customEpochDay ?: todayDate.toEpochDay()
                val targetDate = LocalDate.ofEpochDay(targetDay)
                val isToday = targetDate == todayDate
                val start = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = if (isToday) {
                    maxOf(start, nowMillis)
                } else {
                    targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                }
                WindowBounds(
                    startMillis = start,
                    endMillis = end,
                    isTodayPartial = isToday,
                    remainingTodayMinutes = if (isToday) remainingTodayMinutes else 0,
                    startEpochDay = targetDay,
                    endEpochDay = targetDay,
                    dayCount = 1
                )
            }

            TimeRangePreset.SEVEN_DAYS -> {
                val startDate = todayDate.minusDays(6)
                val start = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = startDate.toEpochDay(),
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = 7
                )
            }

            TimeRangePreset.THIS_WEEK -> {
                val monday = todayDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val start = monday.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val days = (todayDate.toEpochDay() - monday.toEpochDay() + 1).toInt().coerceAtLeast(1)
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = monday.toEpochDay(),
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = days
                )
            }

            TimeRangePreset.THIS_MONTH -> {
                val firstOfMonth = todayDate.withDayOfMonth(1)
                val start = firstOfMonth.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val days = (todayDate.toEpochDay() - firstOfMonth.toEpochDay() + 1).toInt().coerceAtLeast(1)
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = firstOfMonth.toEpochDay(),
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = days
                )
            }

            TimeRangePreset.THIRTY_DAYS -> {
                val startDate = todayDate.minusDays(29)
                val start = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = startDate.toEpochDay(),
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = 30
                )
            }

            TimeRangePreset.PAST_X_DAYS -> {
                val n = selection.pastDaysCount.coerceIn(2, 365)
                val startDate = todayDate.minusDays((n - 1).toLong())
                val start = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = startDate.toEpochDay(),
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = n
                )
            }

            TimeRangePreset.ALL_TIME -> {
                val earliest = earliestRecordedEpochDay?.coerceAtMost(todayDate.toEpochDay())
                    ?: todayDate.toEpochDay()
                val startDate = LocalDate.ofEpochDay(earliest)
                val start = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val days = (todayDate.toEpochDay() - earliest + 1).toInt().coerceAtLeast(1)
                WindowBounds(
                    startMillis = start,
                    endMillis = maxOf(start, nowMillis),
                    isTodayPartial = true,
                    remainingTodayMinutes = remainingTodayMinutes,
                    startEpochDay = earliest,
                    endEpochDay = todayDate.toEpochDay(),
                    dayCount = days
                )
            }
        }
    }

    override fun computePendingProtectedSlots(
        protectedSlots: List<ProtectedTimeSlot>,
        activityLogs: List<TimeActivityLogEntity>,
        epochDay: Long,
        nowMillis: Long,
        zoneId: ZoneId
    ): List<PendingProtectedSlotItem> {
        val date = LocalDate.ofEpochDay(epochDay)
        val dayStartMillis = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val handledRefs = activityLogs.mapNotNull { it.sourceRefId }.toSet()

        return protectedSlots
            .filter { it.isEnabled && ProtectedSlotClock.occursOnDay(it, dayStartMillis) }
            .mapNotNull { slot ->
                val refId = "slot_${slot.id}_${epochDay}"
                if (refId in handledRefs) return@mapNotNull null
                val startMillis = dayStartMillis + slot.startMinuteOfDay * MINUTE_MS
                val endMillis = startMillis + slot.durationMinutes * MINUTE_MS
                if (startMillis > nowMillis) return@mapNotNull null
                val bufferEndMillis = endMillis + slot.recoveryBufferMinutes.coerceAtLeast(0) * MINUTE_MS
                PendingProtectedSlotItem(
                    slot = slot,
                    epochDay = epochDay,
                    startMillis = startMillis,
                    endMillis = endMillis,
                    bufferEndMillis = bufferEndMillis,
                    mappedBucket = TimeBucket.forProtectedSlotCategory(slot.category),
                    sourceRefId = refId
                )
            }
            .sortedByDescending { it.endMillis }
    }

    override fun evaluateDueProtectedSlotPopup(
        protectedSlots: List<ProtectedTimeSlot>,
        activityLogs: List<TimeActivityLogEntity>,
        nowMillis: Long,
        zoneId: ZoneId,
        snoozedRefIds: Set<String>
    ): PendingProtectedSlotItem? {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val todayEpoch = zdt.toLocalDate().toEpochDay()
        val todayPending = computePendingProtectedSlots(
            protectedSlots = protectedSlots,
            activityLogs = activityLogs,
            epochDay = todayEpoch,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        // Also check yesterday's late-night slots within 2h post-midnight grace
        val yesterdayPending = if (zdt.hour < 2) {
            computePendingProtectedSlots(
                protectedSlots = protectedSlots,
                activityLogs = activityLogs,
                epochDay = todayEpoch - 1,
                nowMillis = nowMillis,
                zoneId = zoneId
            ).filter { nowMillis <= it.endMillis + SLOT_POST_MIDNIGHT_GRACE_MS }
        } else {
            emptyList()
        }

        return (todayPending + yesterdayPending)
            .filter { item ->
                item.sourceRefId !in snoozedRefIds && nowMillis >= item.bufferEndMillis
            }
            .maxByOrNull { it.bufferEndMillis }
    }

    override fun computeReport(
        selection: TimeRangeSelection,
        nowMillis: Long,
        zoneId: ZoneId,
        tasks: List<TaskEntity>,
        goals: List<GoalEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        appUsageSnapshots: List<DailyAppUsageSnapshotEntity>,
        appCategoryRules: List<AppCategoryRuleEntity>,
        protectedSlots: List<ProtectedTimeSlot>,
        prefs: UserPreferences,
        activeFocusSession: FocusService.Companion.ActiveFocusSession?,
        weightedSmape: Float,
        smapeGrade: String,
        planningCalibrationFactor: Float
    ): TimeUsageReport {
        val earliestDay = resolveEarliestRecordedDay(
            prefs = prefs,
            tasks = tasks,
            timeSessions = timeSessions,
            sleepLogs = sleepLogs,
            activityLogs = activityLogs,
            snapshots = appUsageSnapshots,
            zoneId = zoneId
        )
        val bounds = resolveWindow(selection, nowMillis, zoneId, earliestDay)
        val windowDurationMinutes = ((bounds.endMillis - bounds.startMillis).coerceAtLeast(0L) / MINUTE_MS).toInt()

        val resolved = evaluateWindowCore(
            windowStartMillis = bounds.startMillis,
            windowEndMillis = bounds.endMillis,
            startEpochDay = bounds.startEpochDay,
            endEpochDay = bounds.endEpochDay,
            nowMillis = nowMillis,
            zoneId = zoneId,
            tasks = tasks,
            timeSessions = timeSessions,
            sleepLogs = sleepLogs,
            activityLogs = activityLogs,
            appUsageSnapshots = appUsageSnapshots,
            appCategoryRules = appCategoryRules,
            prefs = prefs,
            activeFocusSession = activeFocusSession
        )

        val bucketTotals = conserveMinutes(resolved.bucketMs, windowDurationMinutes)
        val sleepBucketMinutes = bucketTotals[TimeBucket.SLEEP_RECOVERY] ?: 0
        val awakeMinutes = (windowDurationMinutes - sleepBucketMinutes).coerceAtLeast(0)

        // Compute nocturnal sleep summary for header pill
        val sleepSummary = computeSleepSummary(
            sleepLogs = sleepLogs,
            windowStartMillis = bounds.startMillis,
            windowEndMillis = bounds.endMillis,
            dayCount = bounds.dayCount,
            zoneId = zoneId
        )

        // Determine awake ribbon start (wake time or end of latest nocturnal sleep inside today/day)
        val awakeRibbonStartMillis = if (selection.isSingleDay) {
            val wakeEnd = sleepLogs
                .filter { it.endAt in bounds.startMillis..bounds.endMillis && it.durationMinutes >= 120 }
                .maxByOrNull { it.endAt }
                ?.endAt
            wakeEnd ?: minOf(
                bounds.endMillis,
                bounds.startMillis + prefs.wakeUpHour.coerceIn(0, 23) * 3_600_000L
            )
        } else {
            bounds.startMillis
        }

        // Awake-clipped segments used for single-day ribbon and awake unlogged gap extraction
        val awakeSegments = if (selection.isSingleDay) {
            resolved.segments.filter { it.endMillis > awakeRibbonStartMillis }
                .map { seg ->
                    if (seg.startMillis < awakeRibbonStartMillis) {
                        val clippedRef = if (seg.sourceRef is LedgerBlockRef.InvisibleGap) {
                            LedgerBlockRef.InvisibleGap(
                                startMillis = awakeRibbonStartMillis,
                                endMillis = seg.endMillis,
                                durationMinutes = ((seg.endMillis - awakeRibbonStartMillis).coerceAtLeast(0L) / MINUTE_MS).toInt()
                            )
                        } else {
                            seg.sourceRef
                        }
                        seg.copy(startMillis = awakeRibbonStartMillis, sourceRef = clippedRef)
                    } else {
                        seg
                    }
                }
        } else {
            resolved.segments
        }

        // Multi-day Trend Slices & Period-over-Period Comparison
        val trendSlices = if (!selection.isSingleDay) {
            buildTrendSlices(
                bounds = bounds,
                nowMillis = nowMillis,
                zoneId = zoneId,
                tasks = tasks,
                timeSessions = timeSessions,
                sleepLogs = sleepLogs,
                activityLogs = activityLogs,
                appUsageSnapshots = appUsageSnapshots,
                appCategoryRules = appCategoryRules,
                prefs = prefs,
                activeFocusSession = activeFocusSession
            )
        } else {
            emptyList()
        }

        // Group items per bucket + Top Consumers (merging auto + manual by packageName)
        val groupedByBucket = buildGroupedBucketEntries(
            resolved = resolved,
            isSingleDay = selection.isSingleDay,
            awakeSegments = awakeSegments,
            trendSlices = trendSlices,
            zoneId = zoneId
        )
        val topSinks = buildTopSinks(
            groupedByBucket = groupedByBucket,
            awakeMinutes = awakeMinutes
        )

        val periodComparison = if (!selection.isSingleDay && selection.preset != TimeRangePreset.ALL_TIME) {
            computePeriodComparison(
                bounds = bounds,
                currentTotals = bucketTotals,
                nowMillis = nowMillis,
                zoneId = zoneId,
                tasks = tasks,
                timeSessions = timeSessions,
                sleepLogs = sleepLogs,
                activityLogs = activityLogs,
                appUsageSnapshots = appUsageSnapshots,
                appCategoryRules = appCategoryRules,
                prefs = prefs
            )
        } else {
            null
        }

        // Smart Gap Guesses (for single-day ribbon gaps >= 30m after wake)
        val latestSleep = sleepLogs
            .filter { it.endAt <= bounds.endMillis + 3_600_000L && it.durationMinutes in 60..960 }
            .maxByOrNull { it.endAt }

        val smartGapGuesses = if (selection.isSingleDay) {
            TimeUsageIntelligenceEngine.buildSmartGapGuesses(
                ribbonSegments = awakeSegments,
                tasks = tasks,
                protectedSlots = protectedSlots,
                allActivityLogs = activityLogs,
                prefs = prefs,
                circadianEnergyService = circadianEnergyService,
                wakeTimeMillis = awakeRibbonStartMillis,
                lastSleepMinutes = latestSleep?.durationMinutes ?: 450,
                zoneId = zoneId,
                minGapMinutes = 30
            )
        } else {
            emptyMap()
        }

        val (insights, intelligenceDetails) = TimeUsageIntelligenceEngine.analyze(
            selection = selection,
            windowStartMillis = bounds.startMillis,
            windowEndMillis = bounds.endMillis,
            isTodayPartial = bounds.isTodayPartial,
            nowMillis = nowMillis,
            zoneId = zoneId,
            bucketTotalsMinutes = bucketTotals,
            ribbonSegments = resolved.segments,
            smartGapGuesses = smartGapGuesses,
            tasks = tasks,
            goals = goals,
            timeSessions = timeSessions,
            sleepLogs = sleepLogs,
            allSnapshots = appUsageSnapshots.filter { it.epochDay in bounds.startEpochDay..bounds.endEpochDay },
            allHistoricalSessions = timeSessions,
            allHistoricalSnapshots = appUsageSnapshots,
            prefs = prefs,
            circadianEnergyService = circadianEnergyService,
            weightedSmape = weightedSmape,
            smapeGrade = smapeGrade,
            planningCalibrationFactor = planningCalibrationFactor
        )

        val todayEpochDay = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val pendingSlots = if (selection.preset == TimeRangePreset.TODAY) {
            computePendingProtectedSlots(
                protectedSlots = protectedSlots,
                activityLogs = activityLogs,
                epochDay = todayEpochDay,
                nowMillis = nowMillis,
                zoneId = zoneId
            )
        } else {
            emptyList()
        }

        val ruleMap = appCategoryRules.associateBy { it.packageName }
        val unclassifiedApps = if (selection.preset == TimeRangePreset.TODAY || selection.preset == TimeRangePreset.SEVEN_DAYS) {
            appUsageSnapshots
                .filter { snap ->
                    snap.epochDay in (todayEpochDay - 1)..todayEpochDay &&
                        snap.bucket == "UNCLASSIFIED" &&
                        snap.totalDurationMinutes >= 15 &&
                        snap.packageName !in ruleMap &&
                        snap.packageName !in prefs.distractingPackages
                }
                .groupBy { it.packageName }
                .map { (pkg, snaps) ->
                    val label = snaps.first().appLabel.ifBlank { pkg.substringAfterLast('.') }
                    val total = snaps.filter { it.epochDay == todayEpochDay }.sumOf { it.totalDurationMinutes }
                        .takeIf { it > 0 } ?: snaps.maxOf { it.totalDurationMinutes }
                    val (suggested, reason) = TimeUsageIntelligenceEngine.suggestAppBucket(pkg, label)
                    UnclassifiedAppCandidate(
                        packageName = pkg,
                        appLabel = label,
                        totalMinutes = total,
                        suggestedBucket = suggested,
                        suggestionReason = reason
                    )
                }
                .sortedByDescending { it.totalMinutes }
                .take(4)
        } else {
            emptyList()
        }

        return TimeUsageReport(
            selection = selection,
            windowStartMillis = bounds.startMillis,
            windowEndMillis = bounds.endMillis,
            isTodayPartial = bounds.isTodayPartial,
            remainingTodayMinutes = bounds.remainingTodayMinutes,
            windowDurationMinutes = windowDurationMinutes,
            awakeWindowDurationMinutes = awakeMinutes,
            awakeRibbonStartMillis = awakeRibbonStartMillis,
            sleepSummary = sleepSummary,
            bucketTotalsMinutes = bucketTotals,
            periodComparison = periodComparison,
            topSinks = topSinks,
            trendSlices = trendSlices,
            ribbonSegments = awakeSegments,
            allDaySegments = resolved.segments,
            groupedBucketItems = groupedByBucket,
            insights = insights,
            smartGapGuesses = smartGapGuesses,
            pendingProtectedSlots = pendingSlots,
            unclassifiedApps = unclassifiedApps,
            intelligenceDetails = intelligenceDetails
        )
    }

    private data class CoreEvaluationResult(
        val bucketMs: Map<TimeBucket, Long>,
        val segments: List<TimeRibbonSegment>,
        val groupStats: Map<String, GroupAccumulator>
    )

    private data class GroupAccumulator(
        val key: String,
        val label: String,
        val bucket: TimeBucket,
        val packageName: String? = null,
        var subtype: String = "",
        var notes: String = "",
        var totalMs: Long = 0L,
        var autoMs: Long = 0L,
        var manualMs: Long = 0L,
        var isEstimated: Boolean = false,
        var primaryRef: LedgerBlockRef? = null,
        val segments: MutableList<TimeRibbonSegment> = mutableListOf()
    )

    private fun evaluateWindowCore(
        windowStartMillis: Long,
        windowEndMillis: Long,
        startEpochDay: Long,
        endEpochDay: Long,
        nowMillis: Long,
        zoneId: ZoneId,
        tasks: List<TaskEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        appUsageSnapshots: List<DailyAppUsageSnapshotEntity>,
        appCategoryRules: List<AppCategoryRuleEntity>,
        prefs: UserPreferences,
        activeFocusSession: FocusService.Companion.ActiveFocusSession?
    ): CoreEvaluationResult {
        if (windowEndMillis <= windowStartMillis) {
            return CoreEvaluationResult(
                bucketMs = TimeBucket.entries.associateWith { 0L },
                segments = emptyList(),
                groupStats = emptyMap()
            )
        }

        val taskById = tasks.associateBy { it.id }
        val ruleByPkg = appCategoryRules.associateBy { it.packageName }
        val intervals = mutableListOf<LedgerInterval>()

        // Track (epochDay, packageName) overrides where manual log replaces auto snapshot
        val overriddenDayPackages = mutableSetOf<Pair<Long, String>>()
        for (log in activityLogs) {
            if (log.status != TimeActivityLogEntity.STATUS_LOGGED) continue
            if (log.overrideAutoSnapshot && !log.packageName.isNullOrBlank()) {
                val day = Instant.ofEpochMilli(log.startedAt).atZone(zoneId).toLocalDate().toEpochDay()
                overriddenDayPackages.add(day to log.packageName)
            }
        }

        // 1. Collect WASTED_LEAK & classified app intervals first so we can check focus-session overlap
        val rawWastedIntervals = mutableListOf<Pair<Long, Long>>()

        for (snap in appUsageSnapshots) {
            if (snap.epochDay !in startEpochDay..endEpochDay) continue
            if ((snap.epochDay to snap.packageName) in overriddenDayPackages) continue
            val rule = ruleByPkg[snap.packageName]
            val resolvedBucketCode = when {
                rule != null -> rule.bucket
                snap.packageName in prefs.distractingPackages -> TimeBucket.WASTED_LEAK.code
                else -> snap.bucket
            }
            if (resolvedBucketCode == "IGNORED" || resolvedBucketCode == "UNCLASSIFIED") continue
            val bucket = TimeBucket.fromCode(resolvedBucketCode)
            val priority = when (bucket) {
                TimeBucket.WASTED_LEAK -> PRIORITY_WASTED_LEAK
                TimeBucket.DEEP_FOCUS -> PRIORITY_DEEP_FOCUS
                TimeBucket.LIFE_ROUTINE -> PRIORITY_LIFE_ROUTINE
                TimeBucket.SLEEP_RECOVERY -> PRIORITY_CONFIRMED_SLEEP_RECOVERY
                TimeBucket.INVISIBLE -> continue
            }
            val parsedSpans = TimeUsageIntelligenceEngine.parseSnapshotIntervals(snap.intervalsJson)
            val spans = if (parsedSpans.isNotEmpty()) {
                parsedSpans
            } else if (snap.totalDurationMinutes > 0) {
                // Anchor synthetic span within day when detailed intervals aren't stored
                val dayStart = LocalDate.ofEpochDay(snap.epochDay).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val anchorEnd = minOf(snap.syncedAtMillis, dayStart + 20 * 3_600_000L, windowEndMillis)
                val anchorStart = maxOf(dayStart, anchorEnd - snap.totalDurationMinutes * MINUTE_MS)
                if (anchorEnd > anchorStart) listOf(anchorStart to anchorEnd) else emptyList()
            } else {
                emptyList()
            }
            val label = snap.appLabel.ifBlank { snap.packageName.substringAfterLast('.') }
            val ref = LedgerBlockRef.AppUsageSnapshot(
                snapshotId = snap.id,
                epochDay = snap.epochDay,
                packageName = snap.packageName,
                appLabel = label,
                totalAutoMinutes = snap.totalDurationMinutes
            )
            val groupKey = "pkg::${snap.packageName}"
            for ((s, e) in spans) {
                val cs = maxOf(s, windowStartMillis)
                val ce = minOf(e, windowEndMillis)
                if (ce > cs) {
                    if (bucket == TimeBucket.WASTED_LEAK) rawWastedIntervals.add(cs to ce)
                    intervals.add(
                        LedgerInterval(
                            startMillis = cs,
                            endMillis = ce,
                            bucket = bucket,
                            priority = priority,
                            title = label,
                            groupKey = groupKey,
                            sourceRef = ref,
                            packageName = snap.packageName,
                            isAutoSnapshot = true
                        )
                    )
                }
            }
        }

        // 2. TimeActivityLogEntity rows (status == LOGGED only)
        for (log in activityLogs) {
            if (log.status != TimeActivityLogEntity.STATUS_LOGGED) continue
            val cs = maxOf(log.startedAt, windowStartMillis)
            val ce = minOf(log.endedAt, windowEndMillis)
            if (ce <= cs) continue
            val bucket = TimeBucket.fromCode(log.bucket)
            val priority = when (bucket) {
                TimeBucket.SLEEP_RECOVERY -> PRIORITY_CONFIRMED_SLEEP_RECOVERY
                TimeBucket.WASTED_LEAK -> PRIORITY_WASTED_LEAK
                TimeBucket.DEEP_FOCUS -> PRIORITY_DEEP_FOCUS
                TimeBucket.LIFE_ROUTINE -> PRIORITY_LIFE_ROUTINE
                TimeBucket.INVISIBLE -> continue
            }
            if (bucket == TimeBucket.WASTED_LEAK) rawWastedIntervals.add(cs to ce)
            val groupKey = if (!log.packageName.isNullOrBlank()) {
                "pkg::${log.packageName}"
            } else {
                "act::${bucket.code}::${log.label.trim().lowercase(Locale.ROOT)}"
            }
            intervals.add(
                LedgerInterval(
                    startMillis = cs,
                    endMillis = ce,
                    bucket = bucket,
                    priority = priority,
                    title = log.label.ifBlank { log.subtype },
                    groupKey = groupKey,
                    sourceRef = LedgerBlockRef.ActivityLog(
                        logId = log.id,
                        source = log.source,
                        sourceRefId = log.sourceRefId,
                        packageName = log.packageName,
                        subtype = log.subtype,
                        notes = log.notes
                    ),
                    packageName = log.packageName,
                    subtype = log.subtype,
                    notes = log.notes,
                    isAutoSnapshot = false
                )
            )
        }

        // 3. SleepLogEntity rows (MANUAL / HEALTH_CONNECT at priority 500; AUTO_* estimates at priority 100)
        for (sleep in sleepLogs) {
            val cs = maxOf(sleep.startAt, windowStartMillis)
            val ce = minOf(sleep.endAt, windowEndMillis)
            if (ce <= cs) continue
            val isEst = OvernightSleepDetector.isAutoEstimatedSource(sleep.source)
            val isUsageEst = sleep.source.equals(OvernightSleepDetector.SOURCE_AUTO_USAGE_ESTIMATE, ignoreCase = true)
            intervals.add(
                LedgerInterval(
                    startMillis = cs,
                    endMillis = ce,
                    bucket = TimeBucket.SLEEP_RECOVERY,
                    priority = if (isEst) PRIORITY_ESTIMATED_SLEEP else PRIORITY_CONFIRMED_SLEEP_RECOVERY,
                    title = when {
                        isUsageEst -> "Phone-estimated Sleep"
                        isEst -> "Estimated Sleep"
                        else -> "Sleep"
                    },
                    groupKey = if (isEst) "sleep::estimated" else "sleep::confirmed",
                    sourceRef = LedgerBlockRef.SleepLog(
                        sleepLogId = sleep.id,
                        source = sleep.source,
                        isEstimated = isEst
                    ),
                    isEstimated = isEst
                )
            )
        }

        // 4. TimeSessionEntity rows (applying Paused & Distracted Focus Gap Heuristic)
        val mergedWasted = mergeSpans(rawWastedIntervals)
        val sessionTaskIdsCovered = mutableSetOf<String>()

        for (session in timeSessions) {
            val isLive = session.endedAt == null
            val rawEnd = session.endedAt ?: nowMillis
            if (rawEnd <= windowStartMillis || session.startedAt >= windowEndMillis) continue

            val trackedMs = (session.trackedMinutes(nowMillis) * MINUTE_MS).toLong().coerceAtLeast(0L)
            if (trackedMs <= 0L) continue

            val overlapWastedMs = computeOverlapMs(session.startedAt, rawEnd, mergedWasted)
            val currentPauseMs = if (isLive && session.pausedAt != null) {
                (nowMillis - session.pausedAt).coerceAtLeast(0L)
            } else 0L
            val totalPausedMs = (session.totalPausedMs + currentPauseMs).coerceAtLeast(0L)
            val remainingPausedMs = (totalPausedMs - overlapWastedMs).coerceAtLeast(0L)
            val pausedTrimmedEnd = (rawEnd - remainingPausedMs).coerceAtLeast(session.startedAt)
            // Also guarantee active span minus overlapped waste never exceeds trackedMs
            val maxAllowedEnd = session.startedAt + trackedMs + overlapWastedMs
            val effectiveEnd = minOf(pausedTrimmedEnd, maxAllowedEnd, rawEnd)

            val cs = maxOf(session.startedAt, windowStartMillis)
            val ce = minOf(effectiveEnd, windowEndMillis)
            if (ce <= cs) continue

            sessionTaskIdsCovered.add(session.taskId)
            val taskTitle = taskById[session.taskId]?.title ?: "Focus Session"
            intervals.add(
                LedgerInterval(
                    startMillis = cs,
                    endMillis = ce,
                    bucket = TimeBucket.DEEP_FOCUS,
                    priority = PRIORITY_DEEP_FOCUS,
                    title = taskTitle,
                    groupKey = "task::${session.taskId}",
                    sourceRef = LedgerBlockRef.TaskSession(
                        sessionId = session.id,
                        taskId = session.taskId,
                        taskTitle = taskTitle
                    )
                )
            )
        }

        // Also include live FocusService session if not yet mirrored in timeSessions
        if (activeFocusSession != null && activeFocusSession.taskId !in sessionTaskIdsCovered) {
            val elapsedSeconds = (activeFocusSession.totalSeconds - activeFocusSession.remainingSeconds).coerceAtLeast(0L)
            val elapsedMs = elapsedSeconds * 1_000L
            if (elapsedMs >= MINUTE_MS) {
                val liveEnd = minOf(nowMillis, windowEndMillis)
                val liveStart = maxOf(windowStartMillis, liveEnd - elapsedMs)
                if (liveEnd > liveStart) {
                    val title = activeFocusSession.taskTitle.ifBlank {
                        taskById[activeFocusSession.taskId]?.title ?: "Active Focus"
                    }
                    intervals.add(
                        LedgerInterval(
                            startMillis = liveStart,
                            endMillis = liveEnd,
                            bucket = TimeBucket.DEEP_FOCUS,
                            priority = PRIORITY_DEEP_FOCUS,
                            title = title,
                            groupKey = "task::${activeFocusSession.taskId}",
                            sourceRef = LedgerBlockRef.TaskUntrackedFocus(
                                taskId = activeFocusSession.taskId,
                                taskTitle = title
                            )
                        )
                    )
                }
            }
        }

        // 5. TASK_UNTRACKED_FOCUS: tasks completed in window with actualDurationMinutes > 0 and no session row
        for (task in tasks) {
            val completedAt = task.completedAt ?: continue
            if (task.status != TaskStatus.COMPLETED) continue
            if (task.id in sessionTaskIdsCovered) continue
            if (completedAt < windowStartMillis || completedAt > windowEndMillis) continue
            val durMins = when {
                task.actualDurationMinutes != null && task.actualDurationMinutes > 0f -> task.actualDurationMinutes
                task.totalTimeTrackedMinutes > 0f -> task.totalTimeTrackedMinutes
                else -> 0f
            }
            if (durMins <= 0f) continue
            val endMs = minOf(completedAt, windowEndMillis)
            val startMs = maxOf(windowStartMillis, endMs - (durMins * MINUTE_MS).toLong())
            if (endMs <= startMs) continue
            intervals.add(
                LedgerInterval(
                    startMillis = startMs,
                    endMillis = endMs,
                    bucket = TimeBucket.DEEP_FOCUS,
                    priority = PRIORITY_DEEP_FOCUS,
                    title = task.title,
                    groupKey = "task::${task.id}",
                    sourceRef = LedgerBlockRef.TaskUntrackedFocus(task.id, task.title)
                )
            )
        }

        // 6. Sweep-Line Union across sorted unique boundary coordinates
        val coords = sortedSetOf(windowStartMillis, windowEndMillis)
        for (iv in intervals) {
            coords.add(iv.startMillis)
            coords.add(iv.endMillis)
        }
        val boundaryList = coords.toList()
        val bucketMs = TimeBucket.entries.associateWith { 0L }.toMutableMap()
        val rawSegments = mutableListOf<TimeRibbonSegment>()
        val groupStats = linkedMapOf<String, GroupAccumulator>()

        for (i in 0 until boundaryList.size - 1) {
            val segStart = boundaryList[i]
            val segEnd = boundaryList[i + 1]
            val segDur = segEnd - segStart
            if (segDur <= 0L) continue

            // Find highest-priority active interval covering [segStart, segEnd]
            // On equal priority, explicit manual entries override inferred auto-snapshots.
            var winner: LedgerInterval? = null
            for (iv in intervals) {
                if (iv.startMillis <= segStart && iv.endMillis >= segEnd) {
                    if (winner == null ||
                        iv.priority > winner.priority ||
                        (iv.priority == winner.priority && winner.isAutoSnapshot && !iv.isAutoSnapshot)
                    ) {
                        winner = iv
                    }
                }
            }

            if (winner == null) {
                bucketMs[TimeBucket.INVISIBLE] = (bucketMs[TimeBucket.INVISIBLE] ?: 0L) + segDur
                rawSegments.add(
                    TimeRibbonSegment(
                        startMillis = segStart,
                        endMillis = segEnd,
                        bucket = TimeBucket.INVISIBLE,
                        title = "Unlogged Time",
                        sourceRef = LedgerBlockRef.InvisibleGap(
                            startMillis = segStart,
                            endMillis = segEnd,
                            durationMinutes = (segDur / MINUTE_MS).toInt()
                        )
                    )
                )
            } else {
                bucketMs[winner.bucket] = (bucketMs[winner.bucket] ?: 0L) + segDur
                val seg = TimeRibbonSegment(
                    startMillis = segStart,
                    endMillis = segEnd,
                    bucket = winner.bucket,
                    title = winner.title,
                    sourceRef = winner.sourceRef,
                    packageName = winner.packageName,
                    isEstimated = winner.isEstimated
                )
                rawSegments.add(seg)

                val acc = groupStats.getOrPut(winner.groupKey) {
                    GroupAccumulator(
                        key = winner.groupKey,
                        label = winner.title,
                        bucket = winner.bucket,
                        packageName = winner.packageName,
                        subtype = winner.subtype,
                        notes = winner.notes,
                        isEstimated = winner.isEstimated,
                        primaryRef = winner.sourceRef
                    )
                }
                acc.totalMs += segDur
                if (winner.isAutoSnapshot) acc.autoMs += segDur else acc.manualMs += segDur
                if (!winner.isEstimated) acc.isEstimated = false
                if (!winner.isAutoSnapshot) {
                    acc.primaryRef = winner.sourceRef
                    if (winner.subtype.isNotBlank()) acc.subtype = winner.subtype
                    if (winner.notes.isNotBlank()) acc.notes = winner.notes
                }
                acc.segments.add(seg)
            }
        }

        // Merge adjacent contiguous segments with identical bucket + group/source for clean ribbon rendering
        val coalescedSegments = mutableListOf<TimeRibbonSegment>()
        for (seg in rawSegments) {
            val prev = coalescedSegments.lastOrNull()
            if (prev != null &&
                prev.bucket == seg.bucket &&
                prev.title == seg.title &&
                prev.packageName == seg.packageName &&
                prev.endMillis == seg.startMillis &&
                (prev.bucket == TimeBucket.INVISIBLE || prev.sourceRef == seg.sourceRef)
            ) {
                val mergedEnd = seg.endMillis
                val mergedRef = if (prev.bucket == TimeBucket.INVISIBLE) {
                    LedgerBlockRef.InvisibleGap(
                        startMillis = prev.startMillis,
                        endMillis = mergedEnd,
                        durationMinutes = ((mergedEnd - prev.startMillis) / MINUTE_MS).toInt()
                    )
                } else {
                    prev.sourceRef
                }
                coalescedSegments[coalescedSegments.lastIndex] = prev.copy(
                    endMillis = mergedEnd,
                    sourceRef = mergedRef
                )
            } else {
                coalescedSegments.add(seg)
            }
        }

        return CoreEvaluationResult(
            bucketMs = bucketMs,
            segments = coalescedSegments,
            groupStats = groupStats
        )
    }

    private fun computeSleepSummary(
        sleepLogs: List<SleepLogEntity>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        dayCount: Int,
        zoneId: ZoneId
    ): SleepPeriodSummary {
        var totalMs = 0L
        val nights = mutableSetOf<Long>()
        var estLog: SleepLogEntity? = null

        for (log in sleepLogs) {
            val cs = maxOf(log.startAt, windowStartMillis)
            val ce = minOf(log.endAt, windowEndMillis)
            if (ce <= cs) continue
            totalMs += (ce - cs)
            val wakeDay = Instant.ofEpochMilli(log.endAt).atZone(zoneId).toLocalDate().toEpochDay()
            nights.add(wakeDay)
            if (OvernightSleepDetector.isAutoEstimatedSource(log.source)) {
                estLog = log
            }
        }
        val totalMinutes = (totalMs / MINUTE_MS).toInt()
        val nightDivisor = maxOf(nights.size, if (totalMinutes > 0) 1 else 0)
        val avgMinutes = if (nightDivisor > 0) (totalMinutes.toDouble() / nightDivisor).roundToInt() else 0

        return SleepPeriodSummary(
            totalMinutes = totalMinutes,
            avgMinutesPerNight = if (dayCount == 1) totalMinutes else avgMinutes,
            nightCount = nights.size,
            hasEstimatedAutoDefault = estLog != null,
            estimatedSleepLogId = estLog?.id,
            estimatedStartMillis = estLog?.startAt,
            estimatedEndMillis = estLog?.endAt
        )
    }

    private fun buildGroupedBucketEntries(
        resolved: CoreEvaluationResult,
        isSingleDay: Boolean,
        awakeSegments: List<TimeRibbonSegment>,
        trendSlices: List<TrendBucketSlice>,
        zoneId: ZoneId
    ): Map<TimeBucket, List<GroupedTimeEntry>> {
        val result = TimeBucket.entries.associateWith { mutableListOf<GroupedTimeEntry>() }

        for (acc in resolved.groupStats.values) {
            val totalMins = (acc.totalMs.toDouble() / MINUTE_MS).roundToInt().coerceAtLeast(1)
            val autoMins = (acc.autoMs.toDouble() / MINUTE_MS).roundToInt()
            val manualMins = (acc.manualMs.toDouble() / MINUTE_MS).roundToInt()
            val baseSubtitle = when {
                acc.isEstimated -> "Estimated · tap to confirm"
                acc.packageName != null && autoMins > 0 && manualMins > 0 ->
                    "${formatDurationBrief(autoMins)} phone + ${formatDurationBrief(manualMins)} manual"
                acc.packageName != null && autoMins > 0 -> "Auto-detected on phone"
                acc.segments.size > 1 -> "${acc.segments.size} blocks"
                else -> formatIntervalRange(acc.segments.first().startMillis, acc.segments.first().endMillis, zoneId)
            }
            val subtypeTag = formatSubtypeLabel(acc.subtype)?.takeIf {
                !it.equals(acc.label.trim(), ignoreCase = true)
            }
            val noteTag = acc.notes.trim().takeIf { it.isNotBlank() }
            val subtitle = listOfNotNull(subtypeTag, baseSubtitle, noteTag).joinToString(" · ")
            result[acc.bucket]?.add(
                GroupedTimeEntry(
                    id = acc.key,
                    label = acc.label,
                    subtitle = subtitle,
                    bucket = acc.bucket,
                    totalMinutes = totalMins,
                    packageName = acc.packageName,
                    isEstimated = acc.isEstimated,
                    autoMinutes = autoMins,
                    manualMinutes = manualMins,
                    editableRef = acc.primaryRef,
                    children = acc.segments
                )
            )
        }

        if (isSingleDay) {
            // Single-day: awake unlogged stretches >= 10m, sorted chronologically morning -> night
            val awakeGaps = awakeSegments
                .filter { it.bucket == TimeBucket.INVISIBLE && it.durationMinutes >= 10 }
                .sortedBy { it.startMillis }
            for (gap in awakeGaps) {
                result[TimeBucket.INVISIBLE]?.add(
                    GroupedTimeEntry(
                        id = "gap::${gap.startMillis}",
                        label = formatIntervalRange(gap.startMillis, gap.endMillis, zoneId),
                        subtitle = "Tap to log what happened",
                        bucket = TimeBucket.INVISIBLE,
                        totalMinutes = gap.durationMinutes,
                        editableRef = gap.sourceRef,
                        children = listOf(gap)
                    )
                )
            }
        } else {
            // Multi-day: keep view focused on daily totals with 1-tap drilldown into each day
            val dayDateFmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
            val multiDayRows = trendSlices
                .filter { it.isSingleDay && it.invisibleMinutes > 0 }
                .sortedByDescending { it.startEpochDay }
            for (slice in multiDayRows) {
                val dateLabel = LocalDate.ofEpochDay(slice.startEpochDay).format(dayDateFmt)
                result[TimeBucket.INVISIBLE]?.add(
                    GroupedTimeEntry(
                        id = "day_inv::${slice.startEpochDay}",
                        label = dateLabel,
                        subtitle = "Tap to inspect unlogged hours",
                        bucket = TimeBucket.INVISIBLE,
                        totalMinutes = slice.invisibleMinutes,
                        editableRef = LedgerBlockRef.DayDrillDown(slice.startEpochDay)
                    )
                )
            }
        }

        return result.mapValues { (bucket, list) ->
            if (bucket == TimeBucket.INVISIBLE) list else list.sortedByDescending { it.totalMinutes }
        }
    }

    private fun buildTopSinks(
        groupedByBucket: Map<TimeBucket, List<GroupedTimeEntry>>,
        awakeMinutes: Int
    ): List<TopTimeSinkItem> {
        val denom = awakeMinutes.coerceAtLeast(1)
        return listOf(TimeBucket.DEEP_FOCUS, TimeBucket.WASTED_LEAK, TimeBucket.LIFE_ROUTINE)
            .flatMap { bucket -> groupedByBucket[bucket].orEmpty() }
            .filter { it.totalMinutes >= 5 }
            .sortedByDescending { it.totalMinutes }
            .take(8)
            .map { entry ->
                TopTimeSinkItem(
                    key = entry.id,
                    label = entry.label,
                    bucket = entry.bucket,
                    totalMinutes = entry.totalMinutes,
                    sharePercent = ((entry.totalMinutes * 100.0) / denom).roundToInt().coerceIn(1, 100),
                    packageName = entry.packageName,
                    autoMinutes = entry.autoMinutes,
                    manualMinutes = entry.manualMinutes,
                    subtitle = entry.subtitle,
                    primaryRef = entry.editableRef
                )
            }
    }

    private fun buildTrendSlices(
        bounds: WindowBounds,
        nowMillis: Long,
        zoneId: ZoneId,
        tasks: List<TaskEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        appUsageSnapshots: List<DailyAppUsageSnapshotEntity>,
        appCategoryRules: List<AppCategoryRuleEntity>,
        prefs: UserPreferences,
        activeFocusSession: FocusService.Companion.ActiveFocusSession?
    ): List<TrendBucketSlice> {
        val totalDays = bounds.dayCount
        val groupSize = when {
            totalDays <= 31 -> 1
            totalDays <= 120 -> 7
            else -> 30
        }

        val slices = mutableListOf<TrendBucketSlice>()
        var cursorDay = bounds.startEpochDay
        while (cursorDay <= bounds.endEpochDay) {
            val sliceEndDay = minOf(bounds.endEpochDay, cursorDay + groupSize - 1)
            val startDate = LocalDate.ofEpochDay(cursorDay)
            val endDate = LocalDate.ofEpochDay(sliceEndDay)
            val sliceStartMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val sliceEndMs = minOf(
                bounds.endMillis,
                endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            )
            val sliceDurMins = ((sliceEndMs - sliceStartMs).coerceAtLeast(0L) / MINUTE_MS).toInt()
            val core = evaluateWindowCore(
                windowStartMillis = sliceStartMs,
                windowEndMillis = sliceEndMs,
                startEpochDay = cursorDay,
                endEpochDay = sliceEndDay,
                nowMillis = nowMillis,
                zoneId = zoneId,
                tasks = tasks,
                timeSessions = timeSessions,
                sleepLogs = sleepLogs,
                activityLogs = activityLogs,
                appUsageSnapshots = appUsageSnapshots,
                appCategoryRules = appCategoryRules,
                prefs = prefs,
                activeFocusSession = activeFocusSession
            )
            val mins = conserveMinutes(core.bucketMs, sliceDurMins)
            val label = when {
                groupSize == 1 && totalDays <= 7 -> startDate.format(DAY_LABEL_FMT)
                groupSize == 1 -> startDate.dayOfMonth.toString()
                else -> startDate.format(SHORT_DATE_FMT)
            }
            slices.add(
                TrendBucketSlice(
                    label = label,
                    startEpochDay = cursorDay,
                    endEpochDay = sliceEndDay,
                    deepFocusMinutes = mins[TimeBucket.DEEP_FOCUS] ?: 0,
                    sleepRecoveryMinutes = mins[TimeBucket.SLEEP_RECOVERY] ?: 0,
                    lifeRoutineMinutes = mins[TimeBucket.LIFE_ROUTINE] ?: 0,
                    wastedLeakMinutes = mins[TimeBucket.WASTED_LEAK] ?: 0,
                    invisibleMinutes = mins[TimeBucket.INVISIBLE] ?: 0,
                    isSingleDay = groupSize == 1
                )
            )
            cursorDay = sliceEndDay + 1
        }
        return slices
    }

    private fun computePeriodComparison(
        bounds: WindowBounds,
        currentTotals: Map<TimeBucket, Int>,
        nowMillis: Long,
        zoneId: ZoneId,
        tasks: List<TaskEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        appUsageSnapshots: List<DailyAppUsageSnapshotEntity>,
        appCategoryRules: List<AppCategoryRuleEntity>,
        prefs: UserPreferences
    ): PeriodComparisonDelta {
        val spanMs = (bounds.endMillis - bounds.startMillis).coerceAtLeast(MINUTE_MS)
        val priorEndMs = bounds.startMillis
        val priorStartMs = priorEndMs - spanMs
        val priorStartDay = Instant.ofEpochMilli(priorStartMs).atZone(zoneId).toLocalDate().toEpochDay()
        val priorEndDay = bounds.startEpochDay - 1
        val priorDurMins = (spanMs / MINUTE_MS).toInt()

        val priorCore = evaluateWindowCore(
            windowStartMillis = priorStartMs,
            windowEndMillis = priorEndMs,
            startEpochDay = priorStartDay,
            endEpochDay = priorEndDay,
            nowMillis = nowMillis,
            zoneId = zoneId,
            tasks = tasks,
            timeSessions = timeSessions,
            sleepLogs = sleepLogs,
            activityLogs = activityLogs,
            appUsageSnapshots = appUsageSnapshots,
            appCategoryRules = appCategoryRules,
            prefs = prefs,
            activeFocusSession = null
        )
        val priorTotals = conserveMinutes(priorCore.bucketMs, priorDurMins)
        val curFocus = currentTotals[TimeBucket.DEEP_FOCUS] ?: 0
        val prevFocus = priorTotals[TimeBucket.DEEP_FOCUS] ?: 0
        val curWaste = currentTotals[TimeBucket.WASTED_LEAK] ?: 0
        val prevWaste = priorTotals[TimeBucket.WASTED_LEAK] ?: 0
        val curLife = currentTotals[TimeBucket.LIFE_ROUTINE] ?: 0

        val focusDelta = if (prevFocus >= 15) (((curFocus - prevFocus) * 100.0) / prevFocus).roundToInt() else null
        val wasteDelta = if (prevWaste >= 15) (((curWaste - prevWaste) * 100.0) / prevWaste).roundToInt() else null
        val days = bounds.dayCount.coerceAtLeast(1)

        return PeriodComparisonDelta(
            priorLabel = "prior ${days}d",
            focusDeltaPercent = focusDelta,
            wasteDeltaPercent = wasteDelta,
            avgFocusMinutesPerDay = (curFocus.toDouble() / days).roundToInt(),
            avgWasteMinutesPerDay = (curWaste.toDouble() / days).roundToInt(),
            avgLifeMinutesPerDay = (curLife.toDouble() / days).roundToInt()
        )
    }

    private fun resolveEarliestRecordedDay(
        prefs: UserPreferences,
        tasks: List<TaskEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        activityLogs: List<TimeActivityLogEntity>,
        snapshots: List<DailyAppUsageSnapshotEntity>,
        zoneId: ZoneId
    ): Long? {
        val candidates = mutableListOf<Long>()
        if (prefs.firstAppOpenMillis > 0L) {
            candidates.add(Instant.ofEpochMilli(prefs.firstAppOpenMillis).atZone(zoneId).toLocalDate().toEpochDay())
        }
        timeSessions.minOfOrNull { it.startedAt }?.let {
            candidates.add(Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay())
        }
        sleepLogs.filter { OvernightSleepDetector.isConfirmedSleepSource(it.source) }.minOfOrNull { it.startAt }?.let {
            candidates.add(Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay())
        }
        activityLogs.filter { it.status == TimeActivityLogEntity.STATUS_LOGGED }.minOfOrNull { it.startedAt }?.let {
            candidates.add(Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay())
        }
        snapshots.minOfOrNull { it.epochDay }?.let { candidates.add(it) }
        tasks.mapNotNull { it.completedAt }.minOrNull()?.let {
            candidates.add(Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay())
        }
        return candidates.minOrNull()
    }

    /**
     * Exact minute conservation via Largest Remainder Method so bucket totals ALWAYS sum
     * strictly to [targetTotalMinutes] without drift or exceeding 100%.
     */
    private fun conserveMinutes(
        bucketMs: Map<TimeBucket, Long>,
        targetTotalMinutes: Int
    ): Map<TimeBucket, Int> {
        if (targetTotalMinutes <= 0) return TimeBucket.entries.associateWith { 0 }
        val totalMs = bucketMs.values.sum()
        if (totalMs <= 0L) {
            return TimeBucket.entries.associateWith { if (it == TimeBucket.INVISIBLE) targetTotalMinutes else 0 }
        }

        val exact = TimeBucket.entries.associateWith { bucket ->
            (bucketMs[bucket] ?: 0L).toDouble() / totalMs.toDouble() * targetTotalMinutes.toDouble()
        }
        val floored = exact.mapValues { floor(it.value).toInt() }.toMutableMap()
        var remainder = targetTotalMinutes - floored.values.sum()
        val orderedByFrac = TimeBucket.entries.sortedByDescending { bucket ->
            (exact[bucket] ?: 0.0) - (floored[bucket] ?: 0)
        }
        var idx = 0
        while (remainder > 0 && idx < orderedByFrac.size) {
            val b = orderedByFrac[idx++]
            floored[b] = (floored[b] ?: 0) + 1
            remainder--
        }
        return floored
    }

    private fun mergeSpans(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.filter { it.second > it.first }.sortedBy { it.first }
        if (sorted.isEmpty()) return emptyList()
        val merged = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val (s, e) = sorted[i]
            val last = merged.last()
            if (s <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, e)
            } else {
                merged.add(s to e)
            }
        }
        return merged
    }

    private fun computeOverlapMs(start: Long, end: Long, mergedSpans: List<Pair<Long, Long>>): Long {
        if (end <= start || mergedSpans.isEmpty()) return 0L
        var total = 0L
        for ((s, e) in mergedSpans) {
            if (e <= start) continue
            if (s >= end) break
            total += (minOf(end, e) - maxOf(start, s)).coerceAtLeast(0L)
        }
        return total
    }

    private fun formatIntervalRange(startMs: Long, endMs: Long, zoneId: ZoneId): String {
        val fmt = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
        val s = Instant.ofEpochMilli(startMs).atZone(zoneId).format(fmt)
        val e = Instant.ofEpochMilli(endMs).atZone(zoneId).format(fmt)
        return "$s – $e"
    }

    private fun formatSubtypeLabel(subtype: String): String? = when (subtype.uppercase(Locale.ROOT)) {
        "PROCRASTINATION" -> "Procrastinating"
        "SCROLLING" -> "Scrolling"
        "GAMING" -> "Gaming"
        "VIDEO" -> "Video / TV"
        "MEAL" -> "Meal"
        "WORKOUT" -> "Workout"
        "COMMUTE" -> "Commute"
        "SUNLIGHT_WALK" -> "Walk"
        "FAMILY" -> "Family"
        "CHORES" -> "Chores"
        "ERRANDS" -> "Errands"
        "NAP" -> "Power Nap"
        "REST_BREAK" -> "Rest Break"
        "WIND_DOWN" -> "Wind-Down"
        "STANDALONE_FOCUS" -> "Deep Focus"
        else -> null
    }
}
