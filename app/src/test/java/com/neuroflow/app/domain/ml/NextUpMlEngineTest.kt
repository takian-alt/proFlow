package com.neuroflow.app.domain.ml

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class NextUpMlEngineTest {

    private val zone = ZoneId.of("UTC")

    private fun epochAt(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `adagrad bandit learns to demote draining tasks during low willpower and boost lighter micro-stepped tasks`() {
        val now = epochAt(2026, 4, 15, 14, 0)
        val heavyTask = TaskEntity(
            id = "heavy-1",
            title = "Refactor distributed cache engine",
            energyLevel = EnergyLevel.HIGH,
            plannedBlockMinutes = 90,
            priority = Priority.MEDIUM,
            impactScore = 70,
            enjoymentScore = 25,
            contextTag = "architecture"
        )
        val lightMicroTask = TaskEntity(
            id = "light-1",
            title = "Draft 3 bullet notes for design doc",
            energyLevel = EnergyLevel.LOW,
            plannedBlockMinutes = 15,
            ifThenPlan = "[x] Open doc\n[ ] Add bullets",
            priority = Priority.MEDIUM,
            impactScore = 65,
            enjoymentScore = 70,
            contextTag = "writing"
        )

        var state = NextUpMlEngine.emptyState()
        val lowWillMoodJson = NextUpMlEngine.serializeMoodState(WillpowerMood.LOW_WILL, now, zone)

        repeat(6) { idx ->
            val ts = now - (6 - idx) * 3_600_000L
            state = NextUpMlEngine.recordSkip(
                mlState = state,
                task = heavyTask,
                reason = SkipReason.FEELING_LAZY,
                availableEnergy = 32,
                phase = EnergyPhase.TROUGH,
                fatigueScore = 65.0,
                dayProgressRatio = 0.4,
                moodJson = lowWillMoodJson,
                nowMillis = ts,
                zoneId = zone
            )
            state = NextUpMlEngine.recordPositive(
                mlState = state,
                task = lightMicroTask,
                signal = PositiveFeedbackSignal.TASK_COMPLETED,
                availableEnergy = 32,
                phase = EnergyPhase.TROUGH,
                fatigueScore = 40.0,
                dayProgressRatio = 0.5,
                moodJson = lowWillMoodJson,
                nowMillis = ts + 10_000L,
                zoneId = zone
            )
        }

        // Evaluate after cooldown clears with a fresh identical heavy task under low energy + low willpower
        val evalTime = now + 2 * 3_600_000L
        val psych = NextUpMlEngine.computePsychologicalState(state, lowWillMoodJson, evalTime, zone)
        val evalHeavy = NextUpMlEngine.evaluateTask(
            task = heavyTask.copy(id = "heavy-fresh"),
            mlState = state,
            psychState = psych,
            availableEnergy = 32,
            phase = EnergyPhase.TROUGH,
            fatigueScore = 65.0,
            dayProgressRatio = 0.4,
            nowMillis = evalTime,
            zoneId = zone
        )
        val evalLight = NextUpMlEngine.evaluateTask(
            task = lightMicroTask.copy(id = "light-fresh"),
            mlState = state,
            psychState = psych,
            availableEnergy = 32,
            phase = EnergyPhase.TROUGH,
            fatigueScore = 40.0,
            dayProgressRatio = 0.5,
            nowMillis = evalTime,
            zoneId = zone
        )

        assertTrue("Expected low-willpower + light micro-step task delta > heavy task delta", evalLight.mlDeltaPoints > evalHeavy.mlDeltaPoints)
        assertTrue("Expected positive predicted probability for light task > heavy task", evalLight.predictedProbability > evalHeavy.predictedProbability)
    }

    @Test
    fun `psychological detector flags low motivation from skip streak or mood and recommends 2m starters on important tasks`() {
        val now = epochAt(2026, 4, 15, 11, 0)
        val frogTask = TaskEntity(
            id = "frog-1",
            title = "Prepare quarterly tax audit",
            isFrog = true,
            priority = Priority.HIGH,
            quadrant = Quadrant.DO_FIRST,
            plannedBlockMinutes = 60
        )

        var state = NextUpMlEngine.emptyState()
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = frogTask,
            reason = SkipReason.FEELING_LAZY,
            availableEnergy = 55,
            phase = EnergyPhase.MORNING_RAMP,
            nowMillis = now - 600_000L,
            zoneId = zone
        )

        val autoPsych = NextUpMlEngine.computePsychologicalState(state, moodJson = "", nowMillis = now, zoneId = zone)
        assertTrue(autoPsych.isLowMotivationMode)
        assertEquals(WillpowerMood.LOW_WILL, autoPsych.effectiveMood)

        val evalFrog = NextUpMlEngine.evaluateTask(
            task = frogTask.copy(id = "frog-other"),
            mlState = state,
            psychState = autoPsych,
            availableEnergy = 55,
            phase = EnergyPhase.MORNING_RAMP,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue("Important tasks should get 2m micro-start guidance in low-willpower mode", evalFrog.recommend2mStarter)

        // Daily mood auto-resets on the next calendar day
        val lowMoodToday = NextUpMlEngine.serializeMoodState(WillpowerMood.LOW_WILL, now, zone)
        assertEquals(WillpowerMood.LOW_WILL, NextUpMlEngine.parseMoodState(lowMoodToday, now, zone).mood)
        val tomorrow = epochAt(2026, 4, 16, 8, 0)
        assertNull(NextUpMlEngine.parseMoodState(lowMoodToday, tomorrow, zone).mood)
    }

    @Test
    fun `real-world time window hides evening-incompatible outdoor task and resurfaces tomorrow morning`() {
        val outdoorTask = TaskEntity(
            id = "bank-errand",
            title = "Go to bank outside before evening",
            timeWindow = TaskTimeWindow.ANYTIME
        )

        // At 16:30 UTC it is in window AND closing soon (within 2h of 18:00)
        val at1630 = epochAt(2026, 4, 15, 16, 30)
        val dayRes = TaskTimeWindowResolver.resolveForTask(outdoorTask, at1630, wakeHour = 7, zoneId = zone)
        assertEquals(TaskTimeWindow.DAYTIME_BEFORE_EVENING, dayRes.window)
        assertTrue(dayRes.isInWindow)
        assertTrue(dayRes.isClosingSoon)

        // At 19:00 UTC it is out of window and must resurface tomorrow at wakeHour (07:00)
        val at1900 = epochAt(2026, 4, 15, 19, 0)
        val eveRes = TaskTimeWindowResolver.resolveForTask(outdoorTask, at1900, wakeHour = 7, zoneId = zone)
        assertFalse(eveRes.isInWindow)
        assertEquals(epochAt(2026, 4, 16, 7, 0), eveRes.nextWindowStartMillis)

        val evalEvening = NextUpMlEngine.evaluateTask(
            task = outdoorTask,
            mlState = NextUpMlEngine.emptyState(),
            psychState = NextUpMlEngine.computePsychologicalState(NextUpMlEngine.emptyState(), "", at1900, zone),
            availableEnergy = 65,
            phase = EnergyPhase.REBOUND,
            nowMillis = at1900,
            wakeHour = 7,
            zoneId = zone
        )
        assertTrue(evalEvening.isHiddenByWindowOrCooldown)
        assertEquals(epochAt(2026, 4, 16, 7, 0), evalEvening.resurfaceAtMillis)

        // Evening-only task at 10:00 AM hides and resurfaces today at 17:00
        val at1000 = epochAt(2026, 4, 15, 10, 0)
        val eveningTask = TaskEntity(id = "eve-1", title = "Evening stretch routine", timeWindow = TaskTimeWindow.EVENING_ONLY)
        val morningEval = NextUpMlEngine.evaluateTask(
            task = eveningTask,
            mlState = NextUpMlEngine.emptyState(),
            psychState = NextUpMlEngine.computePsychologicalState(NextUpMlEngine.emptyState(), "", at1000, zone),
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = at1000,
            wakeHour = 7,
            zoneId = zone
        )
        assertTrue(morningEval.isHiddenByWindowOrCooldown)
        assertEquals(epochAt(2026, 4, 15, 17, 0), morningEval.resurfaceAtMillis)
    }

    @Test
    fun `state serialization round-trips weights bayesian buckets cooldowns and skip events`() {
        val now = epochAt(2026, 4, 15, 12, 0)
        val task = TaskEntity(
            id = "ser-1",
            title = "Pay electric bill",
            contextTag = "finance",
            priority = Priority.MEDIUM
        )
        var state = NextUpMlEngine.emptyState()
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = task,
            reason = SkipReason.LOWER_PRIORITY,
            availableEnergy = 60,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone
        )
        state = NextUpMlEngine.recordPositive(
            mlState = state,
            task = task.copy(id = "ser-2", title = "Call accountant"),
            signal = PositiveFeedbackSignal.FOCUS_DWELL_DEEP,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 60_000L,
            zoneId = zone
        )

        val json = NextUpMlEngine.serializeState(state)
        val parsed = NextUpMlEngine.parseState(json, now + 120_000L)

        assertEquals(state.totalSignals, parsed.totalSignals)
        assertEquals(state.positiveSignals, parsed.positiveSignals)
        assertEquals(state.skipSignals, parsed.skipSignals)
        assertEquals(state.skipEvents.size, parsed.skipEvents.size)
        assertNotNull(parsed.taskCooldowns["ser-1"])
        assertEquals(SkipReason.LOWER_PRIORITY, parsed.taskCooldowns["ser-1"]?.reason)
        assertTrue(parsed.bayesianBuckets.isNotEmpty())
        for (i in 0 until NextUpMlEngine.FEATURE_COUNT) {
            assertEquals(state.weights[i], parsed.weights[i], 0.001)
            assertEquals(state.diagGradSq[i], parsed.diagGradSq[i], 0.001)
        }
    }

    @Test
    fun `bayesian bucket half-life decays stale history over 14 days`() {
        val t0 = epochAt(2026, 4, 1, 9, 0)
        val task = TaskEntity(id = "decay-1", title = "Write report", contextTag = "writing")
        var state = NextUpMlEngine.emptyState()
        repeat(5) {
            state = NextUpMlEngine.recordPositive(
                mlState = state,
                task = task,
                signal = PositiveFeedbackSignal.TASK_COMPLETED,
                availableEnergy = 80,
                phase = EnergyPhase.PEAK,
                nowMillis = t0,
                zoneId = zone
            )
        }
        val psychT0 = NextUpMlEngine.computePsychologicalState(state, "", t0, zone)
        val evalImmediate = NextUpMlEngine.evaluateTask(
            task = task.copy(id = "decay-probe"),
            mlState = state,
            psychState = psychT0,
            availableEnergy = 80,
            phase = EnergyPhase.PEAK,
            nowMillis = t0 + 1_000L,
            zoneId = zone
        )

        val t28Days = t0 + 28L * 86_400_000L
        val psychT28 = NextUpMlEngine.computePsychologicalState(state, "", t28Days, zone)
        val evalAfter28Days = NextUpMlEngine.evaluateTask(
            task = task.copy(id = "decay-probe"),
            mlState = state,
            psychState = psychT28,
            availableEnergy = 80,
            phase = EnergyPhase.PEAK,
            nowMillis = t28Days,
            zoneId = zone
        )

        assertTrue(
            "28-day stale Bayesian bonus (${evalAfter28Days.bayesianDeltaPoints}) should shrink below immediate bonus (${evalImmediate.bayesianDeltaPoints})",
            evalAfter28Days.bayesianDeltaPoints < evalImmediate.bayesianDeltaPoints
        )
    }
}
