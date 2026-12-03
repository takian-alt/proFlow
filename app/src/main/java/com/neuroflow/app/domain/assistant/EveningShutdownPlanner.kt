package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class MorningRolloverAnchor(
    val targetDateMillis: Long,
    val targetTimeOffsetMillis: Long,
    val morningStartEpochMillis: Long,
    val label: String,
    val isAfterMidnightPreWake: Boolean
)

data class EveningShutdownSummary(
    val cycleKey: Long,
    val morningAnchor: MorningRolloverAnchor,
    val completedTodayCount: Int,
    val completedFocusMinutes: Int,
    val tasksToRollOver: List<TaskEntity>,
    val alreadyMorningReadyTasks: List<TaskEntity>
)

/**
 * Sleep-cycle-aware Evening Shutdown planner.
 * Correctly handles post-midnight pre-wake hours (e.g. 12:20 AM before a 7:00 AM wake time):
 * - Treats 00:00..wakeUpHour-1 as the tail of the previous biological day's night cycle.
 * - Keeps tasks already scheduled for >= wakeUpHour on the new morning intact ("Already Ready for This Morning")
 *   instead of mistakenly pushing them to the following day.
 * - Rolls only truly unfinished / overdue / pre-wake tasks to the upcoming post-sleep morning.
 */
object EveningShutdownPlanner {

    fun currentSleepCycleKey(
        nowMillis: Long,
        wakeUpHour: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val safeWakeHour = wakeUpHour.coerceIn(4, 11)
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val logicalDate = if (nowZdt.hour < safeWakeHour) {
            nowZdt.toLocalDate().minusDays(1)
        } else {
            nowZdt.toLocalDate()
        }
        return logicalDate.toEpochDay()
    }

    fun resolveMorningAnchor(
        nowMillis: Long,
        wakeUpHour: Int,
        workDayStartHour: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): MorningRolloverAnchor {
        val safeWakeHour = wakeUpHour.coerceIn(4, 11)
        val safeWorkStart = workDayStartHour.coerceIn(safeWakeHour, 12)
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val isAfterMidnightPreWake = nowZdt.hour < safeWakeHour
        val targetDate: LocalDate = if (isAfterMidnightPreWake) {
            nowZdt.toLocalDate()
        } else {
            nowZdt.toLocalDate().plusDays(1)
        }
        val targetDateMillis = targetDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val morningStartEpochMillis = targetDate
            .atTime(LocalTime.of(safeWakeHour, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val targetTimeOffsetMillis = LocalTime.of(safeWorkStart, 0).toSecondOfDay() * 1000L

        return MorningRolloverAnchor(
            targetDateMillis = targetDateMillis,
            targetTimeOffsetMillis = targetTimeOffsetMillis,
            morningStartEpochMillis = morningStartEpochMillis,
            label = if (isAfterMidnightPreWake) "This Morning" else "Tomorrow Morning",
            isAfterMidnightPreWake = isAfterMidnightPreWake
        )
    }

    fun buildSummary(
        activeTasks: List<TaskEntity>,
        completedTasks: List<TaskEntity>,
        nowMillis: Long,
        wakeUpHour: Int,
        workDayStartHour: Int,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): EveningShutdownSummary {
        val cycleKey = currentSleepCycleKey(nowMillis, wakeUpHour, zoneId)
        val anchor = resolveMorningAnchor(nowMillis, wakeUpHour, workDayStartHour, zoneId)
        val cycleDate = LocalDate.ofEpochDay(cycleKey)
        val cycleStartMillis = cycleDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val nextDayEndBoundary = Instant.ofEpochMilli(anchor.targetDateMillis)
            .atZone(zoneId)
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()

        val completedInCycle = completedTasks.filter { task ->
            val completedAt = task.completedAt ?: task.updatedAt
            completedAt >= cycleStartMillis && completedAt <= nowMillis + 60_000L
        }
        val completedFocusMinutes = completedInCycle.sumOf { task ->
            task.actualDurationMinutes?.toInt()?.takeIf { it > 0 } ?: TaskBlockPlan.plannedMinutes(task)
        }

        val tasksToRollOver = mutableListOf<TaskEntity>()
        val alreadyMorningReady = mutableListOf<TaskEntity>()

        activeTasks
            .filter { it.status == TaskStatus.ACTIVE && it.waitingFor.isBlank() }
            .forEach { task ->
                val effectiveDate = task.effectiveScheduledDateMillis()
                val resolvedStart = task.resolveScheduledEpochMillis()

                when {
                    // Scheduled specifically on the upcoming post-sleep morning (e.g. 9 AM when it is 12:20 AM)
                    resolvedStart != null &&
                        resolvedStart >= anchor.morningStartEpochMillis &&
                        resolvedStart < nextDayEndBoundary -> {
                        alreadyMorningReady.add(task)
                    }
                    // Scheduled for the upcoming morning day without a clock time (when NOT after midnight, i.e. already set for tomorrow)
                    effectiveDate != null &&
                        !anchor.isAfterMidnightPreWake &&
                        effectiveDate >= anchor.targetDateMillis &&
                        effectiveDate < nextDayEndBoundary -> {
                        alreadyMorningReady.add(task)
                    }
                    // Scheduled before the post-sleep morning (overdue, yesterday, today pre-sleep, or pre-wake 12:20 AM block)
                    resolvedStart != null && resolvedStart < anchor.morningStartEpochMillis -> {
                        tasksToRollOver.add(task)
                    }
                    // Scheduled for current biological day (or today without time during after-midnight) -> rollover target
                    effectiveDate != null && effectiveDate < nextDayEndBoundary -> {
                        if (anchor.isAfterMidnightPreWake && effectiveDate >= anchor.targetDateMillis && task.scheduledTime == null) {
                            // Unclocked task already dated for the new calendar day at 12:20 AM -> ready for this morning!
                            alreadyMorningReady.add(task)
                        } else {
                            tasksToRollOver.add(task)
                        }
                    }
                    // Deadline is due before the upcoming morning ends and task has no future scheduled slot
                    task.deadlineDate != null && task.deadlineDate < anchor.morningStartEpochMillis -> {
                        tasksToRollOver.add(task)
                    }
                }
            }

        return EveningShutdownSummary(
            cycleKey = cycleKey,
            morningAnchor = anchor,
            completedTodayCount = completedInCycle.size,
            completedFocusMinutes = completedFocusMinutes,
            tasksToRollOver = tasksToRollOver.sortedByDescending { it.isFrog },
            alreadyMorningReadyTasks = alreadyMorningReady.sortedBy { it.resolveScheduledEpochMillis() ?: Long.MAX_VALUE }
        )
    }

    /**
     * Rolls [task] safely to the upcoming post-sleep morning without wiping locked tasks on other days.
     */
    fun rollTaskToMorning(
        task: TaskEntity,
        anchor: MorningRolloverAnchor,
        nowMillis: Long = System.currentTimeMillis()
    ): TaskEntity {
        val clearStaleClockTime = !task.isScheduleLocked
        return task.copy(
            scheduledDate = anchor.targetDateMillis,
            scheduledTime = if (clearStaleClockTime) null else task.scheduledTime,
            isAutoScheduled = clearStaleClockTime,
            postponeCount = task.postponeCount + 1,
            updatedAt = nowMillis
        )
    }
}
