package com.neuroflow.app.domain.ml

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.model.TaskWorkContext
import com.neuroflow.app.domain.service.CircadianSnapshot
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

    @Test
    fun `pairwise picked instead shifts ranking immediately and confirms on dwell or discards on early abandon`() {
        val now = epochAt(2026, 4, 15, 10, 0)
        val bypassedTask = TaskEntity(
            id = "pair-bypassed",
            title = "Write quarterly tax compliance brief",
            energyLevel = EnergyLevel.HIGH,
            plannedBlockMinutes = 90,
            priority = Priority.HIGH,
            contextTag = "finance"
        )
        val chosenTask = TaskEntity(
            id = "pair-chosen",
            title = "Ship bugfix PR",
            energyLevel = EnergyLevel.LOW,
            plannedBlockMinutes = 20,
            ifThenPlan = "[ ] Reproduce\n[ ] Patch",
            priority = Priority.MEDIUM,
            contextTag = "coding"
        )

        var state = NextUpMlEngine.emptyState()
        val psych = NextUpMlEngine.computePsychologicalState(state, "", now, zone)

        // Pick chosenTask over bypassedTask 3 times across short intervals and confirm each with >=5m dwell
        repeat(3) { idx ->
            val ts = now + idx * 900_000L
            state = NextUpMlEngine.recordPickedInstead(
                mlState = state,
                chosenTask = chosenTask,
                bypassedTask = bypassedTask,
                availableEnergy = 65,
                phase = EnergyPhase.PEAK,
                nowMillis = ts,
                zoneId = zone
            )
            assertNotNull(state.pendingPairwiseChoice)
            state = NextUpMlEngine.recordPositive(
                mlState = state,
                task = chosenTask,
                signal = PositiveFeedbackSignal.FOCUS_DWELL_DEEP,
                availableEnergy = 65,
                phase = EnergyPhase.PEAK,
                nowMillis = ts + 400_000L,
                zoneId = zone
            )
            assertNull("Confirmed dwell must consume pending pairwise choice", state.pendingPairwiseChoice)
        }

        assertEquals(6, state.pairwiseUpdatesCount)

        val evalChosen = NextUpMlEngine.evaluateTask(
            task = chosenTask.copy(id = "pair-chosen-probe"),
            mlState = state,
            psychState = psych,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 3_600_000L,
            zoneId = zone
        )
        val evalBypassed = NextUpMlEngine.evaluateTask(
            task = bypassedTask.copy(id = "pair-bypassed-probe"),
            mlState = state,
            psychState = psych,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 3_600_000L,
            zoneId = zone
        )
        assertTrue(
            "Pairwise preference should rank chosen (${evalChosen.mlDeltaPoints}) above bypassed (${evalBypassed.mlDeltaPoints})",
            evalChosen.mlDeltaPoints > evalBypassed.mlDeltaPoints
        )

        // Pending pairwise choice must be discarded if user abandons <2m
        val pendingState = NextUpMlEngine.recordPickedInstead(
            mlState = state,
            chosenTask = chosenTask,
            bypassedTask = bypassedTask,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 4_000_000L,
            zoneId = zone
        )
        assertNotNull(pendingState.pendingPairwiseChoice)
        val abandonedState = NextUpMlEngine.recordEarlyAbandon(
            mlState = pendingState,
            task = chosenTask,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 4_060_000L,
            zoneId = zone
        )
        assertNull("Early abandon <2m must discard pending pairwise confirmation", abandonedState.pendingPairwiseChoice)
    }

    @Test
    fun `too draining skip uses circadian rebound window and wakes early after booster`() {
        val now = epochAt(2026, 4, 15, 13, 30)
        val reboundTime = now + 2L * 3_600_000L
        val timeline = listOf(
            CircadianSnapshot(
                timestampMillis = now,
                usableEnergy = 42,
                homeostaticPressureS = 0.55,
                circadianAlertnessC = 0.45,
                focusDepletionPenalty = 0.05,
                phase = EnergyPhase.TROUGH
            ),
            CircadianSnapshot(
                timestampMillis = reboundTime,
                usableEnergy = 68,
                homeostaticPressureS = 0.50,
                circadianAlertnessC = 0.78,
                focusDepletionPenalty = 0.02,
                phase = EnergyPhase.REBOUND
            )
        )
        val drainingTask = TaskEntity(
            id = "drain-1",
            title = "Deep kernel debugging",
            energyLevel = EnergyLevel.HIGH,
            plannedBlockMinutes = 60
        )

        val skippedState = NextUpMlEngine.recordSkip(
            mlState = NextUpMlEngine.emptyState(),
            task = drainingTask,
            reason = SkipReason.TOO_DRAINING,
            availableEnergy = 42,
            phase = EnergyPhase.TROUGH,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = MlContextSnapshot(projectedTimeline = timeline)
        )

        val cooldown = skippedState.taskCooldowns["drain-1"]
        assertNotNull(cooldown)
        assertEquals(reboundTime, cooldown!!.resurfaceAtMillis)
        assertNotNull(cooldown.resurfaceLabel)
        assertTrue(cooldown.resurfaceLabel!!.contains("rebound", ignoreCase = true))
        assertNotNull(cooldown.recoveryEnergyThreshold)

        // Insufficient energy does not wake yet
        val (_, notWoken) = NextUpMlEngine.refreshCooldownsAfterBooster(
            mlState = skippedState,
            newUsableEnergy = 48,
            nowMillis = now + 15 * 60_000L
        )
        assertTrue(notWoken.isEmpty())

        // Sufficient booster energy wakes task early
        val (wokenState, wokenIds) = NextUpMlEngine.refreshCooldownsAfterBooster(
            mlState = skippedState,
            newUsableEnergy = 72,
            nowMillis = now + 15 * 60_000L
        )
        assertEquals(listOf("drain-1"), wokenIds)
        assertNull(wokenState.taskCooldowns["drain-1"])
    }

    @Test
    fun `nonlinear feature crosses learn dur_sleep and cat_time patterns and round-trip in json`() {
        val morning = epochAt(2026, 4, 15, 9, 30)
        val shortAdmin = TaskEntity(
            id = "cross-short",
            title = "Quick inbox triage",
            plannedBlockMinutes = 10,
            energyLevel = EnergyLevel.LOW,
            contextTag = "admin"
        )
        val longDeep = TaskEntity(
            id = "cross-long",
            title = "Write 10-page specification",
            plannedBlockMinutes = 90,
            energyLevel = EnergyLevel.HIGH,
            contextTag = "deepwork"
        )
        val sleepDebtCtx = MlContextSnapshot(sleepDebtHours = 2.0)

        var state = NextUpMlEngine.emptyState()
        repeat(6) { idx ->
            val ts = morning + idx * 60_000L
            state = NextUpMlEngine.recordPositive(
                mlState = state,
                task = shortAdmin,
                signal = PositiveFeedbackSignal.TASK_COMPLETED,
                availableEnergy = 65,
                phase = EnergyPhase.PEAK,
                nowMillis = ts,
                zoneId = zone,
                contextSnapshot = sleepDebtCtx
            )
            state = NextUpMlEngine.recordSkip(
                mlState = state,
                task = longDeep,
                reason = SkipReason.TOO_DRAINING,
                availableEnergy = 65,
                phase = EnergyPhase.PEAK,
                nowMillis = ts + 10_000L,
                zoneId = zone,
                contextSnapshot = sleepDebtCtx
            )
        }

        assertTrue("Sparse cross weights should be populated", state.crossWeights.isNotEmpty())
        val psych = NextUpMlEngine.computePsychologicalState(state, "", morning + 3_600_000L, zone)
        val evalShort = NextUpMlEngine.evaluateTask(
            task = shortAdmin.copy(id = "cross-short-probe"),
            mlState = state,
            psychState = psych,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = morning + 3_600_000L,
            zoneId = zone,
            contextSnapshot = sleepDebtCtx
        )
        val evalLong = NextUpMlEngine.evaluateTask(
            task = longDeep.copy(id = "cross-long-probe"),
            mlState = state,
            psychState = psych,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = morning + 3_600_000L,
            zoneId = zone,
            contextSnapshot = sleepDebtCtx
        )
        assertTrue(
            "Cross delta should favor short task (${evalShort.crossDeltaPoints}) over long task (${evalLong.crossDeltaPoints}) under sleep debt",
            evalShort.crossDeltaPoints > evalLong.crossDeltaPoints
        )

        val reparsed = NextUpMlEngine.parseState(NextUpMlEngine.serializeState(state), morning + 3_600_000L)
        assertEquals(state.crossWeights.size, reparsed.crossWeights.size)
        state.crossWeights.forEach { (key, entry) ->
            assertEquals(entry.weight, reparsed.crossWeights[key]?.weight ?: Double.NaN, 0.001)
        }
    }

    @Test
    fun `work context presets filter mismatched tasks and learn wrong context skips`() {
        val now = epochAt(2026, 4, 15, 11, 0)
        val errandTask = TaskEntity(
            id = "ctx-errand",
            title = "Pick up groceries and pharmacy prescription"
        )
        val deskTask = TaskEntity(
            id = "ctx-desk",
            title = "Code Kotlin refactoring PR in IDE",
            contextTag = "coding"
        )
        val quietTask = TaskEntity(
            id = "ctx-quiet",
            title = "Read research paper quietly"
        )

        val emptyState = NextUpMlEngine.emptyState()
        val psych = NextUpMlEngine.computePsychologicalState(emptyState, "", now, zone)
        val atDeskCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.AT_DESK)

        val evalErrandAtDesk = NextUpMlEngine.evaluateTask(
            task = errandTask,
            mlState = emptyState,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = atDeskCtx
        )
        val evalDeskAtDesk = NextUpMlEngine.evaluateTask(
            task = deskTask,
            mlState = emptyState,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = atDeskCtx
        )
        val evalQuietAtDesk = NextUpMlEngine.evaluateTask(
            task = quietTask,
            mlState = emptyState,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = atDeskCtx
        )

        assertTrue("Errand should be hidden when At Desk", evalErrandAtDesk.isHiddenByContextPreset)
        assertFalse("Desk task should be visible when At Desk", evalDeskAtDesk.isHiddenByContextPreset)
        assertFalse("Low-noise task should be compatible when At Desk", evalQuietAtDesk.isHiddenByContextPreset)

        // Train WRONG_CONTEXT skips under AT_DESK for a custom tagged task without explicit keywords
        val taggedTask = TaskEntity(
            id = "ctx-custom",
            title = "Lab sample prep",
            contextTag = "wetlab"
        )
        var trained = emptyState
        repeat(3) { idx ->
            trained = NextUpMlEngine.recordSkip(
                mlState = trained,
                task = taggedTask,
                reason = SkipReason.WRONG_CONTEXT,
                availableEnergy = 75,
                phase = EnergyPhase.PEAK,
                nowMillis = now + idx * 60_000L,
                zoneId = zone,
                contextSnapshot = atDeskCtx
            )
        }
        val evalCustomAtDesk = NextUpMlEngine.evaluateTask(
            task = taggedTask.copy(id = "ctx-custom-2"),
            mlState = trained,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 4L * 3_600_000L,
            zoneId = zone,
            contextSnapshot = atDeskCtx
        )
        assertTrue("Repeated WRONG_CONTEXT skips under AT_DESK should learn incompatibility", evalCustomAtDesk.isHiddenByContextPreset)
    }

    @Test
    fun `weighted context resolver disambiguates technical store-market-call phrases and enforces strict Out and About filtering`() {
        val now = epochAt(2026, 4, 15, 11, 0)
        val emptyState = NextUpMlEngine.emptyState()
        val psych = NextUpMlEngine.computePsychologicalState(emptyState, "", now, zone)
        val outCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.OUT_AND_ABOUT)
        val deskCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.AT_DESK)

        val dataStoreBug = TaskEntity(
            id = "disambig-datastore",
            title = "Fix data store bug",
            tags = "coding"
        )
        val stockMarketReport = TaskEntity(
            id = "disambig-market",
            title = "Stock market analysis",
            taskType = TaskType.ANALYTICAL
        )
        val apiCallDebug = TaskEntity(
            id = "disambig-apicall",
            title = "Debug API call timeout",
            tags = "coding"
        )
        val groceriesTask = TaskEntity(
            id = "out-groceries",
            title = "Buy milk at grocery store",
            tags = "errands"
        )
        val walkingTask = TaskEntity(
            id = "out-walk",
            title = "Morning walk",
            tags = "walking"
        )
        val phoneCallTask = TaskEntity(
            id = "out-call",
            title = "Call dentist about appointment",
            tags = "calls"
        )
        val mobileTask = TaskEntity(
            id = "out-mobile",
            title = "Send voice memo update",
            tags = "mobile"
        )
        val zoomCallTask = TaskEntity(
            id = "desk-zoom",
            title = "Zoom call for architecture review",
            tags = "meetings"
        )
        val homeChoreTask = TaskEntity(
            id = "home-laundry",
            title = "Do laundry and fold clothes",
            tags = "chores"
        )
        val neutralBrainstormTask = TaskEntity(
            id = "neutral-q4",
            title = "Think about Q4 roadmap",
            taskType = TaskType.GENERAL
        )

        fun eval(task: TaskEntity, ctx: MlContextSnapshot) = NextUpMlEngine.evaluateTask(
            task = task,
            mlState = emptyState,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = ctx
        )

        // Technical compound disambiguators resolve to At Desk, NOT Out & About
        assertEquals(WorkContextPreset.AT_DESK, TaskContextResolver.inferKeywordContext(dataStoreBug))
        assertEquals(WorkContextPreset.AT_DESK, TaskContextResolver.inferKeywordContext(stockMarketReport))
        assertEquals(WorkContextPreset.AT_DESK, TaskContextResolver.inferKeywordContext(apiCallDebug))
        assertTrue("data store bug must be hidden in Out & About", eval(dataStoreBug, outCtx).isHiddenByContextPreset)
        assertFalse("data store bug must stay visible At Desk", eval(dataStoreBug, deskCtx).isHiddenByContextPreset)
        assertTrue("stock market analysis must be hidden in Out & About", eval(stockMarketReport, outCtx).isHiddenByContextPreset)
        assertTrue("API call bug must be hidden in Out & About", eval(apiCallDebug, outCtx).isHiddenByContextPreset)

        // Out & About keeps errands, outdoor/walking, calls, and mobile tasks
        assertFalse("Grocery errand must stay visible Out & About", eval(groceriesTask, outCtx).isHiddenByContextPreset)
        assertFalse("Morning walk must stay visible Out & About", eval(walkingTask, outCtx).isHiddenByContextPreset)
        assertFalse("Phone call must stay visible Out & About", eval(phoneCallTask, outCtx).isHiddenByContextPreset)
        assertFalse("Mobile task must stay visible Out & About", eval(mobileTask, outCtx).isHiddenByContextPreset)
        // Phone calls also stay compatible At Desk
        assertFalse("Phone call should stay compatible At Desk too", eval(phoneCallTask, deskCtx).isHiddenByContextPreset)

        // Strict Out & About hides video meetings, home chores, and unclassified neutral tasks
        assertTrue("Zoom architecture call must be hidden in Out & About", eval(zoomCallTask, outCtx).isHiddenByContextPreset)
        assertTrue("Home laundry chore must be hidden in Out & About", eval(homeChoreTask, outCtx).isHiddenByContextPreset)
        assertTrue("Neutral untagged task must be hidden in Out & About", eval(neutralBrainstormTask, outCtx).isHiddenByContextPreset)
    }

    @Test
    fun `explicit TaskWorkContext override stays pinned across presets and resists learned mismatches`() {
        val now = epochAt(2026, 4, 15, 11, 0)
        val deskTaskPinnedAnywhere = TaskEntity(
            id = "pin-anywhere",
            title = "Review SQL schema notes",
            tags = "coding",
            workContext = TaskWorkContext.ANYWHERE
        )
        val technicalTaskPinnedOut = TaskEntity(
            id = "pin-out",
            title = "Check server status on phone",
            tags = "coding",
            workContext = TaskWorkContext.OUT_AND_ABOUT
        )

        var trained = NextUpMlEngine.emptyState()
        val outCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.OUT_AND_ABOUT)
        val deskCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.AT_DESK)
        val quietCtx = MlContextSnapshot(activeWorkContext = WorkContextPreset.LOW_NOISE)

        // Even after repeated WRONG_CONTEXT skips, explicit Anywhere remains visible
        repeat(3) { idx ->
            trained = NextUpMlEngine.recordSkip(
                mlState = trained,
                task = deskTaskPinnedAnywhere,
                reason = SkipReason.WRONG_CONTEXT,
                availableEnergy = 75,
                phase = EnergyPhase.PEAK,
                nowMillis = now + idx * 60_000L,
                zoneId = zone,
                contextSnapshot = outCtx
            )
        }
        val psych = NextUpMlEngine.computePsychologicalState(trained, "", now, zone)

        val evalPinnedAnywhereOut = NextUpMlEngine.evaluateTask(
            task = deskTaskPinnedAnywhere,
            mlState = trained,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 3_600_000L,
            zoneId = zone,
            contextSnapshot = outCtx
        )
        val evalPinnedAnywhereQuiet = NextUpMlEngine.evaluateTask(
            task = deskTaskPinnedAnywhere,
            mlState = trained,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 3_600_000L,
            zoneId = zone,
            contextSnapshot = quietCtx
        )
        assertFalse("Pinned Anywhere task must stay visible in Out & About", evalPinnedAnywhereOut.isHiddenByContextPreset)
        assertEquals("Pinned: Anywhere", evalPinnedAnywhereOut.contextResolution.badgeLabel)
        assertFalse("Pinned Anywhere task must stay visible in Low Noise", evalPinnedAnywhereQuiet.isHiddenByContextPreset)

        val evalPinnedOutInOut = NextUpMlEngine.evaluateTask(
            task = technicalTaskPinnedOut,
            mlState = trained,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = outCtx
        )
        val evalPinnedOutInDesk = NextUpMlEngine.evaluateTask(
            task = technicalTaskPinnedOut,
            mlState = trained,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone,
            contextSnapshot = deskCtx
        )
        assertFalse("Pinned Out & About task must stay visible in Out & About", evalPinnedOutInOut.isHiddenByContextPreset)
        assertTrue("Pinned Out & About task must be hidden At Desk", evalPinnedOutInDesk.isHiddenByContextPreset)
    }

    @Test
    fun `recordSchedulingFeedbackSignal transfers Plan thumbs up and down into Next Up without adding cooldowns`() {
        val now = epochAt(2026, 4, 15, 10, 0)
        val eveningEpoch = epochAt(2026, 4, 15, 20, 0)
        val morningEpoch = epochAt(2026, 4, 15, 9, 0)

        val deepTask = TaskEntity(
            id = "sched-bridge-deep",
            title = "Write compiler architecture memo",
            energyLevel = EnergyLevel.HIGH,
            plannedBlockMinutes = 45,
            contextTag = "deepwork"
        )

        var state = NextUpMlEngine.emptyState()
        // Reject evening slots (20:00) on Plan as TOO_LATE / TOO_LOW_ENERGY
        repeat(4) { idx ->
            state = NextUpMlEngine.recordSchedulingFeedbackSignal(
                mlState = state,
                task = deepTask,
                slotHour = 20,
                slotDayEpochMillis = now,
                isNegative = true,
                reasonTag = if (idx % 2 == 0) "TOO_LATE" else "TOO_LOW_ENERGY",
                nowMillis = now + idx * 60_000L,
                wakeHour = 7,
                zoneId = zone
            )
        }
        // Approve morning slots (9:00) on Plan
        repeat(4) { idx ->
            state = NextUpMlEngine.recordSchedulingFeedbackSignal(
                mlState = state,
                task = deepTask,
                slotHour = 9,
                slotDayEpochMillis = now,
                isNegative = false,
                reasonTag = null,
                nowMillis = now + (idx + 10) * 60_000L,
                wakeHour = 7,
                zoneId = zone
            )
        }

        // Plan feedback must never put a Flow cooldown on the task or inflate skipEvents
        assertTrue("Plan feedback should not create Flow task cooldowns", state.taskCooldowns.isEmpty())
        assertTrue("Plan feedback should not pollute Flow skipEvents", state.skipEvents.isEmpty())
        assertEquals(8, state.totalSignals)

        // Non-overlapping NEEDS_LONGER_BLOCK must be ignored cleanly
        val afterLongerBlock = NextUpMlEngine.recordSchedulingFeedbackSignal(
            mlState = state,
            task = deepTask,
            slotHour = 9,
            slotDayEpochMillis = now,
            isNegative = true,
            reasonTag = "NEEDS_LONGER_BLOCK",
            nowMillis = now + 20 * 60_000L,
            wakeHour = 7,
            zoneId = zone
        )
        assertEquals(state, afterLongerBlock)

        val psych = NextUpMlEngine.computePsychologicalState(state, "", morningEpoch, zone)
        val evalMorning = NextUpMlEngine.evaluateTask(
            task = deepTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 75,
            phase = EnergyPhase.PEAK,
            nowMillis = morningEpoch,
            zoneId = zone
        )
        val evalEvening = NextUpMlEngine.evaluateTask(
            task = deepTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 35,
            phase = EnergyPhase.WIND_DOWN,
            nowMillis = eveningEpoch,
            zoneId = zone
        )
        assertTrue(
            "Next Up should prefer morning (${evalMorning.mlDeltaPoints}) over evening (${evalEvening.mlDeltaPoints}) after Plan feedback",
            evalMorning.mlDeltaPoints > evalEvening.mlDeltaPoints
        )
    }

    @Test
    fun `skipping during active scheduled slot hides task while pre-slot skip or auto-plan reschedule wakes non-tomorrow cooldowns`() {
        val slotStart = epochAt(2026, 4, 15, 10, 0)
        val duringSlot = epochAt(2026, 4, 15, 10, 10)
        val evalNow = epochAt(2026, 4, 15, 10, 15)
        val preSlot = epochAt(2026, 4, 15, 9, 30)

        val scheduledTask = TaskEntity(
            id = "sched-task-1",
            title = "Write architecture doc",
            plannedBlockMinutes = 45
        )
        val preSlotTask = TaskEntity(
            id = "sched-task-2",
            title = "Review pull requests",
            plannedBlockMinutes = 30
        )
        val autoPlannedTask = TaskEntity(
            id = "auto-task-1",
            title = "Prepare sprint demo",
            plannedBlockMinutes = 30,
            lastAutoScheduledAt = evalNow - 60_000L
        )
        val tomorrowTask = TaskEntity(
            id = "tomorrow-task-1",
            title = "File quarterly taxes",
            plannedBlockMinutes = 60,
            lastAutoScheduledAt = evalNow - 60_000L
        )

        var state = NextUpMlEngine.emptyState()
        // (a) Skip during active slot
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = scheduledTask,
            reason = SkipReason.LOWER_PRIORITY,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = duringSlot,
            zoneId = zone
        )
        // (b1) Pre-slot skip before scheduled window start
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = preSlotTask,
            reason = SkipReason.QUICK_SKIP,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = preSlot,
            zoneId = zone
        )
        // (b2) Skip before Auto Plan rescheduled
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = autoPlannedTask,
            reason = SkipReason.LOWER_PRIORITY,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = preSlot,
            zoneId = zone
        )
        // (b3) MOVE_TO_TOMORROW before scheduled slot / Auto Plan
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = tomorrowTask,
            reason = SkipReason.MOVE_TO_TOMORROW,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = preSlot,
            zoneId = zone
        )

        val psych = NextUpMlEngine.computePsychologicalState(state, "", evalNow, zone)

        val evalDuringSlot = NextUpMlEngine.evaluateTask(
            task = scheduledTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = evalNow,
            isScheduledNow = true,
            zoneId = zone,
            activeScheduledWindowStartMillis = slotStart
        )
        assertTrue(evalDuringSlot.isHiddenByCooldown)
        assertTrue(evalDuringSlot.isHiddenByWindowOrCooldown)
        assertFalse(evalDuringSlot.isHiddenByWindow)
        assertEquals(SkipReason.LOWER_PRIORITY, evalDuringSlot.cooldownReason)
        assertEquals(duringSlot, evalDuringSlot.cooldownSkippedAtMillis)

        val evalPreSlot = NextUpMlEngine.evaluateTask(
            task = preSlotTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = evalNow,
            isScheduledNow = true,
            zoneId = zone,
            activeScheduledWindowStartMillis = slotStart
        )
        assertFalse(evalPreSlot.isHiddenByCooldown)
        assertFalse(evalPreSlot.isHiddenByWindowOrCooldown)
        assertNull(evalPreSlot.cooldownReason)
        assertNull(evalPreSlot.cooldownSkippedAtMillis)

        val evalAutoPlanned = NextUpMlEngine.evaluateTask(
            task = autoPlannedTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = evalNow,
            isScheduledNow = false,
            zoneId = zone
        )
        assertFalse(evalAutoPlanned.isHiddenByCooldown)
        assertFalse(evalAutoPlanned.isHiddenByWindowOrCooldown)
        assertNull(evalAutoPlanned.cooldownReason)
        assertNull(evalAutoPlanned.cooldownSkippedAtMillis)

        val evalTomorrow = NextUpMlEngine.evaluateTask(
            task = tomorrowTask,
            mlState = state,
            psychState = psych,
            availableEnergy = 70,
            phase = EnergyPhase.PEAK,
            nowMillis = evalNow,
            isScheduledNow = true,
            zoneId = zone,
            activeScheduledWindowStartMillis = slotStart
        )
        assertTrue(evalTomorrow.isHiddenByCooldown)
        assertTrue(evalTomorrow.isHiddenByWindowOrCooldown)
        assertEquals(SkipReason.MOVE_TO_TOMORROW, evalTomorrow.cooldownReason)
        assertEquals(preSlot, evalTomorrow.cooldownSkippedAtMillis)
    }

    @Test
    fun `clearTaskCooldown removes only target task cooldown and preserves ML weights and signals`() {
        val now = epochAt(2026, 4, 15, 11, 0)
        val taskA = TaskEntity(id = "cd-a", title = "Draft design doc", contextTag = "writing")
        val taskB = TaskEntity(id = "cd-b", title = "Audit billing logs", contextTag = "finance")

        var state = NextUpMlEngine.emptyState()
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = taskA,
            reason = SkipReason.LOWER_PRIORITY,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now,
            zoneId = zone
        )
        state = NextUpMlEngine.recordSkip(
            mlState = state,
            task = taskB,
            reason = SkipReason.QUICK_SKIP,
            availableEnergy = 65,
            phase = EnergyPhase.PEAK,
            nowMillis = now + 1_000L,
            zoneId = zone
        )

        val cleared = NextUpMlEngine.clearTaskCooldown(state, taskA.id)

        assertNull(cleared.taskCooldowns[taskA.id])
        assertNotNull(cleared.taskCooldowns[taskB.id])
        assertEquals(state.totalSignals, cleared.totalSignals)
        assertEquals(state.skipSignals, cleared.skipSignals)
        assertEquals(state.positiveSignals, cleared.positiveSignals)
        for (i in 0 until NextUpMlEngine.FEATURE_COUNT) {
            assertEquals(state.weights[i], cleared.weights[i], 0.0)
            assertEquals(state.diagGradSq[i], cleared.diagGradSq[i], 0.0)
        }
        assertEquals(state.bayesianBuckets, cleared.bayesianBuckets)
        assertEquals(state.crossWeights, cleared.crossWeights)
    }
}
