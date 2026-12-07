package com.neuroflow.app.presentation.v2.flow

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.domain.ml.MlTaskEvaluation
import com.neuroflow.app.domain.ml.SkipReason
import com.neuroflow.app.domain.ml.TimeWindowResolution
import com.neuroflow.app.domain.ml.TimeWindowSource
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskTimeWindow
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

    private fun evalFor(
        taskId: String,
        isHiddenByWindowOrCooldown: Boolean = false,
        isHiddenByCooldown: Boolean = false,
        isHiddenByWindow: Boolean = false,
        isHiddenByContextPreset: Boolean = false,
        cooldownReason: SkipReason? = null,
        resurfaceAtMillis: Long? = null,
        cooldownSkippedAtMillis: Long? = null
    ) = MlTaskEvaluation(
        taskId = taskId,
        mlDeltaPoints = 0.0,
        predictedProbability = 0.5,
        ucbBonusPoints = 0.0,
        bayesianDeltaPoints = 0.0,
        reasonSummary = null,
        timeWindowResolution = TimeWindowResolution(
            window = TaskTimeWindow.ANYTIME,
            source = TimeWindowSource.NONE,
            isInWindow = !isHiddenByWindow,
            isClosingSoon = false,
            nextWindowStartMillis = resurfaceAtMillis
        ),
        isHiddenByWindowOrCooldown = isHiddenByWindowOrCooldown,
        hiddenReason = null,
        resurfaceAtMillis = resurfaceAtMillis,
        recommend2mStarter = false,
        isHiddenByContextPreset = isHiddenByContextPreset,
        isHiddenByCooldown = isHiddenByCooldown,
        isHiddenByWindow = isHiddenByWindow,
        cooldownReason = cooldownReason,
        cooldownSkippedAtMillis = cooldownSkippedAtMillis
    )

    @Test
    fun `hidden scheduled-now task drops below active non-hidden task and promotes next task`() {
        val now = epochAt(14, 20)
        val dayStart = startOfLocalDay(now)

        val scheduledNowTask = TaskEntity(
            id = "sched-now",
            title = "Scheduled Design Block",
            scheduledDate = dayStart,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 60,
            status = TaskStatus.ACTIVE
        )
        val nextTask = TaskEntity(
            id = "next-active",
            title = "Write Release Notes",
            priority = Priority.MEDIUM,
            status = TaskStatus.ACTIVE
        )

        val tasks = listOf(scheduledNowTask, nextTask)
        val windows = tasks.mapNotNull { t ->
            FlowCurrentTaskPolicy.resolveActiveScheduledWindow(t, now, zone)?.let { t.id to it }
        }.toMap()
        val evals = mapOf(
            "sched-now" to evalFor(
                taskId = "sched-now",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                cooldownReason = SkipReason.QUICK_SKIP,
                resurfaceAtMillis = now + 3_600_000L,
                cooldownSkippedAtMillis = now
            ),
            "next-active" to evalFor(taskId = "next-active")
        )

        val result = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = mapOf("sched-now" to 85.0, "next-active" to 55.0),
            activeScheduledWindowsById = windows,
            activeFocusSession = null,
            selectedTag = null,
            nowMillis = now,
            mlEvaluationsByTaskId = evals
        )

        assertEquals("next-active", result.heroTask?.id)
        assertEquals(FlowHeroSyncStatus.UNIFIED_RANK, result.heroSyncStatus)
        assertEquals(listOf("next-active", "sched-now"), result.orderedTasks.map { it.id })
    }

    @Test
    fun `exhausting non-hidden tasks falls back to soonest cooldown excluding move-to-tomorrow and context mismatch and rotates`() {
        val now = epochAt(11, 0)
        val dayStart = startOfLocalDay(now)
        val tomorrowStart = startOfNextLocalDay(dayStart)

        val ctxMismatch = TaskEntity(id = "ctx-mismatch", title = "Errand", status = TaskStatus.ACTIVE)
        val moveTomorrow = TaskEntity(
            id = "move-tomorrow",
            title = "Deferred Tomorrow",
            scheduledDate = tomorrowStart,
            status = TaskStatus.ACTIVE
        )
        val wrongWindow = TaskEntity(id = "wrong-window", title = "Evening Chores", status = TaskStatus.ACTIVE)
        val laterCooldown = TaskEntity(id = "cd-later", title = "Later Cooldown", status = TaskStatus.ACTIVE)
        val soonestA = TaskEntity(id = "cd-soon-a", title = "Soonest A", status = TaskStatus.ACTIVE)
        val soonestB = TaskEntity(id = "cd-soon-b", title = "Soonest B", status = TaskStatus.ACTIVE)

        val tasks = listOf(ctxMismatch, moveTomorrow, wrongWindow, laterCooldown, soonestA, soonestB)
        val scores = mapOf(
            "ctx-mismatch" to 99.0,
            "move-tomorrow" to 98.0,
            "wrong-window" to 95.0,
            "cd-later" to 90.0,
            "cd-soon-a" to 60.0,
            "cd-soon-b" to 70.0
        )

        val evalsRound1 = mapOf(
            "ctx-mismatch" to evalFor(
                taskId = "ctx-mismatch",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                isHiddenByContextPreset = true,
                resurfaceAtMillis = now + 300_000L,
                cooldownSkippedAtMillis = now - 10_000L
            ),
            "move-tomorrow" to evalFor(
                taskId = "move-tomorrow",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                cooldownReason = SkipReason.MOVE_TO_TOMORROW,
                resurfaceAtMillis = now + 300_000L,
                cooldownSkippedAtMillis = now - 10_000L
            ),
            "wrong-window" to evalFor(
                taskId = "wrong-window",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = false,
                isHiddenByWindow = true,
                resurfaceAtMillis = now + 600_000L
            ),
            "cd-later" to evalFor(
                taskId = "cd-later",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                cooldownReason = SkipReason.LOWER_PRIORITY,
                resurfaceAtMillis = now + 7_200_000L,
                cooldownSkippedAtMillis = now - 600_000L
            ),
            "cd-soon-a" to evalFor(
                taskId = "cd-soon-a",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                cooldownReason = SkipReason.QUICK_SKIP,
                resurfaceAtMillis = now + 1_800_000L,
                cooldownSkippedAtMillis = now - 5_000L
            ),
            "cd-soon-b" to evalFor(
                taskId = "cd-soon-b",
                isHiddenByWindowOrCooldown = true,
                isHiddenByCooldown = true,
                cooldownReason = SkipReason.QUICK_SKIP,
                resurfaceAtMillis = now + 1_800_000L,
                cooldownSkippedAtMillis = now - 1_000L
            )
        )

        val round1 = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = scores,
            activeScheduledWindowsById = emptyMap(),
            activeFocusSession = null,
            selectedTag = null,
            nowMillis = now,
            mlEvaluationsByTaskId = evalsRound1
        )
        assertEquals("cd-soon-a", round1.heroTask?.id)

        // Simulate skipping cd-soon-a again so its cooldownSkippedAtMillis becomes newer than cd-soon-b
        val evalsRound2 = evalsRound1.toMutableMap().apply {
            put(
                "cd-soon-a",
                evalFor(
                    taskId = "cd-soon-a",
                    isHiddenByWindowOrCooldown = true,
                    isHiddenByCooldown = true,
                    cooldownReason = SkipReason.QUICK_SKIP,
                    resurfaceAtMillis = now + 1_800_000L,
                    cooldownSkippedAtMillis = now + 1_000L
                )
            )
        }
        val round2 = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = tasks,
            actionableIds = tasks.map { it.id }.toSet(),
            queuePool = tasks,
            unifiedScoresByTaskId = scores,
            activeScheduledWindowsById = emptyMap(),
            activeFocusSession = null,
            selectedTag = null,
            nowMillis = now,
            mlEvaluationsByTaskId = evalsRound2
        )
        assertEquals("cd-soon-b", round2.heroTask?.id)
    }
}
