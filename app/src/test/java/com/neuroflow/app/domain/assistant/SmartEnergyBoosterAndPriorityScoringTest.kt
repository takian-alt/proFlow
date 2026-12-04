package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.SchedulableTaskMapper
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.DefaultTaskSchedulerService
import com.neuroflow.app.domain.service.EnergyDemand
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.SchedulableTask
import com.neuroflow.app.domain.service.TaskCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SmartEnergyBoosterAndPriorityScoringTest {

    private val zoneId: ZoneId = ZoneId.of("UTC")
    private val testDate: LocalDate = LocalDate.of(2026, 5, 15)
    private val scheduler = DefaultTaskSchedulerService(DefaultCircadianEnergyService())

    private fun epochMillis(hour: Int, minute: Int = 0): Long =
        testDate.atTime(hour, minute).atZone(zoneId).toInstant().toEpochMilli()

    private fun middaySnapshot(now: Long, usableEnergy: Int = 52, phase: EnergyPhase = EnergyPhase.DIP) =
        CircadianSnapshot(
            timestampMillis = now,
            usableEnergy = usableEnergy,
            homeostaticPressureS = 0.54,
            circadianAlertnessC = 0.48,
            focusDepletionPenalty = 0.06,
            phase = phase
        )

    // --- 1. Priority Scoring & Goal Task Bug Fixes ---

    @Test
    fun deadlineUrgencyIsStrictlyMonotonicAndAlwaysBeatsNoDeadlineTasks() {
        val now = epochMillis(10, 0)
        val snap = middaySnapshot(now, usableEnergy = 78, phase = EnergyPhase.PEAK)

        val agedPostponedNoDeadline = SchedulableTask(
            id = "no-deadline-old",
            title = "Someday backlog task",
            category = TaskCategory.GENERAL,
            priority = 1,
            estimatedMinutes = 30,
            energyDemand = EnergyDemand.MODERATE,
            deadlineMillis = null,
            createdAtMillis = now - 90L * 86_400_000L,
            postponeCount = 10
        )
        val noDeadlineScore = scheduler.evaluateTaskScoreWithFatigue(
            task = agedPostponedNoDeadline,
            snapshot = snap,
            referenceNowMillis = now
        )

        val horizonsHours = listOf(0.0, 12.0, 24.0, 48.0, 72.0, 120.0, 168.0, 336.0, 720.0, 2160.0)
        val urgencies = horizonsHours.map { hrs ->
            val t = agedPostponedNoDeadline.copy(
                id = "dl-$hrs",
                deadlineMillis = now + (hrs * 3_600_000.0).toLong(),
                postponeCount = 0
            )
            hrs to scheduler.evaluateTaskScoreWithFatigue(t, snap, referenceNowMillis = now).urgencyScore
        }

        // Every real deadline (even 90 days away) must strictly exceed aged/postponed no-deadline urgency
        urgencies.forEach { (hrs, urgency) ->
            assertTrue(
                "Deadline at ${hrs}h ($urgency) must strictly exceed no-deadline urgency (${noDeadlineScore.urgencyScore})",
                urgency > noDeadlineScore.urgencyScore
            )
        }

        // Urgency must decrease monotonically as deadline moves further into the future
        for (i in 0 until urgencies.lastIndex) {
            val (h1, u1) = urgencies[i]
            val (h2, u2) = urgencies[i + 1]
            assertTrue(
                "Expected earlier deadline ${h1}h ($u1) >= later deadline ${h2}h ($u2)",
                u1 >= u2
            )
        }
    }

    @Test
    fun highPriorityNoDeadlineGoalDoesNotDoubleCountRiskAndNearTermGoalTargetDoes() {
        val now = epochMillis(9, 0)
        val noDeadlineHighGoal = GoalEntity(
            id = "g-high-nodl",
            title = "Long-term mastery",
            priority = Priority.HIGH,
            targetDate = null
        )
        val twoWeekGoal = GoalEntity(
            id = "g-12d",
            title = "Launch beta",
            priority = Priority.MEDIUM,
            targetDate = now + 12L * 86_400_000L
        )
        val urgentGoal = GoalEntity(
            id = "g-5d",
            title = "Ship release",
            priority = Priority.LOW,
            targetDate = now + 5L * 86_400_000L
        )
        val goalsById = mapOf(
            noDeadlineHighGoal.id to noDeadlineHighGoal,
            twoWeekGoal.id to twoWeekGoal,
            urgentGoal.id to urgentGoal
        )

        val mappedNoDl = SchedulableTaskMapper.toSchedulableTask(
            task = TaskEntity(id = "t1", title = "Step 1", goalId = noDeadlineHighGoal.id, priority = Priority.HIGH),
            dayStartMillis = now,
            goalsById = goalsById
        )
        val mappedTwoWeek = SchedulableTaskMapper.toSchedulableTask(
            task = TaskEntity(id = "t2", title = "Step 2", goalId = twoWeekGoal.id, priority = Priority.MEDIUM),
            dayStartMillis = now,
            goalsById = goalsById
        )
        val mappedUrgent = SchedulableTaskMapper.toSchedulableTask(
            task = TaskEntity(id = "t3", title = "Step 3", goalId = urgentGoal.id, priority = Priority.LOW),
            dayStartMillis = now,
            goalsById = goalsById
        )

        assertEquals(0, mappedNoDl.goalRiskLevel)
        assertEquals(1, mappedTwoWeek.goalRiskLevel)
        assertEquals(2, mappedUrgent.goalRiskLevel)
    }

    @Test
    fun goalParentContainerDoesNotInflateDependentCountWhileSplitPartPreservesChain() {
        val now = epochMillis(10, 0)
        val goalParent = TaskEntity(id = "goal-parent", title = "Build Portfolio", goalId = "g1", priority = Priority.MEDIUM)
        val sub1 = TaskEntity(id = "sub-1", title = "Draft bio", goalId = "g1", parentTaskId = "goal-parent")
        val sub2 = TaskEntity(id = "sub-2", title = "Select projects", goalId = "g1", parentTaskId = "goal-parent")
        val sub3 = TaskEntity(id = "sub-3", title = "Deploy site", goalId = "g1", parentTaskId = "goal-parent")

        val splitPart1 = TaskEntity(id = "report#part1", title = "Quarterly Report (Part 1/2)")
        val splitPart2 = TaskEntity(id = "report#part2", title = "Quarterly Report (Part 2/2)", parentTaskId = "report#part1")

        val allTasks = listOf(goalParent, sub1, sub2, sub3, splitPart1, splitPart2)
        val schedulables = allTasks.map {
            SchedulableTaskMapper.toSchedulableTask(task = it, allContextTasks = allTasks, dayStartMillis = now)
        }
        val dependentCounts = SchedulableTaskMapper.computeDependentCounts(schedulables)

        assertEquals(
            "Goal parent container must NOT gain dependentCount inflation from its own subtasks",
            0,
            dependentCounts["goal-parent"] ?: 0
        )
        assertTrue(
            "Split Part 1 must still have Part 2 depending on it",
            (dependentCounts["report#part1"] ?: 0) >= 1
        )
    }

    @Test
    fun nearTermUnscheduledDeadlineGetsSoftenedPenaltyComparedToNoDeadlineBacklog() {
        val now = epochMillis(10, 0)
        val snap = middaySnapshot(now, usableEnergy = 75, phase = EnergyPhase.PEAK)
        val deadline3Days = SchedulableTask(
            id = "dl-3d",
            title = "Submit proposal",
            category = TaskCategory.DEEP_WORK,
            priority = 1,
            estimatedMinutes = 45,
            energyDemand = EnergyDemand.HIGH,
            deadlineMillis = now + 72L * 3_600_000L,
            quadrant = Quadrant.SCHEDULE
        )
        val noDeadlineSame = deadline3Days.copy(id = "no-dl", deadlineMillis = null)

        val dlBreakdown = scheduler.evaluateTaskScoreWithFatigue(deadline3Days, snap, referenceNowMillis = now)
        val noDlBreakdown = scheduler.evaluateTaskScoreWithFatigue(noDeadlineSame, snap, referenceNowMillis = now)

        assertTrue(
            "3-day deadline unscheduled penalty (${dlBreakdown.scheduleCommitmentDelta}) should be gentler than no-deadline (${noDlBreakdown.scheduleCommitmentDelta})",
            dlBreakdown.scheduleCommitmentDelta > noDlBreakdown.scheduleCommitmentDelta
        )
        assertTrue(
            "3-day deadline total score (${dlBreakdown.totalScore}) should clearly exceed identical no-deadline task (${noDlBreakdown.totalScore})",
            dlBreakdown.totalScore > noDlBreakdown.totalScore
        )
    }

    // --- 2. Smart Energy Booster Intelligence & Bedtime Wrap-Around Fixes ---

    @Test
    fun lateNightPastBedtimeDoesNotWrapAroundAndBlocksEnergizingBoosters() {
        val prefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)
        listOf(epochMillis(23, 30), epochMillis(0, 30)).forEach { lateNow ->
            val snap = middaySnapshot(lateNow, usableEnergy = 34, phase = EnergyPhase.DIP)
            val recs = EnergyBoosterEngine.recommendBoosters(
                prefs = prefs,
                snapshot = snap,
                burnoutRiskState = BurnoutRiskState(),
                stimulants = emptyList(),
                naps = emptyList(),
                nowMillis = lateNow,
                zoneId = zoneId,
                maxResults = 6
            )
            assertEquals(
                "Sleep Wind-Down must be hero pick when past bedtime",
                EnergyBoosterType.SLEEP_WIND_DOWN,
                recs.first().type
            )
            assertTrue("Hero pick flag should be set on first item", recs.first().isHeroPick)
            assertTrue("Power Nap must be blocked past bedtime", recs.none { it.type == EnergyBoosterType.POWER_NAP })
            assertTrue("Short Workout must be blocked past bedtime", recs.none { it.type == EnergyBoosterType.SHORT_WORKOUT })
            assertTrue("Smart Caffeine must be blocked past bedtime", recs.none { it.type == EnergyBoosterType.SMART_CAFFEINE })
            assertTrue("Sunlight Walk must be blocked past bedtime", recs.none { it.type == EnergyBoosterType.SUNLIGHT_WALK })
        }
    }

    @Test
    fun scheduleGapBlocksLongNapWhenTaskStartsSoonAndPrimesUpcomingDeepWork() {
        val prefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)
        val now = epochMillis(14, 0)
        val dayStart = epochMillis(0, 0)
        val dayEnd = epochMillis(23, 59)
        val deepWorkIn12m = TaskEntity(
            id = "dw-1",
            title = "Architecture Spec",
            energyLevel = EnergyLevel.HIGH,
            isFrog = true,
            status = TaskStatus.ACTIVE,
            scheduledDate = dayStart,
            scheduledTime = (14 * 60 + 12) * 60_000L
        )
        val scheduleCtx = EnergyBoosterEngine.buildScheduleBoosterContext(
            activeTasks = listOf(deepWorkIn12m),
            nowMillis = now,
            dayStartMillis = dayStart,
            dayEndMillis = dayEnd
        )
        val recs = EnergyBoosterEngine.recommendBoosters(
            prefs = prefs,
            snapshot = middaySnapshot(now, usableEnergy = 46, phase = EnergyPhase.DIP),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId,
            maxResults = 5,
            context = scheduleCtx
        )

        assertTrue(
            "20m Power Nap must NOT be recommended when a scheduled task starts in 12m",
            recs.none { it.type == EnergyBoosterType.POWER_NAP }
        )
        assertTrue(
            "15m Workout must NOT be recommended when a scheduled task starts in 12m",
            recs.none { it.type == EnergyBoosterType.SHORT_WORKOUT }
        )
        assertTrue(
            "At least one quick priming booster should explain the upcoming task",
            recs.any { it.whyNowTag.contains("Architecture Spec") || it.whyNowTag.contains("12m") }
        )
    }

    @Test
    fun postWakeAdenosineWindowAndCaffeineCrashSuppressCaffeineAndBoostRestorativeOptions() {
        val prefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)

        // Case A: 35 minutes after waking up -> adenosine clearance window blocks caffeine
        val wakeAt = epochMillis(7, 0)
        val morningNow = epochMillis(7, 35)
        val morningRecs = EnergyBoosterEngine.recommendBoosters(
            prefs = prefs,
            snapshot = middaySnapshot(morningNow, usableEnergy = 55, phase = EnergyPhase.INERTIA),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = morningNow,
            zoneId = zoneId,
            maxResults = 6,
            context = BoosterContext(wakeTimeMillis = wakeAt)
        )
        assertTrue(
            "Caffeine must be delayed during first 75m after waking",
            morningRecs.none { it.type == EnergyBoosterType.SMART_CAFFEINE }
        )
        assertTrue(
            "Sunlight Walk or Hydration should appear for morning wake window",
            morningRecs.any { it.type == EnergyBoosterType.SUNLIGHT_WALK || it.type == EnergyBoosterType.HYDRATION }
        )

        // Case B: Active caffeine crash window -> suppresses caffeine, boosts hydration/rest
        val afternoonNow = epochMillis(13, 30)
        val crashRecs = EnergyBoosterEngine.recommendBoosters(
            prefs = prefs,
            snapshot = middaySnapshot(afternoonNow, usableEnergy = 45, phase = EnergyPhase.DIP),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = afternoonNow,
            zoneId = zoneId,
            maxResults = 6,
            context = BoosterContext(isCaffeineCrashWindow = true, activePlasmaCaffeineMg = 140.0)
        )
        assertTrue(
            "Caffeine must be suppressed during an active crash window / high plasma load",
            crashRecs.none { it.type == EnergyBoosterType.SMART_CAFFEINE }
        )
    }

    @Test
    fun realSimulatedCurveLiftUpdatesBadgeAndRanking() {
        val prefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)
        val now = epochMillis(13, 30)
        val recs = EnergyBoosterEngine.recommendBoosters(
            prefs = prefs,
            snapshot = middaySnapshot(now, usableEnergy = 52, phase = EnergyPhase.DIP),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId,
            maxResults = 4,
            context = BoosterContext(
                curveLiftEvaluator = { candidate ->
                    if (candidate.type == EnergyBoosterType.SUNLIGHT_WALK) 15 else 3
                }
            )
        )
        val walk = recs.first { it.type == EnergyBoosterType.SUNLIGHT_WALK }
        assertEquals(15, walk.simulatedBoostPoints)
        assertEquals(15, walk.predictedBoostPoints)
        assertEquals("+15% curve lift", walk.boostBadgeLabel)
    }

    @Test
    fun skippingBoosterSuppressesItForFourHoursAndAffinityUpdatesOnUseAndSkip() {
        val now = epochMillis(14, 0)
        val basePrefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)
        val snap = middaySnapshot(now, usableEnergy = 48, phase = EnergyPhase.DIP)

        val initialRecs = EnergyBoosterEngine.recommendBoosters(
            prefs = basePrefs,
            snapshot = snap,
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId,
            maxResults = 4
        )
        val heroType = initialRecs.first().type

        // Skip the hero booster -> must be hidden immediately and within 4h, promoting next alternative
        val skippedJson = EnergyBoosterEngine.recordAffinityEvent(
            json = basePrefs.boosterAffinityJson,
            type = heroType,
            completed = false,
            nowMillis = now
        )
        val afterSkipRecs = EnergyBoosterEngine.recommendBoosters(
            prefs = basePrefs.copy(boosterAffinityJson = skippedJson),
            snapshot = snap,
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now + 30 * 60_000L,
            zoneId = zoneId,
            maxResults = 4
        )
        assertFalse(
            "Skipped booster $heroType must be suppressed for 4 hours",
            afterSkipRecs.any { it.type == heroType }
        )

        val parsedAfterSkip = EnergyBoosterEngine.parseBoosterAffinity(skippedJson)
        assertTrue(EnergyBoosterEngine.affinityRankingDelta(parsedAfterSkip[heroType]) < 0.0)

        // Completing a booster reinforces positive affinity
        val completedJson = EnergyBoosterEngine.recordAffinityEvent(
            json = basePrefs.boosterAffinityJson,
            type = EnergyBoosterType.HYDRATION,
            completed = true,
            nowMillis = now
        )
        val parsedAfterComplete = EnergyBoosterEngine.parseBoosterAffinity(completedJson)
        assertTrue(EnergyBoosterEngine.affinityRankingDelta(parsedAfterComplete[EnergyBoosterType.HYDRATION]) > 0.0)
    }
}
