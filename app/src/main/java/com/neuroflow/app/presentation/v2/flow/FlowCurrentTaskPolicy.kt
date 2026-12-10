package com.neuroflow.app.presentation.v2.flow

import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.domain.ml.MlTaskEvaluation
import com.neuroflow.app.domain.ml.SkipReason
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.SchedulableTask
import com.neuroflow.app.domain.service.TaskScoreBreakdown
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

enum class FlowHeroSyncStatus {
    IN_FOCUS,
    FOCUS_PAUSED,
    SCHEDULED_NOW,
    UNIFIED_RANK
}

data class ActiveScheduledWindow(
    val startMillis: Long,
    val endMillis: Long,
    val formattedRange: String
)

data class FlowTaskSyncResult(
    val heroTask: TaskEntity?,
    val heroSyncStatus: FlowHeroSyncStatus,
    val heroScheduledWindowLabel: String?,
    val orderedTasks: List<TaskEntity>,
    val tagFilteredTasks: List<TaskEntity>
)

object FlowCurrentTaskPolicy {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /**
     * Returns an [ActiveScheduledWindow] if [task] has an explicit scheduled time block
     * overlapping [nowMillis]. Unscheduled backlog tasks with only a date-less intraday
     * hint are excluded so they do not falsely hijack the hero card.
     */
    fun resolveActiveScheduledWindow(
        task: TaskEntity,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ActiveScheduledWindow? {
        val rawTime = task.scheduledTime ?: return null
        val hasExplicitDateOrLock = rawTime >= ONE_DAY_MILLIS ||
            task.scheduledDate != null ||
            task.habitDate != null ||
            task.isScheduleLocked
        if (!hasExplicitDateOrLock) return null

        val startMillis = task.resolveScheduledEpochMillis(nowMillis) ?: return null
        val durationMinutes = TaskBlockPlan.plannedMinutes(task).coerceAtLeast(15)
        val endMillis = startMillis + durationMinutes * 60_000L
        if (nowMillis < startMillis || nowMillis >= endMillis) return null

        val startTime = Instant.ofEpochMilli(startMillis).atZone(zoneId).toLocalTime()
        val endTime = Instant.ofEpochMilli(endMillis).atZone(zoneId).toLocalTime()
        return ActiveScheduledWindow(
            startMillis = startMillis,
            endMillis = endMillis,
            formattedRange = "${startTime.format(TIME_FMT)}–${endTime.format(TIME_FMT)}"
        )
    }

    /**
     * Single unified Energy + Priority composite score shared across the Flow hero card,
     * priority score badge, and Today queue ordering.
     */
    fun computeUnifiedEnergyPriorityScore(
        task: TaskEntity,
        schedulable: SchedulableTask,
        breakdown: TaskScoreBreakdown,
        currentEnergyZone: EnergyLevel,
        isWindDown: Boolean,
        frogBonusWeight: Double,
        nowMillis: Long,
        mlDeltaPoints: Double = 0.0
    ): Double {
        val energyDiff = abs(task.energyLevel.ordinal - currentEnergyZone.ordinal)
        val zoneAffinity = when (energyDiff) {
            0 -> 6.0
            1 -> 2.0
            else -> -2.0
        }
        val isAcuteDeadline = schedulable.deadlineMillis != null &&
            schedulable.deadlineMillis - nowMillis <= 4 * 3_600_000L
        val isLowCognitive = task.energyLevel == EnergyLevel.LOW || (
            task.energyLevel != EnergyLevel.HIGH &&
                !task.isFrog &&
                task.taskType != TaskType.ANALYTICAL &&
                !task.tags.contains("deepwork", ignoreCase = true) &&
                !task.contextTag.equals("deepwork", ignoreCase = true)
            )
        val windDownDelta = if (isWindDown) {
            when {
                isLowCognitive -> 14.0 - (TaskBlockPlan.plannedMinutes(task).coerceAtLeast(0) * 0.08)
                !isAcuteDeadline && (task.energyLevel == EnergyLevel.HIGH || task.isFrog) -> -20.0
                else -> 0.0
            }
        } else 0.0
        val frogBoost = if (task.isFrog && (!isWindDown || isAcuteDeadline)) {
            6.0 * frogBonusWeight
        } else 0.0
        val personalBoost = if (schedulable.isPersonalTask) 4.0 else 0.0

        return breakdown.totalScore + zoneAffinity + windDownDelta + frogBoost + personalBoost + mlDeltaPoints
    }

    fun matchesTagFilter(task: TaskEntity, selectedTag: String?): Boolean {
        if (selectedTag.isNullOrBlank() || selectedTag.equals("All", ignoreCase = true)) {
            return true
        }
        val query = selectedTag.removePrefix("#").removePrefix("@").trim()
        val wordRegex = Regex("""(?i)(?:^|\s)[#@]?\Q$query\E(?=\s|$)""")
        val hasMatchingTag = (task.tags.split(",") + task.contextTag)
            .map { it.trim().removePrefix("#").removePrefix("@") }
            .filter { it.isNotBlank() }
            .any { it.equals(query, ignoreCase = true) }
        return hasMatchingTag || wordRegex.containsMatchIn(task.title)
    }

    fun resolveHeroAndQueue(
        allActiveTasks: List<TaskEntity>,
        actionableIds: Set<String>,
        queuePool: List<TaskEntity>,
        unifiedScoresByTaskId: Map<String, Double>,
        activeScheduledWindowsById: Map<String, ActiveScheduledWindow>,
        activeFocusSession: FocusService.Companion.ActiveFocusSession?,
        selectedTag: String?,
        nowMillis: Long,
        mlEvaluationsByTaskId: Map<String, MlTaskEvaluation> = emptyMap()
    ): FlowTaskSyncResult {
        val comparator = compareBy<TaskEntity> { mlEvaluationsByTaskId[it.id]?.isHiddenByWindowOrCooldown == true }
            .thenByDescending { activeScheduledWindowsById.containsKey(it.id) }
            .thenByDescending { unifiedScoresByTaskId[it.id] ?: 0.0 }
            .thenBy { it.scheduledTime == null }
            .thenBy { it.resolveScheduledEpochMillis(nowMillis) ?: Long.MAX_VALUE }
            .thenByDescending { it.isFrog }
            .thenByDescending { it.createdAt }

        val orderedQueue = queuePool.sortedWith(comparator)
        val tagFilteredQueue = orderedQueue.filter { matchesTagFilter(it, selectedTag) }

        val pinnedFocusTask = activeFocusSession?.let { session ->
            allActiveTasks.firstOrNull { it.id == session.taskId && it.status == TaskStatus.ACTIVE }
        }
        if (pinnedFocusTask != null) {
            val status = if (activeFocusSession.isPaused) {
                FlowHeroSyncStatus.FOCUS_PAUSED
            } else {
                FlowHeroSyncStatus.IN_FOCUS
            }
            return FlowTaskSyncResult(
                heroTask = pinnedFocusTask,
                heroSyncStatus = status,
                heroScheduledWindowLabel = activeScheduledWindowsById[pinnedFocusTask.id]?.formattedRange,
                orderedTasks = orderedQueue,
                tagFilteredTasks = tagFilteredQueue
            )
        }

        val primaryHero = tagFilteredQueue.firstOrNull {
            it.id in actionableIds && mlEvaluationsByTaskId[it.id]?.isHiddenByWindowOrCooldown != true
        } ?: orderedQueue.firstOrNull {
            it.id in actionableIds &&
                matchesTagFilter(it, selectedTag) &&
                mlEvaluationsByTaskId[it.id]?.isHiddenByWindowOrCooldown != true
        }

        val heroCandidate = primaryHero ?: run {
            val endOfTodayMillis = startOfNextLocalDay(startOfLocalDay(nowMillis)) - 1L
            val isEligibleFallback: (TaskEntity) -> Boolean = { task ->
                if (task.id !in actionableIds) {
                    false
                } else {
                    val eval = mlEvaluationsByTaskId[task.id]
                    val scheduledDate = task.effectiveScheduledDateMillis()
                    eval?.isHiddenByContextPreset != true &&
                        eval?.cooldownReason != SkipReason.MOVE_TO_TOMORROW &&
                        (scheduledDate == null || scheduledDate <= endOfTodayMillis)
                }
            }
            val fallbackComparator = compareBy<TaskEntity> {
                mlEvaluationsByTaskId[it.id]?.isHiddenByCooldown == true
            }
                .thenBy { mlEvaluationsByTaskId[it.id]?.cooldownSkippedAtMillis ?: 0L }
                .thenBy { mlEvaluationsByTaskId[it.id]?.resurfaceAtMillis ?: Long.MAX_VALUE }
                .thenByDescending { unifiedScoresByTaskId[it.id] ?: 0.0 }

            val fallbackPool = tagFilteredQueue.filter(isEligibleFallback).ifEmpty {
                orderedQueue.filter { matchesTagFilter(it, selectedTag) && isEligibleFallback(it) }
            }
            fallbackPool.sortedWith(fallbackComparator).firstOrNull()
        }

        val heroWindow = heroCandidate?.let { activeScheduledWindowsById[it.id] }
        val status = if (heroWindow != null) {
            FlowHeroSyncStatus.SCHEDULED_NOW
        } else {
            FlowHeroSyncStatus.UNIFIED_RANK
        }

        return FlowTaskSyncResult(
            heroTask = heroCandidate,
            heroSyncStatus = status,
            heroScheduledWindowLabel = heroWindow?.formattedRange,
            orderedTasks = orderedQueue,
            tagFilteredTasks = tagFilteredQueue
        )
    }
}
