package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory

enum class TimeBucket(val code: String, val displayName: String, val shortLabel: String) {
    DEEP_FOCUS("DEEP_FOCUS", "Deep Focus", "Focus"),
    SLEEP_RECOVERY("SLEEP_RECOVERY", "Sleep & Recovery", "Sleep"),
    LIFE_ROUTINE("LIFE_ROUTINE", "Life & Routine", "Life"),
    WASTED_LEAK("WASTED_LEAK", "Wasted / Leak", "Leak"),
    INVISIBLE("INVISIBLE", "Invisible", "Invisible");

    companion object {
        fun fromCode(code: String?): TimeBucket =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: LIFE_ROUTINE

        fun forProtectedSlotCategory(category: PtsCategory): TimeBucket = when (category) {
            PtsCategory.WORK, PtsCategory.STUDY -> DEEP_FOCUS
            PtsCategory.BREAK -> SLEEP_RECOVERY
            PtsCategory.MEAL,
            PtsCategory.FAMILY,
            PtsCategory.EXERCISE,
            PtsCategory.MINDFULNESS,
            PtsCategory.CUSTOM -> LIFE_ROUTINE
        }
    }
}

enum class TimeRangePreset(val label: String) {
    TODAY("Today"),
    SEVEN_DAYS("7D"),
    THIS_WEEK("This Week"),
    THIS_MONTH("Month"),
    THIRTY_DAYS("Last 30D"),
    PAST_X_DAYS("Past X Days"),
    ALL_TIME("All Time"),
    CUSTOM_DATE("Pick Date")
}

data class TimeRangeSelection(
    val preset: TimeRangePreset = TimeRangePreset.TODAY,
    val customEpochDay: Long? = null,
    val pastDaysCount: Int = 14
) {
    val isSingleDay: Boolean
        get() = preset == TimeRangePreset.TODAY || preset == TimeRangePreset.CUSTOM_DATE
}

sealed class LedgerBlockRef {
    data class TaskSession(
        val sessionId: String,
        val taskId: String,
        val taskTitle: String
    ) : LedgerBlockRef()

    data class ActivityLog(
        val logId: String,
        val source: String,
        val sourceRefId: String?,
        val packageName: String? = null,
        val subtype: String = "",
        val notes: String = ""
    ) : LedgerBlockRef()

    data class SleepLog(
        val sleepLogId: String,
        val source: String,
        val isEstimated: Boolean
    ) : LedgerBlockRef()

    data class AppUsageSnapshot(
        val snapshotId: String,
        val epochDay: Long,
        val packageName: String,
        val appLabel: String,
        val totalAutoMinutes: Int
    ) : LedgerBlockRef()

    data class TaskUntrackedFocus(
        val taskId: String,
        val taskTitle: String
    ) : LedgerBlockRef()

    data class InvisibleGap(
        val startMillis: Long,
        val endMillis: Long,
        val durationMinutes: Int
    ) : LedgerBlockRef()

    data class DayDrillDown(
        val epochDay: Long
    ) : LedgerBlockRef()
}

data class TimeRibbonSegment(
    val startMillis: Long,
    val endMillis: Long,
    val bucket: TimeBucket,
    val title: String,
    val sourceRef: LedgerBlockRef,
    val packageName: String? = null,
    val isEstimated: Boolean = false
) {
    val durationMinutes: Int
        get() = ((endMillis - startMillis).coerceAtLeast(0L) / 60_000L).toInt()
}

data class GroupedTimeEntry(
    val id: String,
    val label: String,
    val subtitle: String,
    val bucket: TimeBucket,
    val totalMinutes: Int,
    val packageName: String? = null,
    val isEstimated: Boolean = false,
    val autoMinutes: Int = 0,
    val manualMinutes: Int = 0,
    val editableRef: LedgerBlockRef? = null,
    val children: List<TimeRibbonSegment> = emptyList()
)

data class TopTimeSinkItem(
    val key: String,
    val label: String,
    val bucket: TimeBucket,
    val totalMinutes: Int,
    val sharePercent: Int,
    val packageName: String? = null,
    val autoMinutes: Int = 0,
    val manualMinutes: Int = 0,
    val subtitle: String = "",
    val primaryRef: LedgerBlockRef? = null
)

data class TrendBucketSlice(
    val label: String,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val deepFocusMinutes: Int,
    val sleepRecoveryMinutes: Int,
    val lifeRoutineMinutes: Int,
    val wastedLeakMinutes: Int,
    val invisibleMinutes: Int,
    val isSingleDay: Boolean = true
) {
    val awakeTotalMinutes: Int
        get() = deepFocusMinutes + lifeRoutineMinutes + wastedLeakMinutes + invisibleMinutes
}

data class SleepPeriodSummary(
    val totalMinutes: Int = 0,
    val avgMinutesPerNight: Int = 0,
    val nightCount: Int = 0,
    val hasEstimatedAutoDefault: Boolean = false,
    val estimatedSleepLogId: String? = null,
    val estimatedStartMillis: Long? = null,
    val estimatedEndMillis: Long? = null
)

data class PeriodComparisonDelta(
    val priorLabel: String,
    val focusDeltaPercent: Int?,
    val wasteDeltaPercent: Int?,
    val avgFocusMinutesPerDay: Int,
    val avgWasteMinutesPerDay: Int,
    val avgLifeMinutesPerDay: Int
)

data class PendingProtectedSlotItem(
    val slot: ProtectedTimeSlot,
    val epochDay: Long,
    val startMillis: Long,
    val endMillis: Long,
    val bufferEndMillis: Long,
    val mappedBucket: TimeBucket,
    val sourceRefId: String
)

data class UnclassifiedAppCandidate(
    val packageName: String,
    val appLabel: String,
    val totalMinutes: Int,
    val suggestedBucket: TimeBucket,
    val suggestionReason: String
)

data class SmartGapGuess(
    val gapStartMillis: Long,
    val gapEndMillis: Long,
    val durationMinutes: Int,
    val suggestedBucket: TimeBucket,
    val suggestedLabel: String,
    val suggestedSubtype: String,
    val taskId: String? = null,
    val protectedSlotId: String? = null,
    val confidence: Float = 0.5f,
    val reason: String = ""
)

sealed class InsightAction {
    data class TagGap(
        val startMillis: Long,
        val endMillis: Long,
        val suggestedBucket: TimeBucket,
        val suggestedLabel: String,
        val taskId: String? = null
    ) : InsightAction()

    data class StartDoorwayFocus(
        val taskId: String,
        val taskTitle: String
    ) : InsightAction()

    data object OpenHyperFocus : InsightAction()

    data class StartBreakTimer(val minutes: Int) : InsightAction()

    data class ConfirmSleep(
        val startMillis: Long?,
        val endMillis: Long?
    ) : InsightAction()

    data object OpenCalibrationDetails : InsightAction()
}

data class TimeLeakInsight(
    val id: String,
    val category: String,
    val title: String,
    val body: String,
    val severityScore: Float,
    val accentBucket: TimeBucket,
    val actionLabel: String? = null,
    val action: InsightAction? = null
)

data class TimeIntelligenceDetails(
    val goalAlignmentPercent: Int = 0,
    val goalFocusedMinutes: Int = 0,
    val totalFocusedMinutes: Int = 0,
    val dangerHourLabel: String? = null,
    val dangerHourPhaseLabel: String? = null,
    val dangerHourSharePercent: Int = 0,
    val postFocusCrashCount: Int = 0,
    val postFocusCrashMinutes: Int = 0,
    val peakLeveragePercent: Int = 0,
    val peakFocusMinutes: Int = 0,
    val peakWasteMinutes: Int = 0,
    val lowEnergyGrindMinutes: Int = 0,
    val avgFocusBlockMinutes: Int = 0,
    val longestFocusBlockMinutes: Int = 0,
    val fragmentedSessionCount: Int = 0,
    val shortSleepAvgWasteMinutes: Int? = null,
    val goodSleepAvgWasteMinutes: Int? = null,
    val sleepWasteIncreasePercent: Int? = null,
    val paceVsBaselineLabel: String? = null,
    val weightedSmape: Float = 0f,
    val smapeGrade: String = "Calibrating",
    val planningCalibrationFactor: Float = 1.0f,
    val pauseResumeCount: Int = 0,
    val appSwitchCount: Int = 0,
    val interruptionBurstCount: Int = 0
)

data class HourBlockSlice(
    val startMillis: Long,
    val endMillis: Long,
    val durationMinutes: Int,
    val bucket: TimeBucket,
    val title: String,
    val packageName: String? = null,
    val isEstimated: Boolean = false,
    val isContinuationFromPrevHour: Boolean = false,
    val continuesIntoNextHour: Boolean = false,
    val sourceSegment: TimeRibbonSegment
)

data class DayHourSlot(
    val hourOfDay: Int,
    val hourStartMillis: Long,
    val hourEndMillis: Long,
    val isOvernight: Boolean,
    val isPartialCurrentHour: Boolean,
    val blocks: List<HourBlockSlice>
)

data class TimeUsageReport(
    val selection: TimeRangeSelection = TimeRangeSelection(),
    val windowStartMillis: Long = 0L,
    val windowEndMillis: Long = 0L,
    val isTodayPartial: Boolean = true,
    val remainingTodayMinutes: Int = 0,
    val windowDurationMinutes: Int = 0,
    val awakeWindowDurationMinutes: Int = 0,
    val awakeRibbonStartMillis: Long = 0L,
    val sleepSummary: SleepPeriodSummary = SleepPeriodSummary(),
    val bucketTotalsMinutes: Map<TimeBucket, Int> = TimeBucket.entries.associateWith { 0 },
    val periodComparison: PeriodComparisonDelta? = null,
    val topSinks: List<TopTimeSinkItem> = emptyList(),
    val trendSlices: List<TrendBucketSlice> = emptyList(),
    val ribbonSegments: List<TimeRibbonSegment> = emptyList(),
    val allDaySegments: List<TimeRibbonSegment> = emptyList(),
    val groupedBucketItems: Map<TimeBucket, List<GroupedTimeEntry>> = emptyMap(),
    val insights: List<TimeLeakInsight> = emptyList(),
    val smartGapGuesses: Map<Long, SmartGapGuess> = emptyMap(),
    val pendingProtectedSlots: List<PendingProtectedSlotItem> = emptyList(),
    val unclassifiedApps: List<UnclassifiedAppCandidate> = emptyList(),
    val intelligenceDetails: TimeIntelligenceDetails = TimeIntelligenceDetails()
) {
    fun minutesOf(bucket: TimeBucket): Int = bucketTotalsMinutes[bucket] ?: 0
}

fun formatDurationBrief(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}
