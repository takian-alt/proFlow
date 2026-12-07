package com.neuroflow.app.domain.ml

import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.service.CircadianSnapshot

enum class WillpowerMood(
    val label: String,
    val shortBadge: String,
    val frictionBaseline: Double
) {
    SHARP("Sharp", "⚡ Sharp", 0.05),
    STEADY("Steady", "🌊 Steady", 0.22),
    LOW_WILL("Low Will", "🦥 Low Will", 0.72),
    STRESSED("Stressed", "🌪️ Stressed", 0.82);

    companion object {
        fun fromName(name: String?): WillpowerMood? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

enum class WorkContextPreset(
    val label: String,
    val subtitle: String
) {
    ANYWHERE("Anywhere", "Show tasks across all environments"),
    AT_DESK("At Desk", "Computer, writing & deep desk work"),
    OUT_AND_ABOUT("Out & About", "Errands, outdoor & mobile tasks"),
    LOW_NOISE("Low Noise", "Quiet reading, study & focus");

    companion object {
        fun fromName(name: String?): WorkContextPreset =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ANYWHERE
    }
}

data class MlContextSnapshot(
    val sleepDebtHours: Double = 0.0,
    val activeCaffeineMg: Double = 0.0,
    val isCrashWindow: Boolean = false,
    val activeWorkContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
    val projectedTimeline: List<CircadianSnapshot> = emptyList()
)

data class ContextAffinityResolution(
    val inferredContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
    val isCompatibleWithActive: Boolean = true,
    val badgeLabel: String? = null
)

data class DailyWillpowerMoodState(
    val mood: WillpowerMood? = null,
    val epochDay: Long = 0L,
    val updatedAtMillis: Long = 0L
)

enum class SkipReasonGroup(val title: String) {
    MIND_AND_ENERGY("Mind & Energy"),
    TIME_AND_PLACE("Time Window & Place"),
    PRIORITY_AND_DAY("Priority & Day")
}

enum class SkipReason(
    val label: String,
    val subtitle: String,
    val group: SkipReasonGroup,
    val defaultCooldownMinutes: Int,
    val targetReward: Double,
    val assignsTimeWindow: TaskTimeWindow? = null
) {
    FEELING_LAZY(
        label = "Feeling lazy / low willpower",
        subtitle = "Keep momentum · offer 2m micro-starts on key tasks",
        group = SkipReasonGroup.MIND_AND_ENERGY,
        defaultCooldownMinutes = 90,
        targetReward = 0.12
    ),
    TOO_DRAINING(
        label = "Too draining right now",
        subtitle = "Wake at next energy rebound (up to 5h) or after a booster",
        group = SkipReasonGroup.MIND_AND_ENERGY,
        defaultCooldownMinutes = 120,
        targetReward = 0.08
    ),
    TOO_BIG_OVERWHELMED(
        label = "Too big / overwhelmed",
        subtitle = "Break into small starter steps",
        group = SkipReasonGroup.MIND_AND_ENERGY,
        defaultCooldownMinutes = 45,
        targetReward = 0.10
    ),
    BEFORE_EVENING_ONLY(
        label = "Do before evening / daylight",
        subtitle = "Only daytime/outdoor · returns tomorrow if evening",
        group = SkipReasonGroup.TIME_AND_PLACE,
        defaultCooldownMinutes = 60,
        targetReward = 0.10,
        assignsTimeWindow = TaskTimeWindow.DAYTIME_BEFORE_EVENING
    ),
    EVENING_ONLY(
        label = "Evening only",
        subtitle = "Save for evening window (17:00+)",
        group = SkipReasonGroup.TIME_AND_PLACE,
        defaultCooldownMinutes = 60,
        targetReward = 0.10,
        assignsTimeWindow = TaskTimeWindow.EVENING_ONLY
    ),
    WRONG_TIME_OF_DAY(
        label = "Wrong time of day",
        subtitle = "Shift to next better circadian block (up to 5h)",
        group = SkipReasonGroup.TIME_AND_PLACE,
        defaultCooldownMinutes = 240,
        targetReward = 0.14
    ),
    WRONG_CONTEXT(
        label = "Wrong place / missing context",
        subtitle = "Not at the right spot or setup (3h) · trains active preset",
        group = SkipReasonGroup.TIME_AND_PLACE,
        defaultCooldownMinutes = 180,
        targetReward = 0.16
    ),
    LOWER_PRIORITY(
        label = "Lower priority right now",
        subtitle = "Other work matters more right now (3h)",
        group = SkipReasonGroup.PRIORITY_AND_DAY,
        defaultCooldownMinutes = 180,
        targetReward = 0.14
    ),
    MOVE_TO_TOMORROW(
        label = "Move to tomorrow",
        subtitle = "Defer cleanly to tomorrow morning",
        group = SkipReasonGroup.PRIORITY_AND_DAY,
        defaultCooldownMinutes = 720,
        targetReward = 0.05
    ),
    QUICK_SKIP(
        label = "Just skip for now (2h)",
        subtitle = "Neutral 2h snooze without heavy training",
        group = SkipReasonGroup.PRIORITY_AND_DAY,
        defaultCooldownMinutes = 120,
        targetReward = 0.28
    )
}

enum class PositiveFeedbackSignal(
    val label: String,
    val targetReward: Double,
    val learningWeight: Double
) {
    TASK_COMPLETED("Completed", 0.92, 1.0),
    FOCUS_DWELL_DEEP("Focused >=5m", 0.85, 0.85),
    DOORWAY_2M_START("2m Micro-Start", 0.78, 0.65)
}

enum class NegativeFeedbackSignal(
    val label: String,
    val targetReward: Double,
    val learningWeight: Double
) {
    FOCUS_EARLY_ABANDON("Exited Focus <2m", 0.15, 0.55)
}

data class PsychologicalState(
    val effectiveMood: WillpowerMood,
    val manualMoodToday: WillpowerMood?,
    val frictionIndex: Double,
    val isLowMotivationMode: Boolean,
    val recentSkipStreak: Int,
    val summaryLabel: String
)

data class MlTaskEvaluation(
    val taskId: String,
    val mlDeltaPoints: Double,
    val predictedProbability: Double,
    val ucbBonusPoints: Double,
    val bayesianDeltaPoints: Double,
    val reasonSummary: String?,
    val timeWindowResolution: TimeWindowResolution,
    val isHiddenByWindowOrCooldown: Boolean,
    val hiddenReason: String?,
    val resurfaceAtMillis: Long?,
    val recommend2mStarter: Boolean,
    val crossDeltaPoints: Double = 0.0,
    val topCrossReason: String? = null,
    val contextResolution: ContextAffinityResolution = ContextAffinityResolution(),
    val isHiddenByContextPreset: Boolean = false,
    val isHiddenByCooldown: Boolean = false,
    val isHiddenByWindow: Boolean = false,
    val cooldownReason: SkipReason? = null,
    val cooldownSkippedAtMillis: Long? = null
)

data class BetaBucket(
    val alpha: Double = 0.0,
    val beta: Double = 0.0,
    val lastUpdatedMillis: Long = 0L
)

data class CrossWeightEntry(
    val weight: Double = 0.0,
    val diagGradSq: Double = 1.0,
    val lastUpdatedMillis: Long = 0L
)

data class PendingPairwiseChoice(
    val chosenTaskId: String,
    val bypassedTaskId: String,
    val featureDiff: DoubleArray,
    val chosenCrossKeys: List<String>,
    val bypassedCrossKeys: List<String>,
    val chosenCategory: String,
    val chosenPrimaryTag: String,
    val workContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
    val createdAtMillis: Long = 0L
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingPairwiseChoice) return false
        return chosenTaskId == other.chosenTaskId &&
            bypassedTaskId == other.bypassedTaskId &&
            featureDiff.contentEquals(other.featureDiff) &&
            chosenCrossKeys == other.chosenCrossKeys &&
            bypassedCrossKeys == other.bypassedCrossKeys &&
            chosenCategory == other.chosenCategory &&
            chosenPrimaryTag == other.chosenPrimaryTag &&
            workContext == other.workContext &&
            createdAtMillis == other.createdAtMillis
    }

    override fun hashCode(): Int {
        var result = chosenTaskId.hashCode()
        result = 31 * result + bypassedTaskId.hashCode()
        result = 31 * result + featureDiff.contentHashCode()
        result = 31 * result + chosenCrossKeys.hashCode()
        result = 31 * result + bypassedCrossKeys.hashCode()
        result = 31 * result + chosenCategory.hashCode()
        result = 31 * result + chosenPrimaryTag.hashCode()
        result = 31 * result + workContext.hashCode()
        result = 31 * result + createdAtMillis.hashCode()
        return result
    }
}

data class TaskCooldownEntry(
    val taskId: String,
    val resurfaceAtMillis: Long,
    val reason: SkipReason,
    val skippedAtMillis: Long,
    val resurfaceLabel: String? = null,
    val recoveryEnergyThreshold: Int? = null
)

data class SkipTelemetryEvent(
    val timestampMillis: Long,
    val reason: SkipReason,
    val category: String,
    val timeBucket: TimeBucket,
    val taskTitle: String
)

data class NextUpMlState(
    val weights: DoubleArray,
    val diagGradSq: DoubleArray,
    val totalSignals: Int = 0,
    val positiveSignals: Int = 0,
    val skipSignals: Int = 0,
    val bayesianBuckets: Map<String, BetaBucket> = emptyMap(),
    val taskCooldowns: Map<String, TaskCooldownEntry> = emptyMap(),
    val skipEvents: List<SkipTelemetryEvent> = emptyList(),
    val earlyAbandonTimestamps: List<Long> = emptyList(),
    val crossWeights: Map<String, CrossWeightEntry> = emptyMap(),
    val pendingPairwiseChoice: PendingPairwiseChoice? = null,
    val pairwiseUpdatesCount: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NextUpMlState) return false
        return weights.contentEquals(other.weights) &&
            diagGradSq.contentEquals(other.diagGradSq) &&
            totalSignals == other.totalSignals &&
            positiveSignals == other.positiveSignals &&
            skipSignals == other.skipSignals &&
            bayesianBuckets == other.bayesianBuckets &&
            taskCooldowns == other.taskCooldowns &&
            skipEvents == other.skipEvents &&
            earlyAbandonTimestamps == other.earlyAbandonTimestamps &&
            crossWeights == other.crossWeights &&
            pendingPairwiseChoice == other.pendingPairwiseChoice &&
            pairwiseUpdatesCount == other.pairwiseUpdatesCount
    }

    override fun hashCode(): Int {
        var result = weights.contentHashCode()
        result = 31 * result + diagGradSq.contentHashCode()
        result = 31 * result + totalSignals
        result = 31 * result + positiveSignals
        result = 31 * result + skipSignals
        result = 31 * result + bayesianBuckets.hashCode()
        result = 31 * result + taskCooldowns.hashCode()
        result = 31 * result + skipEvents.hashCode()
        result = 31 * result + earlyAbandonTimestamps.hashCode()
        result = 31 * result + crossWeights.hashCode()
        result = 31 * result + (pendingPairwiseChoice?.hashCode() ?: 0)
        result = 31 * result + pairwiseUpdatesCount
        return result
    }
}
