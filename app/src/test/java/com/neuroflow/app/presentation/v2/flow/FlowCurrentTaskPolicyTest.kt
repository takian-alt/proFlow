package com.neuroflow.app.presentation.v2.flow

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.SchedulableTaskMapper
import com.neuroflow.app.domain.service.TaskScoreBreakdown
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FlowCurrentTaskPolicyTest {

    private val zone: ZoneId = ZoneId.systemDefault()
    private val testDate: LocalDate = LocalDate.of(2026, 12, 5)

    private fun epochAt(hour: Int, minute: Int = 0): Long =
        testDate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun sampleBreakdown(taskId: String, totalScore: Double) = TaskScoreBreakdown(
        taskId = taskId,
        totalScore = totalScore,
        urgencyScore = totalScore,
        impactScore = totalScore,
        energyFitScore = totalScore,
        momentumScore = totalScore,
        bufferedDurationMinutes = 30
    )

    @Test
    fun `active or paused focus session pins focus task above scheduled and higher-scoring tasks`() {
        val now = epochAt(14, 15)
        val dayStart = startOfLocalDay(now)

        val focusTask = TaskEntity(id = "focus-task", title = "Deep Spec", status = TaskStatus.ACTIVE)
        val scheduledTask = TaskEntity(
            id = "sched-task",
            title = "Scheduled Sync",
            scheduledDate = dayStart,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 60,
            status = TaskStatus.ACTIVE
        )
        val highTask = TaskEntity(id = "high-task", title = "Urgent Pitch", priority = Priority.HIGH, status = TaskStatus.ACTIVE)

        val tasks = listOf(focusTask, scheduledTask, highTask)
        val scores = mapOf("focus-task" to 40.0, "sched-task" to 70.0, "high-task" to 95.0)
        val windows = tasks.mapNotNull { t ->
            FlowCurrentTaskPolicy.resolveActiveScheduledWindow(t, now, zone)?.let { t.id to it }
        }.toMap()

        val runningResult = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = scores,
            activeScheduledWindowsById = windows,
            activeFocusSession = FocusService.Companion.ActiveFocusSession(
                taskId = "focus-task",
                taskTitle = "Deep Spec",
                remainingSeconds = 900,
                totalSeconds = 1500,
                isPaused = false
            ),
            selectedTag = null,
            nowMillis = now
        )
        assertEquals("focus-task", runningResult.heroTask?.id)
        assertEquals(FlowHeroSyncStatus.IN_FOCUS, runningResult.heroSyncStatus)

        val pausedResult = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = scores,
            activeScheduledWindowsById = windows,
            activeFocusSession = FocusService.Companion.ActiveFocusSession(
                taskId = "focus-task",
                taskTitle = "Deep Spec",
                remainingSeconds = 600,
                totalSeconds = 1500,
                isPaused = true
            ),
            selectedTag = null,
            nowMillis = now
        )
        assertEquals("focus-task", pausedResult.heroTask?.id)
        assertEquals(FlowHeroSyncStatus.FOCUS_PAUSED, pausedResult.heroSyncStatus)
    }

    @Test
    fun `explicit scheduled window covering now promotes task to hero and top of Today queue`() {
        val now = epochAt(14, 20)
        val dayStart = startOfLocalDay(now)

        val scheduledNowTask = TaskEntity(
            id = "sched-now",
            title = "Client Design Review",
            scheduledDate = dayStart,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 45,
            status = TaskStatus.ACTIVE
        )
        val unscheduledHighTask = TaskEntity(
            id = "unsched-high",
            title = "High Score Backlog",
            priority = Priority.HIGH,
            status = TaskStatus.ACTIVE
        )

        val tasks = listOf(unscheduledHighTask, scheduledNowTask)
        val windows = tasks.mapNotNull { t ->
            FlowCurrentTaskPolicy.resolveActiveScheduledWindow(t, now, zone)?.let { t.id to it }
        }.toMap()

        assertNotNull(windows["sched-now"])
        assertEquals("14:00–14:45", windows["sched-now"]?.formattedRange)

        val result = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = mapOf("sched-now" to 55.0, "unsched-high" to 92.0),
            activeScheduledWindowsById = windows,
            activeFocusSession = null,
            selectedTag = null,
            nowMillis = now
        )

        assertEquals("sched-now", result.heroTask?.id)
        assertEquals(FlowHeroSyncStatus.SCHEDULED_NOW, result.heroSyncStatus)
        assertEquals("14:00–14:45", result.heroScheduledWindowLabel)
        assertEquals("sched-now", result.orderedTasks.first().id)
    }

    @Test
    fun `unscheduled backlog intraday time hint does not trigger scheduled now`() {
        val now = epochAt(14, 20)
        val backlogHintTask = TaskEntity(
            id = "backlog-hint",
            title = "Unscheduled Idea",
            scheduledDate = null,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 60,
            isScheduleLocked = false,
            status = TaskStatus.ACTIVE
        )
        assertNull(FlowCurrentTaskPolicy.resolveActiveScheduledWindow(backlogHintTask, now, zone))
    }

    @Test
    fun `unified energy plus priority score drives both hero task and ordered Today queue consistently`() {
        val now = epochAt(21, 30)
        val highEnergyFrog = TaskEntity(
            id = "frog-heavy",
            title = "Deep Architecture Refactor",
            energyLevel = EnergyLevel.HIGH,
            isFrog = true,
            status = TaskStatus.ACTIVE
        )
        val lowEnergyTask = TaskEntity(
            id = "low-light",
            title = "Inbox Zero Sweep",
            energyLevel = EnergyLevel.LOW,
            plannedBlockMinutes = 20,
            status = TaskStatus.ACTIVE
        )

        val tasks = listOf(highEnergyFrog, lowEnergyTask)
        val unifiedScores = tasks.associate { task ->
            val schedulable = SchedulableTaskMapper.toSchedulableTask(task, allContextTasks = tasks)
            val baseBreakdown = sampleBreakdown(task.id, 65.0)
            task.id to FlowCurrentTaskPolicy.computeUnifiedEnergyPriorityScore(
                task = task,
                schedulable = schedulable,
                breakdown = baseBreakdown,
                currentEnergyZone = EnergyLevel.LOW,
                isWindDown = true,
                frogBonusWeight = 1.0,
                nowMillis = now
            )
        }

        val result = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = unifiedScores,
            activeScheduledWindowsById = emptyMap(),
            activeFocusSession = null,
            selectedTag = null,
            nowMillis = now
        )

        assertEquals("low-light", result.heroTask?.id)
        assertEquals(FlowHeroSyncStatus.UNIFIED_RANK, result.heroSyncStatus)
        assertEquals(listOf("low-light", "frog-heavy"), result.orderedTasks.map { it.id })
    }

    @Test
    fun `tag filter aligns hero task and Today queue to matching subset when not Focus-pinned`() {
        val now = epochAt(10, 0)
        val deepTask = TaskEntity(id = "deep-1", title = "Design Engine", tags = "deepwork", status = TaskStatus.ACTIVE)
        val adminTask = TaskEntity(id = "admin-1", title = "Pay Rent", tags = "admin", status = TaskStatus.ACTIVE)
        val tasks = listOf(deepTask, adminTask)

        val result = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = mapOf("deep-1" to 90.0, "admin-1" to 60.0),
            activeScheduledWindowsById = emptyMap(),
            activeFocusSession = null,
            selectedTag = "#admin",
            nowMillis = now
        )

        assertEquals("admin-1", result.heroTask?.id)
        assertEquals(listOf("admin-1"), result.tagFilteredTasks.map { it.id })
    }
}
