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
}
