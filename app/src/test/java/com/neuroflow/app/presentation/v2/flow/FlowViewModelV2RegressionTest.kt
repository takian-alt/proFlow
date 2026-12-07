package com.neuroflow.app.presentation.v2.flow

import android.content.Context
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TaskMicroStepEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.model.Recurrence
import com.neuroflow.app.domain.model.StepByStepPlanCodec
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.determineCategory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class FlowViewModelV2RegressionTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(AutonomyNudgeEngine)
        every { AutonomyNudgeEngine.scheduleNudge(any<Context>(), any<TaskEntity>()) } returns Unit
        every { AutonomyNudgeEngine.cancelNudge(any<Context>(), any<String>()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(AutonomyNudgeEngine)
        Dispatchers.resetMain()
    }

    @Test
    fun `toggleMicroStep updates both Room micro-step entity and serialized ifThenPlan`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)

        val step0 = TaskMicroStepEntity(id = "ms-0", taskId = "t-ms", title = "Open file", sortOrder = 0, isCompleted = false)
        val step1 = TaskMicroStepEntity(id = "ms-1", taskId = "t-ms", title = "Write spec", sortOrder = 1, isCompleted = false)
        val task = TaskEntity(
            id = "t-ms",
            title = "Write Architecture",
            ifThenPlan = "[ ] Open file\n[ ] Write spec"
        )

        coEvery { taskRepo.getById("t-ms") } returns task
        coEvery { taskRepo.getMicroSteps("t-ms") } returns listOf(step0, step1)
        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(task))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())
        every { prefsDataStore.preferencesFlow } returns MutableStateFlow(UserPreferences())

        val vm = FlowViewModelV2(taskRepository = taskRepo, preferencesDataStore = prefsDataStore)
        vm.toggleMicroStep("t-ms", 1)
        advanceUntilIdle()

        coVerify(exactly = 1) { taskRepo.toggleMicroStepCompleted(step1) }
        val updatedSlot = slot<TaskEntity>()
        coVerify { taskRepo.update(capture(updatedSlot)) }
        val parsed = StepByStepPlanCodec.parse(updatedSlot.captured.ifThenPlan)
        assertEquals(2, parsed.size)
        assertFalse(parsed[0].completed)
        assertTrue(parsed[1].completed)
    }

    @Test
    fun `undoCompleteTask restores pre-complete habitStreak habitDate and deletes spawned occurrence`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)

        val todayStart = startOfLocalDay(System.currentTimeMillis())
        val recurringTask = TaskEntity(
            id = "habit-undo-1",
            title = "Daily Mobility",
            recurrence = Recurrence.DAILY,
            habitStreak = 7,
            habitDate = todayStart,
            isHabitual = true
        )
        val spawnedTask = recurringTask.copy(id = "habit-undo-1-next", habitStreak = 8)

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(recurringTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())
        every { prefsDataStore.preferencesFlow } returns MutableStateFlow(UserPreferences(totalTasksCompleted = 10))
        coEvery { taskRepo.completeAndRecur(recurringTask, any()) } returns "habit-undo-1-next"
        coEvery { taskRepo.getById("habit-undo-1-next") } returns spawnedTask

        val vm = FlowViewModelV2(taskRepository = taskRepo, preferencesDataStore = prefsDataStore)
        vm.completeTask(recurringTask)
        advanceUntilIdle()

        vm.undoCompleteTask()
        advanceUntilIdle()

        coVerify(exactly = 1) { taskRepo.delete(spawnedTask) }
        coVerify {
            taskRepo.update(match {
                it.id == "habit-undo-1" &&
                    it.status == TaskStatus.ACTIVE &&
                    it.habitStreak == 7 &&
                    it.habitDate == todayStart &&
                    it.completedAt == null
            })
        }
    }

    @Test
    fun `isEveningShutdownTime dynamically respects user workDayEnd hour`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences(workDayEnd = 19))

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(emptyList())
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val fixed1930 = LocalDate.of(2026, 4, 15).atTime(19, 30)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { fixed1930 }
        )

        val stateAtWorkEnd19 = vm.uiState.filter { !it.isLoading }.first()
        assertTrue(stateAtWorkEnd19.isEveningShutdownTime)

        prefsFlow.value = UserPreferences(workDayEnd = 21)
        val stateAtWorkEnd21 = vm.uiState.filter { !it.isLoading && it.preferences.workDayEnd == 21 }.first()
        assertFalse(stateAtWorkEnd21.isEveningShutdownTime)
    }

    @Test
    fun `unscheduled backlog tasks with intraday scheduledTime hint are not falsely flagged overdue`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)

        val nowAtNoon = LocalDate.of(2026, 4, 15).atTime(12, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val backlogTasks = (1..4).map { idx ->
            TaskEntity(
                id = "backlog-hint-$idx",
                title = "Backlog Task $idx",
                scheduledDate = null,
                scheduledTime = 6 * 3600_000L, // < ONE_DAY_MILLIS time hint, not an epoch date
                status = TaskStatus.ACTIVE
            )
        }

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(backlogTasks)
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())
        every { prefsDataStore.preferencesFlow } returns MutableStateFlow(UserPreferences())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAtNoon }
        )

        val state = vm.uiState.filter { !it.isLoading }.first()
        assertFalse(
            "Unscheduled backlog tasks with intraday time hints must not trigger false overdue prompt",
            state.showZeroGuiltPrompt
        )

        vm.freshStartRollover()
        advanceUntilIdle()

        coVerify(exactly = 0) { taskRepo.update(any()) }
    }

    @Test
    fun `recommendedTask matches task scheduled right now and aligns with filteredTasks head`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)

        val nowAt1415 = LocalDate.of(2026, 4, 15).atTime(14, 15)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val dayStart = startOfLocalDay(nowAt1415)

        val scheduledNowTask = TaskEntity(
            id = "sched-now-vm",
            title = "Scheduled Design Block",
            scheduledDate = dayStart,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 60,
            priority = com.neuroflow.app.domain.model.Priority.LOW,
            status = TaskStatus.ACTIVE
        )
        val urgentUnscheduledTask = TaskEntity(
            id = "unsched-urgent-vm",
            title = "Urgent Unscheduled Task",
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            isFrog = true,
            status = TaskStatus.ACTIVE
        )

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(urgentUnscheduledTask, scheduledNowTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())
        every { prefsDataStore.preferencesFlow } returns MutableStateFlow(UserPreferences())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAt1415 }
        )

        val state = vm.uiState.filter { !it.isLoading }.first()
        assertEquals("sched-now-vm", state.recommendedTask?.id)
        assertEquals("sched-now-vm", state.filteredTasks.firstOrNull()?.id)
        assertEquals(FlowHeroSyncStatus.SCHEDULED_NOW, state.heroSyncStatus)
        assertEquals("14:00–15:00", state.heroScheduledWindowLabel)
    }

    @Test
    fun `skipNextUpTask immediately promotes next task activates low motivation and undoSkipNextUpTask restores`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveNextUpMlStateJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(nextUpMlStateJson = firstArg())
        }
        coEvery { prefsDataStore.saveDailyWillpowerMoodJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(dailyWillpowerMoodJson = firstArg())
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val nowAt1000 = LocalDate.of(2026, 4, 15).atTime(10, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val frogTask = TaskEntity(
            id = "task-hero-1",
            title = "Write quarterly investor memo",
            isFrog = true,
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            quadrant = com.neuroflow.app.domain.model.Quadrant.DO_FIRST,
            plannedBlockMinutes = 60,
            status = TaskStatus.ACTIVE
        )
        val secondTask = TaskEntity(
            id = "task-next-2",
            title = "Review pull request",
            priority = com.neuroflow.app.domain.model.Priority.MEDIUM,
            plannedBlockMinutes = 20,
            status = TaskStatus.ACTIVE
        )

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(frogTask, secondTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAt1000 }
        )

        val initialState = vm.uiState.filter { !it.isLoading }.first()
        assertEquals("task-hero-1", initialState.recommendedTask?.id)

        vm.skipNextUpTask(frogTask, com.neuroflow.app.domain.ml.SkipReason.FEELING_LAZY)
        advanceUntilIdle()

        val afterSkipState = vm.uiState.filter { !it.isLoading && it.lastSkippedTaskUndoAvailable }.first()
        assertEquals("task-next-2", afterSkipState.recommendedTask?.id)
        assertTrue(afterSkipState.psychologicalState.isLowMotivationMode)
        assertEquals(1, afterSkipState.mlSignalCount)

        vm.undoSkipNextUpTask()
        advanceUntilIdle()

        val afterUndoState = vm.uiState.filter { !it.isLoading && !it.lastSkippedTaskUndoAvailable }.first()
        assertEquals("task-hero-1", afterUndoState.recommendedTask?.id)
        assertEquals(0, afterUndoState.mlSignalCount)
    }

    @Test
    fun `setWorkContextPreset updates active context hides mismatched tasks and toggles back to Anywhere`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveActiveWorkContextPreset(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(activeWorkContextPreset = firstArg())
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val errandTask = TaskEntity(
            id = "ctx-errand-vm",
            title = "Pick up groceries at store",
            isFrog = true,
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            status = TaskStatus.ACTIVE
        )
        val deskTask = TaskEntity(
            id = "ctx-desk-vm",
            title = "Code repository review",
            priority = com.neuroflow.app.domain.model.Priority.MEDIUM,
            status = TaskStatus.ACTIVE
        )
        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(errandTask, deskTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val nowAt1100 = LocalDate.of(2026, 4, 15).atTime(11, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAt1100 }
        )

        val initialState = vm.uiState.filter { !it.isLoading }.first()
        assertEquals(com.neuroflow.app.domain.ml.WorkContextPreset.ANYWHERE, initialState.activeWorkContext)
        assertEquals(0, initialState.hiddenByContextCount)

        vm.setWorkContextPreset(com.neuroflow.app.domain.ml.WorkContextPreset.AT_DESK)
        advanceUntilIdle()

        val deskState = vm.uiState.filter {
            !it.isLoading && it.activeWorkContext == com.neuroflow.app.domain.ml.WorkContextPreset.AT_DESK
        }.first()
        assertEquals(1, deskState.hiddenByContextCount)
        assertEquals("ctx-desk-vm", deskState.recommendedTask?.id)

        // Clicking active preset again toggles back to ANYWHERE
        vm.setWorkContextPreset(com.neuroflow.app.domain.ml.WorkContextPreset.AT_DESK)
        advanceUntilIdle()

        val resetState = vm.uiState.filter {
            !it.isLoading && it.activeWorkContext == com.neuroflow.app.domain.ml.WorkContextPreset.ANYWHERE
        }.first()
        assertEquals(0, resetState.hiddenByContextCount)
    }

    @Test
    fun `recordPickedInstead and logRestBreak booster wake TOO_DRAINING cooldown in FlowViewModelV2`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveNextUpMlStateJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(nextUpMlStateJson = firstArg())
        }
        coEvery { prefsDataStore.saveDailyWillpowerMoodJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(dailyWillpowerMoodJson = firstArg())
        }
        coEvery { prefsDataStore.recordRestBreak(any(), any(), any()) } coAnswers {
            val mins = firstArg<Int>()
            val src = secondArg<com.neuroflow.app.domain.assistant.RestBreakSource>()
            val at = thirdArg<Long>()
            val log = com.neuroflow.app.domain.assistant.RestBreakLog(
                id = "rest_${at}_$mins",
                completedAtMillis = at,
                durationMinutes = mins,
                source = src
            )
            prefsFlow.value = prefsFlow.value.copy(
                restBreakLogsJson = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.encodeRestBreakLogs(listOf(log)),
                lastRestCheckInPromptAtMillis = at
            )
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        var clock = LocalDate.of(2026, 4, 15).atTime(10, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val heroTask = TaskEntity(
            id = "hero-drain",
            title = "Complex system architecture audit",
            isFrog = true,
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            energyLevel = com.neuroflow.app.domain.model.EnergyLevel.HIGH,
            plannedBlockMinutes = 60,
            status = TaskStatus.ACTIVE
        )
        val otherTask = TaskEntity(
            id = "other-picked",
            title = "Respond to team notes",
            priority = com.neuroflow.app.domain.model.Priority.MEDIUM,
            energyLevel = com.neuroflow.app.domain.model.EnergyLevel.LOW,
            plannedBlockMinutes = 15,
            status = TaskStatus.ACTIVE
        )

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(heroTask, otherTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { clock }
        )

        val initialState = vm.uiState.filter { !it.isLoading }.first()
        assertEquals("hero-drain", initialState.recommendedTask?.id)

        // Pairwise signal when user picks otherTask instead of heroTask
        vm.recordPickedInstead(otherTask)
        advanceUntilIdle()
        val afterPicked = vm.uiState.filter { !it.isLoading && it.mlSignalCount >= 1 }.first()
        val parsedAfterPicked = com.neuroflow.app.domain.ml.NextUpMlEngine.parseState(
            afterPicked.preferences.nextUpMlStateJson,
            clock
        )
        assertEquals(1, parsedAfterPicked.pairwiseUpdatesCount)
        assertEquals("other-picked", parsedAfterPicked.pendingPairwiseChoice?.chosenTaskId)

        // Skip hero as TOO_DRAINING, advance 15m, log a rest break, and verify cooldown wakes
        vm.skipNextUpTask(heroTask, com.neuroflow.app.domain.ml.SkipReason.TOO_DRAINING)
        advanceUntilIdle()
        val afterSkip = vm.uiState.filter { !it.isLoading && it.lastSkippedTaskUndoAvailable }.first()
        assertEquals("other-picked", afterSkip.recommendedTask?.id)

        clock += 15 * 60_000L
        vm.logRestBreak(20)
        advanceUntilIdle()

        val parsedAfterRest = com.neuroflow.app.domain.ml.NextUpMlEngine.parseState(
            prefsFlow.value.nextUpMlStateJson,
            clock
        )
        assertFalse(
            "Rest break energy boost should wake TOO_DRAINING cooldown for hero-drain",
            parsedAfterRest.taskCooldowns.containsKey("hero-drain")
        )
    }

    @Test
    fun `skipNextUpTask bridges overlapping reasons to SchedulingFeedbackStore and undo restores cleanly`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveNextUpMlStateJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(nextUpMlStateJson = firstArg())
        }
        coEvery { prefsDataStore.updatePreferences(any()) } coAnswers {
            val transform = firstArg<(UserPreferences) -> UserPreferences>()
            prefsFlow.value = transform(prefsFlow.value)
        }
        coEvery {
            prefsDataStore.recordSchedulingFeedback(any(), any(), any(), any(), any(), any())
        } coAnswers {
            val cat = arg<String>(0)
            val hour = arg<Int>(1)
            val isNeg = arg<Boolean>(2)
            val ts = arg<Long>(3)
            val reasonTag = arg<String?>(4)
            val isWknd = arg<Boolean?>(5)
            val nextJson = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.recordFeedback(
                currentJson = prefsFlow.value.schedulingRejectionsJson,
                category = cat,
                hour = hour,
                isNegative = isNeg,
                timestampMillis = ts,
                reasonTag = reasonTag,
                isWeekend = isWknd
            )
            prefsFlow.value = prefsFlow.value.copy(schedulingRejectionsJson = nextJson)
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val morningClock = LocalDate.of(2026, 4, 15).atTime(9, 30)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val task = TaskEntity(
            id = "bridge-task-1",
            title = "Heavy refactoring sprint",
            energyLevel = com.neuroflow.app.domain.model.EnergyLevel.HIGH,
            plannedBlockMinutes = 45,
            status = TaskStatus.ACTIVE
        )

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(task))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { morningClock }
        )

        vm.uiState.filter { !it.isLoading }.first()

        // Skip for TOO_DRAINING -> should bridge TOO_LOW_ENERGY into SchedulingFeedbackStore at hour 9
        vm.skipNextUpTask(task, com.neuroflow.app.domain.ml.SkipReason.TOO_DRAINING)
        advanceUntilIdle()

        val penaltyAfterSkip = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.computePenalty(
            json = prefsFlow.value.schedulingRejectionsJson,
            category = task.determineCategory().name,
            hour = 9,
            nowMillis = morningClock
        )
        assertTrue(
            "TOO_DRAINING skip should teach SchedulingFeedbackStore a penalty at hour 9 (got $penaltyAfterSkip)",
            penaltyAfterSkip > 5.0
        )

        // Undo skip -> must roll back both Next Up ML and SchedulingFeedbackStore cleanly
        vm.undoSkipNextUpTask()
        advanceUntilIdle()

        val penaltyAfterUndo = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.computePenalty(
            json = prefsFlow.value.schedulingRejectionsJson,
            category = task.determineCategory().name,
            hour = 9,
            nowMillis = morningClock
        )
        assertEquals(0.0, penaltyAfterUndo, 0.001)
    }

    @Test
    fun `skipping a SCHEDULED_NOW task hides it and promotes the next task`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveNextUpMlStateJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(nextUpMlStateJson = firstArg())
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val nowAt1415 = LocalDate.of(2026, 4, 15).atTime(14, 15)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val dayStart = startOfLocalDay(nowAt1415)

        val scheduledNowTask = TaskEntity(
            id = "sched-skip-1",
            title = "Scheduled Architecture Sync",
            scheduledDate = dayStart,
            scheduledTime = 14 * 3_600_000L,
            plannedBlockMinutes = 60,
            priority = com.neuroflow.app.domain.model.Priority.LOW,
            status = TaskStatus.ACTIVE
        )
        val nextTask = TaskEntity(
            id = "next-unsched-2",
            title = "Ship Hotfix PR",
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            status = TaskStatus.ACTIVE
        )

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(listOf(scheduledNowTask, nextTask))
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAt1415 }
        )

        val initial = vm.uiState.filter { !it.isLoading }.first()
        assertEquals("sched-skip-1", initial.recommendedTask?.id)
        assertEquals(FlowHeroSyncStatus.SCHEDULED_NOW, initial.heroSyncStatus)

        vm.skipNextUpTask(scheduledNowTask, com.neuroflow.app.domain.ml.SkipReason.QUICK_SKIP)
        advanceUntilIdle()

        val afterSkip = vm.uiState.filter {
            !it.isLoading && it.recommendedTask?.id == "next-unsched-2"
        }.first()
        assertEquals("next-unsched-2", afterSkip.recommendedTask?.id)
        assertEquals(FlowHeroSyncStatus.UNIFIED_RANK, afterSkip.heroSyncStatus)
        assertTrue(afterSkip.mlEvaluationsByTaskId["sched-skip-1"]?.isHiddenByCooldown == true)
        assertTrue(afterSkip.snoozedTasks.any { it.id == "sched-skip-1" })
    }

    @Test
    fun `snoozedTasks includes skipped tasks beyond 7-item filteredTasks cap and bringBackSkippedTask restores immediately`() = runTest(testDispatcher) {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val prefsFlow = MutableStateFlow(UserPreferences())

        coEvery { prefsDataStore.saveNextUpMlStateJson(any()) } coAnswers {
            prefsFlow.value = prefsFlow.value.copy(nextUpMlStateJson = firstArg())
        }
        every { prefsDataStore.preferencesFlow } returns prefsFlow

        val nowAt1000 = LocalDate.of(2026, 4, 15).atTime(10, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        val heroTask = TaskEntity(
            id = "cap-task-1",
            title = "Hero Task Beyond Cap",
            isFrog = true,
            priority = com.neuroflow.app.domain.model.Priority.HIGH,
            quadrant = com.neuroflow.app.domain.model.Quadrant.DO_FIRST,
            status = TaskStatus.ACTIVE
        )
        val otherTasks = (2..9).map { idx ->
            TaskEntity(
                id = "cap-task-$idx",
                title = "Backlog Item $idx",
                priority = com.neuroflow.app.domain.model.Priority.MEDIUM,
                status = TaskStatus.ACTIVE
            )
        }
        val allTasks = listOf(heroTask) + otherTasks

        every { taskRepo.observeActiveTasks() } returns MutableStateFlow(allTasks)
        every { taskRepo.observeCompletedTasks() } returns MutableStateFlow(emptyList())

        val vm = FlowViewModelV2(
            taskRepository = taskRepo,
            preferencesDataStore = prefsDataStore,
            nowProvider = { nowAt1000 }
        )

        val initial = vm.uiState.filter { !it.isLoading }.first()
        assertEquals("cap-task-1", initial.recommendedTask?.id)
        assertEquals(7, initial.filteredTasks.size)

        vm.skipNextUpTask(heroTask, com.neuroflow.app.domain.ml.SkipReason.QUICK_SKIP)
        advanceUntilIdle()

        val afterSkip = vm.uiState.filter {
            !it.isLoading && it.snoozedTasks.any { t -> t.id == "cap-task-1" }
        }.first()
        assertEquals(7, afterSkip.filteredTasks.size)
        assertFalse(
            "Skipped task drops past the 7-item filteredTasks cap",
            afterSkip.filteredTasks.any { it.id == "cap-task-1" }
        )
        assertTrue(
            "snoozedTasks must still expose skipped task beyond the 7-item filteredTasks cap",
            afterSkip.snoozedTasks.any { it.id == "cap-task-1" }
        )

        vm.bringBackSkippedTask(heroTask)
        advanceUntilIdle()

        val afterBringBack = vm.uiState.filter {
            !it.isLoading && it.recommendedTask?.id == "cap-task-1"
        }.first()
        assertFalse(afterBringBack.snoozedTasks.any { it.id == "cap-task-1" })
        assertFalse(afterBringBack.mlEvaluationsByTaskId["cap-task-1"]?.isHiddenByCooldown == true)
        assertFalse(afterBringBack.lastSkippedTaskUndoAvailable)
        assertEquals("Brought back 'Hero Task Beyond Cap'", afterBringBack.lastActionMessage)
        assertEquals(1, afterBringBack.mlSignalCount)
    }
}
