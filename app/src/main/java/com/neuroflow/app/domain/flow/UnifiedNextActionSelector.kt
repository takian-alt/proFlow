package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.dependencyIds
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.domain.ml.MlContextSnapshot
import com.neuroflow.app.domain.ml.MlTaskEvaluation
import com.neuroflow.app.domain.ml.NextUpMlEngine
import com.neuroflow.app.domain.ml.WillpowerMood
import com.neuroflow.app.domain.ml.WorkContextPreset
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class RankedNextAction(
    val task: TaskEntity,
    val score: Double,
    val mlEvaluation: MlTaskEvaluation,
    val recommendTwoMinuteDoorway: Boolean,
    val reasonSummary: String
)

data class UnifiedNextActionResult(
    val rankedActions: List<RankedNextAction> = emptyList(),
    val recommendedAction: RankedNextAction? = null,
    val filteredOutByContextCount: Int = 0,
    val filteredOutByWindowOrCooldownCount: Int = 0
) {
    val recommendedTask: TaskEntity? get() = recommendedAction?.task
    val isTwoMinuteDoorwayRecommended: Boolean get() = recommendedAction?.recommendTwoMinuteDoorway == true
}

/**
 * Strangler-Fig pure-Kotlin unified Next-Task selector.
 *
 * Single deterministic ranking brain shared across FlowScreenV2, FocusViewModelV2,
 * MainActivity deep-link resolution, and Home Widgets.
 */
@Singleton
class UnifiedNextActionSelector @Inject constructor() {

    companion object {
        private val PART_NUM_ID_REGEX = Regex("""[#_]part(\d+)""", RegexOption.IGNORE_CASE)
        private val PART_PREFIX_REGEX = Regex("""([#_]part)\d+""", RegexOption.IGNORE_CASE)
        private val PARENT_SLUG_REGEX = Regex("""[#_]part\d+.*$""", RegexOption.IGNORE_CASE)
        private val PART_NUM_TITLE_REGEX = Regex("""\bPart\s+(\d+)\b""", RegexOption.IGNORE_CASE)
    }

    fun selectNextActions(
        allActiveTasks: List<TaskEntity>,
        prefs: UserPreferences,
        snapshot: CircadianSnapshot? = null,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        excludeTaskIds: Set<String> = emptySet(),
        completedTaskIds: Set<String> = emptySet(),
        pinnedFocusTaskId: String? = null,
        overrideMood: WillpowerMood? = null,
        fatigueScore: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        projectedTimeline: List<CircadianSnapshot> = emptyList()
    ): UnifiedNextActionResult {
        val dayStart = startOfLocalDay(nowMillis)
        val dayEnd = startOfNextLocalDay(dayStart) - 1L
        val effectiveActiveTasks = allActiveTasks.filter {
            it.status == TaskStatus.ACTIVE && it.id !in completedTaskIds && it.isSchedulableUserTask()
        }
        val activeIds = effectiveActiveTasks.map { it.id }.toSet()

        val schedulableCandidates = effectiveActiveTasks.filter { task ->
            if (task.id in excludeTaskIds) return@filter false
            if (task.quadrant == Quadrant.ELIMINATE) return@filter false
            if (task.waitingFor.isNotBlank()) return@filter false
            if (isBlockedByDependencyOrPart(task, activeIds, effectiveActiveTasks)) return@filter false
            val scheduledStart = task.resolveScheduledEpochMillis(nowMillis)
            val sDate = task.effectiveScheduledDateMillis()
            val isFutureDay = (scheduledStart != null && scheduledStart > dayEnd) || (sDate != null && sDate > dayEnd)
            !isFutureDay
        }

        if (schedulableCandidates.isEmpty()) {
            return UnifiedNextActionResult()
        }

        val mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, nowMillis)
        val rawPsych = NextUpMlEngine.computePsychologicalState(
            mlState = mlState,
            moodJson = prefs.dailyWillpowerMoodJson,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val isRescuePreset = prefs.activePresetId == FlowPresetEntity.BUILT_IN_LOW_WILL_RESCUE
        val effectiveMood = overrideMood
            ?: rawPsych.effectiveMood.takeUnless { isRescuePreset && rawPsych.manualMoodToday == null }
            ?: WillpowerMood.LOW_WILL
        val effectivePsych = rawPsych.copy(
            effectiveMood = effectiveMood,
            isLowMotivationMode = rawPsych.isLowMotivationMode ||
                effectiveMood == WillpowerMood.LOW_WILL ||
                effectiveMood == WillpowerMood.STRESSED ||
                isRescuePreset
        )

        val activeContext = WorkContextPreset.fromName(prefs.activeWorkContextPreset)
        val todayEpochDay = java.time.Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val isOvertimeActive = prefs.overtimeEnabledEpochDay == todayEpochDay
        val availableEnergy = (snapshot?.usableEnergy ?: 70).coerceIn(0, 100)
        val phase = snapshot?.phase ?: EnergyPhase.REBOUND
        val contextSnapshot = MlContextSnapshot(
            activeWorkContext = activeContext,
            projectedTimeline = projectedTimeline
        )

        var filteredByContext = 0
        var filteredByWindowOrCooldown = 0
        val evaluated = mutableListOf<RankedNextAction>()
        val windowFallbackEvaluated = mutableListOf<RankedNextAction>()

        for (task in schedulableCandidates) {
            val scheduledStart = task.resolveScheduledEpochMillis(nowMillis)
            val plannedMins = TaskBlockPlan.plannedMinutes(task).coerceAtLeast(15)
            val isScheduledNow = scheduledStart != null &&
                nowMillis in (scheduledStart - 15 * 60_000L)..(scheduledStart + plannedMins * 60_000L)
            val isPinned = task.id == pinnedFocusTaskId

            val eval = NextUpMlEngine.evaluateTask(
                task = task,
                mlState = mlState,
                psychState = effectivePsych,
                availableEnergy = availableEnergy,
                phase = phase,
                fatigueScore = fatigueScore,
                dayProgressRatio = dayProgressRatio,
                nowMillis = nowMillis,
                wakeHour = prefs.wakeUpHour,
                isPinnedInFocus = isPinned,
                isScheduledNow = isScheduledNow,
                zoneId = zoneId,
                contextSnapshot = contextSnapshot,
                activeScheduledWindowStartMillis = scheduledStart
            )

            if (eval.isHiddenByContextPreset && !isPinned) {
                filteredByContext++
                continue
            }

            val isMoveToTomorrow = eval.cooldownReason == com.neuroflow.app.domain.ml.SkipReason.MOVE_TO_TOMORROW
            val isHiddenNonOverride = eval.isHiddenByWindowOrCooldown && !isPinned
            val isScheduledToday = scheduledStart != null || task.effectiveScheduledDateMillis() != null
            val baseScore = computeUnifiedScore(
                task = task,
                eval = eval,
                prefs = prefs,
                availableEnergy = availableEnergy,
                isScheduledNow = isScheduledNow,
                isScheduledToday = isScheduledToday,
                isPinned = isPinned,
                isRescuePreset = isRescuePreset,
                nowMillis = nowMillis
            )
            val doorway = eval.recommend2mStarter || (isRescuePreset && plannedMins >= 15)
            val candidateAction = RankedNextAction(
                task = task,
                score = if (isHiddenNonOverride) baseScore - 8.0 else baseScore,
                mlEvaluation = eval,
                recommendTwoMinuteDoorway = doorway,
                reasonSummary = eval.reasonSummary.orEmpty().ifBlank {
                    when {
                        isScheduledNow -> "Scheduled for right now"
                        task.isFrog -> "Daily Frog priority"
                        doorway -> "2-minute doorway recommended"
                        else -> "Best match for current energy"
                    }
                }
            )

            if (isHiddenNonOverride) {
                filteredByWindowOrCooldown++
                if (isOvertimeActive && !eval.isHiddenByCooldown && !isMoveToTomorrow) {
                    evaluated += candidateAction
                } else {
                    windowFallbackEvaluated += candidateAction
                }
                continue
            }

            evaluated += candidateAction
        }

        val sorted = if (evaluated.isNotEmpty()) {
            evaluated.sortedWith(
                compareByDescending<RankedNextAction> { it.score }
                    .thenByDescending { it.task.isFrog }
                    .thenBy { it.task.priority.ordinal }
                    .thenBy { it.task.id }
            )
        } else {
            windowFallbackEvaluated.sortedWith(
                compareBy<RankedNextAction> { it.mlEvaluation.isHiddenByCooldown }
                    .thenBy { it.mlEvaluation.cooldownSkippedAtMillis ?: 0L }
                    .thenByDescending { it.score }
                    .thenByDescending { it.task.isFrog }
                    .thenBy { it.task.priority.ordinal }
                    .thenBy { it.task.id }
            )
        }

        return UnifiedNextActionResult(
            rankedActions = sorted,
            recommendedAction = sorted.firstOrNull(),
            filteredOutByContextCount = filteredByContext,
            filteredOutByWindowOrCooldownCount = filteredByWindowOrCooldown
        )
    }

    fun isTaskSchedulableNow(
        task: TaskEntity,
        allActiveTasks: List<TaskEntity>,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (task.status != TaskStatus.ACTIVE || !task.isSchedulableUserTask()) return false
        if (task.quadrant == Quadrant.ELIMINATE || task.waitingFor.isNotBlank()) return false
        val dayEnd = startOfNextLocalDay(startOfLocalDay(nowMillis)) - 1L
        val scheduledStart = task.resolveScheduledEpochMillis(nowMillis)
        val sDate = task.effectiveScheduledDateMillis()
        if ((scheduledStart != null && scheduledStart > dayEnd) || (sDate != null && sDate > dayEnd)) return false
        val activeIds = allActiveTasks.filter { it.status == TaskStatus.ACTIVE }.map { it.id }.toSet()
        return !isBlockedByDependencyOrPart(task, activeIds, allActiveTasks)
    }

    private fun isBlockedByDependencyOrPart(
        task: TaskEntity,
        activeIds: Set<String>,
        activeTasks: List<TaskEntity>
    ): Boolean {
        if (task.dependencyIds().any { it in activeIds }) return true

        val partNum = PART_NUM_ID_REGEX.find(task.id)?.groupValues?.get(1)?.toIntOrNull()
            ?: PART_NUM_TITLE_REGEX.find(task.title)?.groupValues?.get(1)?.toIntOrNull()
        val isContinuation = (partNum != null && partNum >= 2) ||
            task.id.endsWith("_part2") ||
            task.id.contains("#part2") ||
            task.parentTaskId != null

        if (!isContinuation) return false

        val parentSlug = task.parentTaskId ?: task.id.replace(PARENT_SLUG_REGEX, "")
        val isParentActive = (task.parentTaskId != null && task.parentTaskId in activeIds) ||
            (parentSlug != task.id && parentSlug in activeIds)
        if (isParentActive) return true

        val hasPartRegex = task.id.contains(PART_NUM_ID_REGEX)
        if (hasPartRegex) {
            val part1Id = task.id.replace(PART_PREFIX_REGEX, "$1" + "1")
            if (part1Id != task.id && part1Id in activeIds) return true
            if (partNum != null) {
                val prevActive = (1 until partNum).any { prevPart ->
                    val prevId = task.id.replace(PART_PREFIX_REGEX, "$1$prevPart")
                    prevId != task.id && prevId in activeIds
                }
                if (prevActive) return true
            }
        } else if (task.parentTaskId != null && partNum != null && partNum > 1) {
            val earlierPartActive = activeTasks.any { other ->
                other.id in activeIds &&
                    other.id != task.id &&
                    (other.parentTaskId == task.parentTaskId || other.id == task.parentTaskId) &&
                    (PART_NUM_TITLE_REGEX.find(other.title)?.groupValues?.get(1)?.toIntOrNull() ?: 1) < partNum
            }
            if (earlierPartActive) return true
        }
        return false
    }

    private fun computeUnifiedScore(
        task: TaskEntity,
        eval: MlTaskEvaluation,
        prefs: UserPreferences,
        availableEnergy: Int,
        isScheduledNow: Boolean,
        isScheduledToday: Boolean,
        isPinned: Boolean,
        isRescuePreset: Boolean,
        nowMillis: Long
    ): Double {
        var score = 50.0
        if (isPinned) score += 40.0
        if (isScheduledNow) {
            score += 22.0 * prefs.weightPlanBoost
        } else if (isScheduledToday) {
            score += 6.0 * prefs.weightPlanBoost
        }
        if (task.isFrog) score += 16.0 * prefs.weightFrogBonus
        if (!task.goalId.isNullOrBlank()) {
            score += 10.0
            if (task.hasRemainingRepetitions()) {
                score += 5.0
            }
        }

        score += when (task.quadrant) {
            Quadrant.DO_FIRST -> 14.0
            Quadrant.SCHEDULE -> 8.0
            Quadrant.DELEGATE -> 2.0
            Quadrant.ELIMINATE -> -25.0
        } * prefs.weightQuadrant

        score += when (task.priority) {
            Priority.HIGH -> 10.0
            Priority.MEDIUM -> 5.0
            Priority.LOW -> 1.0
        } * prefs.weightPriorityLevel

        val deadline = task.resolveDeadlineEpochMillis(nowMillis)
        if (deadline != null) {
            val hoursUntilDue = (deadline - nowMillis) / 3_600_000.0
            val urgencyPoints = when {
                hoursUntilDue > 0.0 && hoursUntilDue <= 6.0 -> 28.0
                hoursUntilDue > 6.0 && hoursUntilDue <= 14.0 -> 24.0
                hoursUntilDue in -12.0..0.0 -> 21.0
                hoursUntilDue in -36.0..-12.0 -> 16.0
                hoursUntilDue < -36.0 -> 13.0
                hoursUntilDue <= 24.0 -> 14.0
                hoursUntilDue <= 72.0 -> 6.0
                else -> 0.0
            }
            score += urgencyPoints * prefs.weightDeadlineUrgency
        }

        val energyFit = when (task.energyLevel) {
            EnergyLevel.HIGH -> when {
                availableEnergy >= 70 -> 10.0
                availableEnergy >= 50 -> 2.0
                else -> -12.0
            }
            EnergyLevel.MEDIUM -> when {
                availableEnergy in 45..80 -> 7.0
                else -> 2.0
            }
            EnergyLevel.LOW -> when {
                availableEnergy < 50 -> 10.0
                availableEnergy >= 75 -> -4.0
                else -> 4.0
            }
        }
        score += energyFit * prefs.weightCircadianMatch

        val plannedMins = TaskBlockPlan.plannedMinutes(task)
        if (isRescuePreset) {
            score += when {
                plannedMins <= 15 -> 9.0
                plannedMins <= 30 -> 4.0
                plannedMins >= 60 -> -6.0
                else -> 0.0
            }
        }

        score += eval.mlDeltaPoints
        return score
    }
}
