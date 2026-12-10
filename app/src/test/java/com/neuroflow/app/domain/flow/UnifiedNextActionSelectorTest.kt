package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class UnifiedNextActionSelectorTest {

    private val selector = UnifiedNextActionSelector()
    private val zone: ZoneId = ZoneId.of("UTC")
    private val nowMillis: Long = LocalDate.of(2026, 12, 8)
        .atTime(LocalTime.of(10, 0))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun peakSnapshot() = CircadianSnapshot(
        timestampMillis = nowMillis,
        usableEnergy = 82,
        homeostaticPressureS = 0.25,
        circadianAlertnessC = 0.85,
        focusDepletionPenalty = 0.0,
        phase = EnergyPhase.PEAK
    )

    @Test
    fun `synthetic untracked focus task is strictly excluded from ranked actions`() {
        val synthetic = TaskEntity.createUntrackedFocusTask()
        val realTask = TaskEntity(
            id = "task-real-1",
            title = "Write API docs",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            status = TaskStatus.ACTIVE
        )

        val result = selector.selectNextActions(
            allActiveTasks = listOf(synthetic, realTask),
            prefs = UserPreferences(),
            snapshot = peakSnapshot(),
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(1, result.rankedActions.size)
        assertEquals("task-real-1", result.recommendedTask?.id)
        assertFalse(
            "Synthetic focus task must never be returned as schedulable",
            selector.isTaskSchedulableNow(synthetic, listOf(synthetic, realTask), nowMillis)
        )
    }

    @Test
    fun `low-will rescue preset favors shorter tasks and flags 2-minute doorway on larger tasks`() {
        val heavyTask = TaskEntity(
            id = "heavy-1",
            title = "Deep Refactor",
            estimatedDurationMinutes = 90,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.MEDIUM,
            energyLevel = EnergyLevel.HIGH
        )
        val quickTask = TaskEntity(
            id = "quick-1",
            title = "Send status update",
            estimatedDurationMinutes = 15,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.MEDIUM,
            energyLevel = EnergyLevel.LOW
        )
        val prefs = UserPreferences(activePresetId = FlowPresetEntity.BUILT_IN_LOW_WILL_RESCUE)

        val result = selector.selectNextActions(
            allActiveTasks = listOf(heavyTask, quickTask),
            prefs = prefs,
            snapshot = peakSnapshot().copy(usableEnergy = 45, phase = EnergyPhase.DIP),
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertNotNull(result.recommendedAction)
        assertEquals("quick-1", result.recommendedTask?.id)
        assertTrue(
            "Rescue preset must recommend 2m doorway for >=15m tasks",
            result.isTwoMinuteDoorwayRecommended
        )
    }

    @Test
    fun `deterministic tie-breaking prioritizes Frog then Priority then Task ID`() {
        val frogTask = TaskEntity(
            id = "z-task",
            title = "Core Proposal",
            estimatedDurationMinutes = 45,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            isFrog = true
        )
        val normalHigh = TaskEntity(
            id = "a-task",
            title = "Normal High",
            estimatedDurationMinutes = 45,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            isFrog = false
        )

        val run1 = selector.selectNextActions(
            allActiveTasks = listOf(normalHigh, frogTask),
            prefs = UserPreferences(),
            snapshot = peakSnapshot(),
            nowMillis = nowMillis,
            zoneId = zone
        )
        val run2 = selector.selectNextActions(
            allActiveTasks = listOf(frogTask, normalHigh),
            prefs = UserPreferences(),
            snapshot = peakSnapshot(),
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(run1.rankedActions.map { it.task.id }, run2.rankedActions.map { it.task.id })
        assertEquals("z-task", run1.recommendedTask?.id)
    }

    @Test
    fun `blocked dependency and future-day tasks are filtered out`() {
        val parent = TaskEntity(
            id = "parent-1",
            title = "Design Schema",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST
        )
        val dependent = TaskEntity(
            id = "child-1",
            title = "Write Migration",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            dependsOnTaskIds = "parent-1"
        )
        val tomorrowTask = TaskEntity(
            id = "tomorrow-1",
            title = "Tomorrow Sprint",
            estimatedDurationMinutes = 45,
            quadrant = Quadrant.DO_FIRST,
            scheduledDate = nowMillis + 2L * 86_400_000L
        )

        val result = selector.selectNextActions(
            allActiveTasks = listOf(parent, dependent, tomorrowTask),
            prefs = UserPreferences(),
            snapshot = peakSnapshot(),
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals(listOf("parent-1"), result.rankedActions.map { it.task.id })
    }

    @Test
    fun `overtime mode keeps window-hidden tasks and imminent tomorrow-8am deadline beats stale overdue`() {
        val lateNightMillis = LocalDate.of(2026, 12, 8)
            .atTime(LocalTime.of(22, 48))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val tomorrow8amMillis = LocalDate.of(2026, 12, 9)
            .atTime(LocalTime.of(8, 0))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val twoDaysAgoMillis = lateNightMillis - 48L * 3_600_000L

        val staleOverdue = TaskEntity(
            id = "stale-overdue",
            title = "Old Overdue Task",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            deadlineDate = twoDaysAgoMillis,
            timeWindow = com.neuroflow.app.domain.model.TaskTimeWindow.MORNING
        )
        val tomorrowMorning = TaskEntity(
            id = "tomorrow-8am",
            title = "Due Tomorrow 8 AM",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            deadlineDate = tomorrow8amMillis,
            timeWindow = com.neuroflow.app.domain.model.TaskTimeWindow.MORNING
        )
        val todayEpoch = LocalDate.of(2026, 12, 8).toEpochDay()
        val prefs = UserPreferences(overtimeEnabledEpochDay = todayEpoch)

        val result = selector.selectNextActions(
            allActiveTasks = listOf(staleOverdue, tomorrowMorning),
            prefs = prefs,
            snapshot = peakSnapshot().copy(usableEnergy = 35, phase = EnergyPhase.WIND_DOWN),
            nowMillis = lateNightMillis,
            zoneId = zone
        )

        assertEquals("tomorrow-8am", result.recommendedTask?.id)
        assertEquals(2, result.rankedActions.size)
    }

    @Test
    fun `goal task with remaining repetitions outscores unlinked peer`() {
        val unlinked = TaskEntity(
            id = "peer-1",
            title = "Regular Task",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.MEDIUM
        )
        val goalRep = TaskEntity(
            id = "goal-rep-1",
            title = "Practice DSA",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.MEDIUM,
            goalId = "goal-1",
            targetRepetitions = 5,
            completedRepetitions = 1
        )

        val result = selector.selectNextActions(
            allActiveTasks = listOf(unlinked, goalRep),
            prefs = UserPreferences(),
            snapshot = peakSnapshot(),
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertEquals("goal-rep-1", result.recommendedTask?.id)
    }

    @Test
    fun `skipped move-to-tomorrow task manually brought back to today resurfaces in Next Task`() {
        val lateNightMillis = java.time.Instant.parse("2026-04-06T22:50:00Z").toEpochMilli()
        val skippedAt = lateNightMillis - 10 * 60_000L
        val tomorrowStart = java.time.Instant.parse("2026-04-07T00:00:00Z").toEpochMilli()
        val todayStart = java.time.Instant.parse("2026-04-06T00:00:00Z").toEpochMilli()

        val broughtBackTask = TaskEntity(
            id = "brought-back-1",
            title = "Brought back from tomorrow",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            scheduledDate = todayStart,
            isAutoScheduled = false,
            updatedAt = lateNightMillis - 60_000L
        )
        val mlState = com.neuroflow.app.domain.ml.NextUpMlEngine.parseState("", lateNightMillis).copy(
            taskCooldowns = mapOf(
                broughtBackTask.id to com.neuroflow.app.domain.ml.TaskCooldownEntry(
                    taskId = broughtBackTask.id,
                    resurfaceAtMillis = tomorrowStart + 8 * 3_600_000L,
                    reason = com.neuroflow.app.domain.ml.SkipReason.MOVE_TO_TOMORROW,
                    skippedAtMillis = skippedAt,
                    resurfaceLabel = "Tomorrow 8am"
                )
            )
        )
        val clearedState = com.neuroflow.app.domain.ml.NextUpMlEngine.clearTaskCooldown(mlState, broughtBackTask.id)
        val prefs = UserPreferences(
            nextUpMlStateJson = com.neuroflow.app.domain.ml.NextUpMlEngine.serializeState(clearedState)
        )

        val result = selector.selectNextActions(
            allActiveTasks = listOf(broughtBackTask),
            prefs = prefs,
            snapshot = peakSnapshot(),
            nowMillis = lateNightMillis,
            zoneId = zone
        )

        assertEquals("brought-back-1", result.recommendedTask?.id)
        assertEquals(0, result.filteredOutByWindowOrCooldownCount)
    }

    @Test
    fun `when all tasks are skipped for low energy during overtime mode selector rotates to oldest-skipped task`() {
        val lateNightMillis = java.time.Instant.parse("2026-04-06T22:50:00Z").toEpochMilli()
        val task1 = TaskEntity(
            id = "t1",
            title = "Task 1",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.LOW
        )
        val task2 = TaskEntity(
            id = "t2",
            title = "Task 2",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.MEDIUM
        )
        val task3 = TaskEntity(
            id = "t3",
            title = "Task 3 (highest score, skipped last)",
            estimatedDurationMinutes = 30,
            quadrant = Quadrant.DO_FIRST,
            priority = Priority.HIGH,
            isFrog = true
        )
        val mlState = com.neuroflow.app.domain.ml.NextUpMlEngine.parseState("", lateNightMillis).copy(
            taskCooldowns = mapOf(
                task1.id to com.neuroflow.app.domain.ml.TaskCooldownEntry(
                    taskId = task1.id,
                    resurfaceAtMillis = lateNightMillis + 60 * 60_000L,
                    reason = com.neuroflow.app.domain.ml.SkipReason.TOO_DRAINING,
                    skippedAtMillis = lateNightMillis - 180_000L
                ),
                task2.id to com.neuroflow.app.domain.ml.TaskCooldownEntry(
                    taskId = task2.id,
                    resurfaceAtMillis = lateNightMillis + 45 * 60_000L,
                    reason = com.neuroflow.app.domain.ml.SkipReason.TOO_DRAINING,
                    skippedAtMillis = lateNightMillis - 120_000L
                ),
                task3.id to com.neuroflow.app.domain.ml.TaskCooldownEntry(
                    taskId = task3.id,
                    resurfaceAtMillis = lateNightMillis + 30 * 60_000L,
                    reason = com.neuroflow.app.domain.ml.SkipReason.TOO_DRAINING,
                    skippedAtMillis = lateNightMillis - 10_000L
                )
            )
        )
        val prefs = UserPreferences(
            nextUpMlStateJson = com.neuroflow.app.domain.ml.NextUpMlEngine.serializeState(mlState),
            overtimeEnabledEpochDay = LocalDate.of(2026, 4, 6).toEpochDay()
        )

        val result = selector.selectNextActions(
            allActiveTasks = listOf(task1, task2, task3),
            prefs = prefs,
            snapshot = peakSnapshot(),
            nowMillis = lateNightMillis,
            zoneId = zone
        )

        assertEquals("t1", result.recommendedTask?.id)
    }
}
