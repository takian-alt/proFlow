package com.neuroflow.app.domain.scheduler

import com.neuroflow.app.data.calendar.CalendarSyncRepository
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.CognitiveBlockCategory
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.DailyBlueprintCoachingResult
import com.neuroflow.app.domain.service.DailyCircadianSummary
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.DefaultTaskSchedulerService
import com.neuroflow.app.domain.service.EnergyDemand
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.GeminiAiOnlineService
import com.neuroflow.app.domain.service.SchedulableTask
import com.neuroflow.app.domain.service.ScheduledPlacement
import com.neuroflow.app.domain.service.SchedulingOutcome
import com.neuroflow.app.domain.service.TaskCategory
import com.neuroflow.app.domain.service.TaskSchedulerService
import com.neuroflow.app.domain.service.TimeSlotWindow
import com.neuroflow.app.worker.ScheduleAutoTasksWorker
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AutoScheduleBugAuditRegressionTest {

    // --- Fix 1: Subtask & Part-1 Non-Self-Blocking ---

    @Test
    fun `isPartBlocked does not self-block subtasks or part1 tasks, but blocks part2 while part1 active`() {
        val parent = TaskEntity(id = "parent_1", title = "Parent Project")
        val subtask = TaskEntity(id = "sub_1", title = "Subtask A", parentTaskId = "parent_1")
        val part1 = TaskEntity(id = "task_a#part1", title = "Deep Spec (Part 1/2)")
        val part2 = TaskEntity(id = "task_a#part2", title = "Deep Spec (Part 2/2)")
        val dependent = TaskEntity(id = "dep_1", title = "Deploy", dependsOnTaskIds = "parent_1")

        val allActive = listOf(parent, subtask, part1, part2, dependent)
        val activeIds = allActive.map { it.id }.toSet()

        assertFalse(
            "Subtask with parentTaskId must not be treated as blocked",
            ScheduleAutoTasksWorker.isPartBlocked(subtask, activeIds, allActive)
        )
        assertFalse(
            "Split Part 1 must never block itself",
            ScheduleAutoTasksWorker.isPartBlocked(part1, activeIds, allActive)
        )
        assertTrue(
            "Split Part 2 must remain blocked while Part 1 is still active",
            ScheduleAutoTasksWorker.isPartBlocked(part2, activeIds, allActive)
        )
        val blockedIds = ScheduleAutoTasksWorker.buildBlockedTaskIds(listOf(dependent), allActive)
        assertTrue(
            "Task whose incomplete dependency is outside the scheduling batch must remain blocked",
            dependent.id in blockedIds
        )

        val withoutPart1 = allActive.filterNot { it.id == part1.id }
        assertFalse(
            "Split Part 2 should unblock once Part 1 is completed",
            ScheduleAutoTasksWorker.isPartBlocked(part2, withoutPart1.map { it.id }.toSet(), withoutPart1)
        )
    }

    // --- Fix 4: Chronotype Resolution Precedence ---

    @Test
    fun `resolveChronotype honors manual override over quiz and falls back to MEQ bands`() {
        val manualWins = UserPreferences(
            manualChronotype = ChronotypeProfile.DEFINITE_MORNING.name,
            quizChronotype = ChronotypeProfile.DEFINITE_EVENING.name,
            quizPeakEnabled = true,
            meqScore = 30
        )
        assertEquals(ChronotypeProfile.DEFINITE_MORNING, SchedulingContextFactory.resolveChronotype(manualWins))

        val quizWhenManualBlank = UserPreferences(
            manualChronotype = null,
            quizChronotype = ChronotypeProfile.MODERATE_EVENING.name,
            quizPeakEnabled = true,
            meqScore = 65
        )
        assertEquals(ChronotypeProfile.MODERATE_EVENING, SchedulingContextFactory.resolveChronotype(quizWhenManualBlank))

        val meqFallbackWhenQuizDisabled = UserPreferences(
            manualChronotype = null,
            quizChronotype = ChronotypeProfile.DEFINITE_EVENING.name,
            quizPeakEnabled = false,
            meqScore = 72
        )
        assertEquals(ChronotypeProfile.DEFINITE_MORNING, SchedulingContextFactory.resolveChronotype(meqFallbackWhenQuizDisabled))
    }

    // --- Fix 7: DST-Safe & Zone-Aware splitMillisToDateAndTime ---

    @Test
    fun `splitMillisToDateAndTime clamps timeOffset on 25-hour fall-back DST day and honors zoneId`() {
        val nyZone = ZoneId.of("America/New_York")
        // Nov 1, 2026 is US fall-back DST (25-hour day: 23:30 is 24.5h after midnight!)
        val dstLateNight = LocalDate.of(2026, 11, 1)
            .atTime(LocalTime.of(23, 30))
            .atZone(nyZone)
            .toInstant()
            .toEpochMilli()

        val (dateMillis, timeOffset) = ScheduleAutoTasksWorker.splitMillisToDateAndTime(dstLateNight, nyZone)
        val expectedDayStart = LocalDate.of(2026, 11, 1).atStartOfDay(nyZone).toInstant().toEpochMilli()

        assertEquals(expectedDayStart, dateMillis)
        assertTrue(
            "timeOffset must stay strictly below 24h even on 25-hour DST days (was $timeOffset)",
            timeOffset in 0L until 86_400_000L
        )
    }

    // --- Fix 8: Hydration & Snack Micro-Boosters Do Not Block Calendar Slots ---

    @Test
    fun `HYDRATION and SNACK cognitive blocks do not block task scheduling slots`() {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 11, 21)
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val nineAm = dayStart + 9 * 3_600_000L

        val scheduler = DefaultTaskSchedulerService(DefaultCircadianEnergyService())
        val task = SchedulableTask(
            id = "deep_1",
            title = "Write Architecture RFC",
            category = TaskCategory.DEEP_WORK,
            priority = 2,
            estimatedMinutes = 60,
            energyDemand = EnergyDemand.HIGH,
            quadrant = Quadrant.DO_FIRST,
            createdAtMillis = dayStart
        )

        // Place a Hydration block right in the middle of 9:00-10:00 (9:20-9:35)
        // and a Snack block at 9:40-9:50; constrain workday to strictly 9:00-10:00
        val microBoosters = listOf(
            CognitiveBlockWindow(
                startMinuteOfDay = 9 * 60 + 20,
                endMinuteOfDay = 9 * 60 + 35,
                category = CognitiveBlockCategory.HYDRATION,
                label = "Hydration",
                explicitStartMillis = nineAm + 20 * 60_000L,
                explicitEndMillis = nineAm + 35 * 60_000L
            ),
            CognitiveBlockWindow(
                startMinuteOfDay = 9 * 60 + 40,
                endMinuteOfDay = 9 * 60 + 50,
                category = CognitiveBlockCategory.SNACK,
                label = "Snack",
                explicitStartMillis = nineAm + 40 * 60_000L,
                explicitEndMillis = nineAm + 50 * 60_000L
            )
        )

        val outcome = scheduler.scheduleDayWithOutcome(
            tasks = listOf(task),
            dayDate = day,
            nowMillis = dayStart + 8 * 3_600_000L,
            wakeTimeMillis = dayStart + 7 * 3_600_000L,
            lastSleepDurationMinutes = 480,
            busyWindows = emptyList(),
            zoneId = zone,
            chronotype = ChronotypeProfile.INTERMEDIATE,
            physiologicalBlocks = microBoosters,
            workDayStartHour = 9,
            workDayEndHour = 10
        )

        assertEquals(
            "60m task must still fit inside 9:00-10:00 despite HYDRATION and SNACK markers",
            1,
            outcome.placements.size
        )
        assertTrue(outcome.deferrals.isEmpty())
    }

    // --- Fix 2, 3 & 5: Overtime Mode Capacity, Low-Energy Tasks & Midnight workDayEnd=0 ---

    @Test
    fun `blueprint honors overtime +120m capacity, schedules LOW-energy tasks without cognitive drain, and handles workDayEnd=0`() = runBlocking {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val schedulerService = mockk<TaskSchedulerService>(relaxed = true)
        val circadian = mockk<CircadianEnergyService>(relaxed = true)
        val gemini = mockk<GeminiAiOnlineService>(relaxed = true)
        val sleepRepo = mockk<SleepTelemetryRepository>(relaxed = true)
        val prefsStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val calendarRepo = mockk<CalendarSyncRepository>(relaxed = true)

        val zone = ZoneId.systemDefault()
        // Overtime Mode is explicitly scoped to today's date
        val targetDate = LocalDate.now(zone)
        val dayStart = targetDate.atStartOfDay(zone).toInstant().toEpochMilli()

        coEvery { prefsStore.preferencesFlow } returns flowOf(
            UserPreferences(
                dailyDeepWorkTargetMinutes = 240,
                overtimeEnabledEpochDay = targetDate.toEpochDay(),
                workDayStart = 8,
                workDayEnd = 0, // Midnight end-of-day (must NOT clamp to 00:45!)
                wakeUpHour = 7,
                sleepHour = 23
            )
        )
        every { sleepRepo.observeAllSleepLogs() } returns flowOf(emptyList())
        every {
            circadian.computeDailySummary(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns DailyCircadianSummary(
            currentSnapshot = CircadianSnapshot(
                timestampMillis = dayStart + 10 * 3_600_000L,
                usableEnergy = 75,
                homeostaticPressureS = 0.35,
                circadianAlertnessC = 0.75,
                focusDepletionPenalty = 0.0,
                phase = EnergyPhase.PEAK
            ),
            peakWindowStartHour = 9,
            peakWindowEndHour = 12,
            peakEnergyScore = 80,
            dipWindowStartHour = 14,
            dipWindowEndHour = 16,
            recommendedDeepWorkMinutes = 240
        )
        every { circadian.evaluateSnapshot(any(), any(), any(), any(), any()) } returns CircadianSnapshot(
            timestampMillis = dayStart + 10 * 3_600_000L,
            usableEnergy = 75,
            homeostaticPressureS = 0.35,
            circadianAlertnessC = 0.75,
            focusDepletionPenalty = 0.0,
            phase = EnergyPhase.PEAK
        )
        coEvery {
            gemini.generateDailyBlueprintCoaching(any(), any(), any(), any(), any(), any(), any(), any())
        } returns DailyBlueprintCoachingResult(
            headline = "Overtime Plan",
            strategyBody = "Stay paced.",
            peakRecommendation = "Morning focus"
        )

        val lockedPrecommitted = TaskEntity(
            id = "locked_full",
            title = "All-Morning Deep Sprint",
            estimatedDurationMinutes = 240,
            energyLevel = EnergyLevel.HIGH,
            isScheduleLocked = true,
            scheduledDate = dayStart,
            scheduledTime = 8 * 3_600_000L
        )
        val highTask = TaskEntity(
            id = "high_ot",
            title = "Overtime Architecture Review",
            estimatedDurationMinutes = 60,
            energyLevel = EnergyLevel.HIGH
        )
        val lowTask = TaskEntity(
            id = "low_admin",
            title = "Clear Inbox",
            estimatedDurationMinutes = 30,
            energyLevel = EnergyLevel.LOW
        )
        coEvery { taskRepo.getActiveTasks() } returns listOf(lockedPrecommitted, highTask, lowTask)
        coEvery { taskRepo.observeCompletedTasks() } returns flowOf(emptyList())

        val capturedCapacity = slot<Int>()
        val capturedWorkEnd = slot<Int>()
        every {
            schedulerService.scheduleDayWithOutcome(
                tasks = any(),
                dayDate = any(),
                nowMillis = any(),
                wakeTimeMillis = any(),
                lastSleepDurationMinutes = any(),
                busyWindows = any(),
                protectedSlots = any(),
                calibrationRatio = any(),
                forceReplan = any(),
                zoneId = any(),
                naps = any(),
                chronotype = any(),
                manualPeakStartHour = any(),
                priorityWeights = any(),
                learnedProfile = any(),
                rollingAverageSleepMinutes = any(),
                physiologicalBlocks = any(),
                stimulantDoses = any(),
                socialJetlagLagHours = any(),
                activeUncompletedTaskIds = any(),
                workDayStartHour = any(),
                workDayEndHour = capture(capturedWorkEnd),
                dailyCognitiveCapacityMinutes = capture(capturedCapacity),
                rejectionPatternsJson = any(),
                categoryCalibrationRatios = any()
            )
        } answers {
            val tasks = arg<List<SchedulableTask>>(0)
            val placements = tasks.mapIndexed { idx, t ->
                val start = dayStart + (13 + idx * 2) * 3_600_000L
                ScheduledPlacement(
                    task = t,
                    window = TimeSlotWindow(start, start + t.estimatedMinutes * 60_000L),
                    score = 88.0
                )
            }
            SchedulingOutcome(placements = placements, deferrals = emptyList())
        }

        val orchestrator = DailyBlueprintOrchestrator(
            taskRepository = taskRepo,
            schedulerService = schedulerService,
            circadianEnergyService = circadian,
            geminiAiOnlineService = gemini,
            sleepTelemetryRepository = sleepRepo,
            preferencesDataStore = prefsStore,
            calendarSyncRepository = calendarRepo
        )

        val blueprint = orchestrator.generateBlueprint(
            targetDateMillis = dayStart,
            forceReplan = true
        )

        assertEquals("workDayEnd=0 should pass through cleanly to scheduler", 0, capturedWorkEnd.captured)
        assertEquals("Overtime Mode must pass expanded 120m capacity when base remaining is 0", 120, capturedCapacity.captured)
        assertTrue(
            "Overtime HIGH task must NOT be dropped by base remainingCapacity == 0",
            blueprint.items.any { it.task.id == "high_ot" }
        )
        assertTrue(
            "LOW-energy task must also be included without being dropped by cognitive cap",
            blueprint.items.any { it.task.id == "low_admin" }
        )
    }

    // --- Fix 6: Split-Pair Atomicity in applyBlueprint ---

    @Test
    fun `applyBlueprint never orphans Part 2 when Part 1 is unchecked and restores clean title when Part 2 unchecked`() = runBlocking {
        val taskRepo = mockk<TaskRepository>(relaxed = true)
        val schedulerService = mockk<TaskSchedulerService>(relaxed = true)
        val circadian = mockk<CircadianEnergyService>(relaxed = true)
        val gemini = mockk<GeminiAiOnlineService>(relaxed = true)
        val sleepRepo = mockk<SleepTelemetryRepository>(relaxed = true)
        val prefsStore = mockk<UserPreferencesDataStore>(relaxed = true)
        val calendarRepo = mockk<CalendarSyncRepository>(relaxed = true)

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()

        val original = TaskEntity(
            id = "big_task",
            title = "Build Compiler",
            estimatedDurationMinutes = 120,
            energyLevel = EnergyLevel.HIGH
        )
        coEvery { taskRepo.getById("big_task") } returns original

        val orchestrator = DailyBlueprintOrchestrator(
            taskRepository = taskRepo,
            schedulerService = schedulerService,
            circadianEnergyService = circadian,
            geminiAiOnlineService = gemini,
            sleepTelemetryRepository = sleepRepo,
            preferencesDataStore = prefsStore,
            calendarSyncRepository = calendarRepo
        )

        val part1Task = original.copy(
            id = "big_task#part1",
            title = "Build Compiler (Part 1/2)",
            estimatedDurationMinutes = 60
        )
        val part2Task = original.copy(
            id = "big_task#part2",
            title = "Build Compiler (Part 2/2)",
            estimatedDurationMinutes = 60
        )

        val blueprint = DailyBlueprint(
            targetDateMillis = dayStart,
            plannedMinutes = 120,
            capacityTargetMinutes = 240,
            capacityUtilizationPercent = 0.5f,
            aiStrategyRationale = "Split session",
            items = listOf(
                BlueprintTaskItem(
                    task = part1Task,
                    proposedStartMillis = dayStart + 9 * 3_600_000L,
                    proposedEndMillis = dayStart + 10 * 3_600_000L,
                    energyPhase = EnergyPhase.PEAK,
                    isDuringPeak = true
                ),
                BlueprintTaskItem(
                    task = part2Task,
                    proposedStartMillis = dayStart + 11 * 3_600_000L,
                    proposedEndMillis = dayStart + 12 * 3_600_000L,
                    energyPhase = EnergyPhase.PEAK,
                    isDuringPeak = true
                )
            ),
            overflowTasks = emptyList()
        )

        // Case A: Only Part 2 selected (Part 1 unchecked) -> must NOT insert orphaned Part 2
        val resultA = orchestrator.applyBlueprint(blueprint, includedTaskIds = setOf("big_task#part2"))
        assertEquals("Orphaned Part 2 without Part 1 must not be committed", 0, resultA.committedCount)
        coVerify(exactly = 0) { taskRepo.insert(any()) }

        // Case B: Only Part 1 selected (Part 2 unchecked) -> updates base task with clean title and full duration
        val updatedSlot = slot<TaskEntity>()
        coEvery { taskRepo.update(capture(updatedSlot)) } returns Unit

        val resultB = orchestrator.applyBlueprint(blueprint, includedTaskIds = setOf("big_task#part1"))
        assertEquals(1, resultB.committedCount)
        assertEquals("Build Compiler", updatedSlot.captured.title)
        assertEquals(120, updatedSlot.captured.estimatedDurationMinutes)
        coVerify(exactly = 0) { taskRepo.insert(any()) }
    }
}
