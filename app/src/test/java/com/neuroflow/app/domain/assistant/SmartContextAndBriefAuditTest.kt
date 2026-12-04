package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.PhysiologicalEventLog
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.combineLocalDateAndTime
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.splitGoalDeadlineToTaskFields
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.domain.model.EnergyUiModel
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsRecurrence
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.StimulantDoseBout
import com.neuroflow.app.domain.service.StimulantType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SmartContextAndBriefAuditTest {

    private val zoneId: ZoneId = ZoneId.systemDefault()
    private val testDate: LocalDate = LocalDate.of(2026, 5, 15)

    private fun epochMillis(hour: Int, minute: Int = 0): Long =
        testDate.atTime(hour, minute).atZone(zoneId).toInstant().toEpochMilli()

    private fun dayStartMillis(): Long =
        testDate.atStartOfDay(zoneId).toInstant().toEpochMilli()

    private fun dayEndMillis(): Long =
        testDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L

    private fun snapshotAt(
        now: Long,
        usableEnergy: Int = 52,
        phase: EnergyPhase = EnergyPhase.DIP
    ) = CircadianSnapshot(
        timestampMillis = now,
        usableEnergy = usableEnergy,
        homeostaticPressureS = 0.52,
        circadianAlertnessC = 0.48,
        focusDepletionPenalty = 0.06,
        phase = phase
    )

    private fun encodePhysLogs(logs: List<PhysiologicalEventLog>): String {
        val arr = JSONArray()
        logs.forEach { log ->
            arr.put(
                JSONObject().apply {
                    put("type", log.type.name)
                    put("timestampMillis", log.timestampMillis)
                    put("durationMinutes", log.durationMinutes)
                    put("intensity", log.intensity)
                    if (!log.sourceCheckInType.isNullOrBlank()) {
                        put("sourceCheckInType", log.sourceCheckInType)
                    }
                }
            )
        }
        return arr.toString()
    }

    private fun encodeStimLogs(logs: List<StimulantDoseBout>): String {
        val arr = JSONArray()
        logs.forEach { dose ->
            arr.put(
                JSONObject().apply {
                    put("type", dose.type.name)
                    put("timestampMillis", dose.timestampMillis)
                    put("doseMg", dose.doseMg)
                }
            )
        }
        return arr.toString()
    }

    // --- 1. Boost Energy Skip & Deep Context Awareness ---

    @Test
    fun skippingHeroBoosterSuppressesItImmediatelyAndPromotesNextCandidate() {
        val now = epochMillis(14, 30)
        val snap = snapshotAt(now, usableEnergy = 46, phase = EnergyPhase.DIP)
        val basePrefs = UserPreferences(wakeUpHour = 7, sleepHour = 23)

        val initial = EnergyBoosterEngine.recommendBoosters(
            prefs = basePrefs,
            snapshot = snap,
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId
        )
        assertTrue(initial.size >= 2)
        val skippedHero = initial.first()

        val updatedAffinity = EnergyBoosterEngine.recordAffinityEvent(
            json = basePrefs.boosterAffinityJson,
            type = skippedHero.type,
            completed = false,
            nowMillis = now
        )
        val prefsAfterSkip = basePrefs.copy(boosterAffinityJson = updatedAffinity)

        val afterSkip = EnergyBoosterEngine.recommendBoosters(
            prefs = prefsAfterSkip,
            snapshot = snap,
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId
        )
        assertTrue(afterSkip.isNotEmpty())
        assertFalse(
            "Skipped hero booster (${skippedHero.type}) must be suppressed immediately",
            afterSkip.any { it.type == skippedHero.type }
        )
        assertNotEquals(skippedHero.type, afterSkip.first().type)
        assertTrue(afterSkip.first().isHeroPick)
    }

    @Test
    fun activeFocusSessionAndProtectedSlotsShapeBoosterContext() {
        val now = epochMillis(14, 0)
        val protectedMeeting = ProtectedTimeSlot(
            id = "standup",
            label = "Client Sync",
            startMinuteOfDay = 14 * 60 + 25,
            durationMinutes = 35,
            recurrence = PtsRecurrence.DAILY,
            isEnabled = true
        )
        val ctx = EnergyBoosterEngine.buildScheduleBoosterContext(
            activeTasks = emptyList(),
            nowMillis = now,
            dayStartMillis = dayStartMillis(),
            dayEndMillis = dayEndMillis(),
            protectedTimeSlots = listOf(protectedMeeting),
            isFocusSessionActive = true,
            zoneId = zoneId
        )

        assertTrue(ctx.isFocusSessionActive)
        assertEquals(25, ctx.nextProtectedSlotMinutesAway)
        assertEquals("Client Sync", ctx.nextProtectedSlotLabel)
        assertEquals(25, ctx.availableGapMinutes)

        val recs = EnergyBoosterEngine.recommendBoosters(
            prefs = UserPreferences(wakeUpHour = 7, sleepHour = 23),
            snapshot = snapshotAt(now, usableEnergy = 48, phase = EnergyPhase.DIP),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId,
            context = ctx.copy(todayHydrationCount = 1)
        )
        assertTrue(recs.isNotEmpty())
        assertTrue(
            "Active focus session should prioritize quick desk-friendly booster (Hydrate or Rest)",
            recs.first().type == EnergyBoosterType.HYDRATION || recs.first().type == EnergyBoosterType.REST_BREAK
        )
        assertFalse(
            "Active focus session should suppress disruptive long off-desk boosters like Power Nap or Meal Refuel",
            recs.any { it.type == EnergyBoosterType.POWER_NAP || it.type == EnergyBoosterType.MEAL_REFUEL }
        )
    }

    @Test
    fun recentMealSuppressesSnackAndBoostsPostMealWalkWhileCurveTrajectoryDetectsDip() {
        val now = epochMillis(15, 0)
        val lunchAt230Pm = epochMillis(14, 30)
        val mealLogJson = encodePhysLogs(
            listOf(
                PhysiologicalEventLog(
                    type = PhysiologicalEventType.MEAL,
                    timestampMillis = lunchAt230Pm,
                    durationMinutes = 25,
                    sourceCheckInType = CheckInLogType.LUNCH.name
                )
            )
        )
        val timeline = listOf(
            snapshotAt(now, usableEnergy = 58, phase = EnergyPhase.REBOUND),
            snapshotAt(now + 30 * 60_000L, usableEnergy = 48, phase = EnergyPhase.DIP),
            snapshotAt(now + 60 * 60_000L, usableEnergy = 42, phase = EnergyPhase.DIP)
        )
        val (delta60m, dipInMin) = EnergyBoosterEngine.computeCurveTrajectory(timeline, now)
        assertEquals(-16, delta60m)
        assertEquals(30, dipInMin)

        val recs = EnergyBoosterEngine.recommendBoosters(
            prefs = UserPreferences(
                wakeUpHour = 7,
                sleepHour = 23,
                quickPhysiologicalLogsJson = mealLogJson
            ),
            snapshot = snapshotAt(now, usableEnergy = 52, phase = EnergyPhase.DIP),
            burnoutRiskState = BurnoutRiskState(),
            stimulants = emptyList(),
            naps = emptyList(),
            nowMillis = now,
            zoneId = zoneId,
            context = BoosterContext(
                energyDeltaNext60m = delta60m,
                upcomingDipInMinutes = dipInMin,
                todayHydrationCount = 4
            )
        )

        assertFalse(
            "Recent meal 30m ago must suppress Balanced Snack",
            recs.any { it.type == EnergyBoosterType.BALANCED_SNACK }
        )
        assertFalse(
            "Recent meal 30m ago must suppress Meal Refuel",
            recs.any { it.type == EnergyBoosterType.MEAL_REFUEL }
        )
        assertTrue(
            "Post-meal sunlight walk should be recommended after eating 30m ago",
            recs.any { it.type == EnergyBoosterType.SUNLIGHT_WALK }
        )
    }

    // --- 2. Bio & Check-In Timestamp Isolation (3 PM Lunch Bug Fix) ---

    @Test
    fun loggingLunchAt3PmDoesNotMarkSnacksOrDinnerAsLogged() {
        val now = epochMillis(15, 15)
        val lunch3Pm = epochMillis(15, 0)
        val epochDay = testDate.toEpochDay()

        val stateJson = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay = epochDay,
            records = mapOf(
                CheckInLogType.LUNCH to CheckInDailyRecord(
                    type = CheckInLogType.LUNCH,
                    status = CheckInDailyStatus.LOGGED,
                    loggedAtMillis = lunch3Pm,
                    detailLabel = "Lunch"
                )
            )
        )
        val physJson = encodePhysLogs(
            listOf(
                PhysiologicalEventLog(
                    type = PhysiologicalEventType.MEAL,
                    timestampMillis = lunch3Pm,
                    durationMinutes = 25,
                    sourceCheckInType = CheckInLogType.LUNCH.name
                )
            )
        )

        val prefs = UserPreferences(
            dailyCheckInStateJson = stateJson,
            quickPhysiologicalLogsJson = physJson
        )
        val entries = ProactiveCheckInCoordinator.buildTodayLogbookEntries(
            prefs = prefs,
            nowMillis = now,
            zoneId = zoneId
        )
        val byType = entries.associateBy { it.type }

        assertEquals(CheckInDailyStatus.LOGGED, byType[CheckInLogType.LUNCH]?.status)
        assertEquals(lunch3Pm, byType[CheckInLogType.LUNCH]?.loggedAtMillis)
        assertEquals(
            "Snacks MUST remain PENDING when Lunch is logged at 3:00 PM",
            CheckInDailyStatus.PENDING,
            byType[CheckInLogType.SNACKS]?.status
        )
        assertEquals(
            "Dinner MUST remain PENDING when Lunch is logged at 3:00 PM",
            CheckInDailyStatus.PENDING,
            byType[CheckInLogType.DINNER]?.status
        )
        assertEquals(
            "Workout MUST remain PENDING when only Lunch was logged",
            CheckInDailyStatus.PENDING,
            byType[CheckInLogType.WORKOUT]?.status
        )
    }

    @Test
    fun untaggedQuickBioMealMatchesAtMostOneClosestMealSlotAndNeverSnacks() {
        val now = epochMillis(15, 10)
        val untaggedMealAt230Pm = epochMillis(14, 30)
        val physJson = encodePhysLogs(
            listOf(
                PhysiologicalEventLog(
                    type = PhysiologicalEventType.MEAL,
                    timestampMillis = untaggedMealAt230Pm,
                    durationMinutes = 25,
                    sourceCheckInType = null
                )
            )
        )
        val roundTripped = parsePhysiologicalLogs(physJson)
        assertEquals(1, roundTripped.size)
        assertNull(roundTripped.first().sourceCheckInType)

        val entries = ProactiveCheckInCoordinator.buildTodayLogbookEntries(
            prefs = UserPreferences(quickPhysiologicalLogsJson = physJson),
            nowMillis = now,
            zoneId = zoneId
        )
        val byType = entries.associateBy { it.type }
        val loggedMealSlots = listOf(CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER)
            .count { byType[it]?.status == CheckInDailyStatus.LOGGED }

        assertEquals("Untagged meal should claim at most 1 meal slot", 1, loggedMealSlots)
        assertEquals(CheckInDailyStatus.LOGGED, byType[CheckInLogType.LUNCH]?.status)
        assertEquals(CheckInDailyStatus.PENDING, byType[CheckInLogType.SNACKS]?.status)
        assertEquals(CheckInDailyStatus.PENDING, byType[CheckInLogType.DINNER]?.status)
    }

    // --- 3. Mandatory Goal Deadline Date + Time Helpers & Inheritance ---

    @Test
    fun goalDeadlineDateAndTimeSplitPreservesExactTimeForInheritedTasks() {
        val dayStart = startOfLocalDay(epochMillis(0, 0))
        val combined530Pm = combineLocalDateAndTime(dayStart, hour = 17, minute = 30)
        val (taskDate, taskTime) = splitGoalDeadlineToTaskFields(combined530Pm)

        assertEquals(dayStart, taskDate)
        assertEquals(17 * 3_600_000L + 30 * 60_000L, taskTime)

        val inheritedTask = TaskEntity(
            title = "Ship goal milestone",
            deadlineDate = taskDate,
            deadlineTime = taskTime
        )
        assertEquals(combined530Pm, inheritedTask.resolveDeadlineEpochMillis())

        // Explicit 12:00 AM midnight preserves non-null deadlineTime
        val combinedMidnight = combineLocalDateAndTime(dayStart, hour = 0, minute = 0)
        val (midDate, midTime) = splitGoalDeadlineToTaskFields(combinedMidnight)
        assertEquals(dayStart, midDate)
        assertNotNull(midTime)
        assertTrue(midTime!! > 0L)

        // Legacy date-only goal (exact 00:00:00.000) maps to (dayStart, null)
        val (legacyDate, legacyTime) = splitGoalDeadlineToTaskFields(dayStart)
        assertEquals(dayStart, legacyDate)
        assertNull(legacyTime)
    }

    // --- 4. Upgraded 3-Pillar Smart Assistant Brief ---

    @Test
    fun smartAssistantBriefSynthesizesAllThreeLivePillarsAccurately() {
        val now = epochMillis(14, 0)
        val dayStart = dayStartMillis()
        val epochDay = testDate.toEpochDay()
        val caffeineAtNoon = encodeStimLogs(
            listOf(StimulantDoseBout(type = StimulantType.CAFFEINE, timestampMillis = epochMillis(12, 0), doseMg = 100.0))
        )
        val lunchLogJson = encodePhysLogs(
            listOf(
                PhysiologicalEventLog(
                    type = PhysiologicalEventType.MEAL,
                    timestampMillis = epochMillis(12, 45),
                    durationMinutes = 25,
                    sourceCheckInType = CheckInLogType.LUNCH.name
                )
            )
        )
        val checkInJson = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay = epochDay,
            records = mapOf(
                CheckInLogType.LUNCH to CheckInDailyRecord(
                    type = CheckInLogType.LUNCH,
                    status = CheckInDailyStatus.LOGGED,
                    loggedAtMillis = epochMillis(12, 45),
                    detailLabel = "Lunch"
                )
            )
        )
        val prefs = UserPreferences(
            wakeUpHour = 7,
            sleepHour = 23,
            stimulantLogsJson = caffeineAtNoon,
            quickPhysiologicalLogsJson = lunchLogJson,
            dailyCheckInStateJson = checkInJson,
            todayHydrationEpochDay = epochDay,
            todayHydrationCount = 3,
            adaptiveSystemDirective = "Protect your morning focus peak for architecture work."
        )

        val goalDeadline = combineLocalDateAndTime(dayStart + 86_400_000L, 17, 0)
        val goal = GoalEntity(
            id = "goal-launch",
            title = "Launch V2 Release",
            targetDate = goalDeadline,
            priority = Priority.HIGH
        )
        val (gDate, gTime) = splitGoalDeadlineToTaskFields(goalDeadline)
        val completedStep = TaskEntity(
            id = "t1",
            title = "Finalize API",
            goalId = goal.id,
            status = TaskStatus.COMPLETED,
            deadlineDate = gDate,
            deadlineTime = gTime
        )
        val urgentStep = TaskEntity(
            id = "t2",
            title = "Submit Play Store build",
            goalId = goal.id,
            status = TaskStatus.ACTIVE,
            priority = Priority.HIGH,
            isFrog = true,
            deadlineDate = dayStart,
            deadlineTime = 16 * 3_600_000L // Due in 2h
        )
        val lastNightSleep = SleepLogEntity(
            startAt = epochMillis(0, 30),
            endAt = epochMillis(7, 0),
            durationMinutes = 390 // 6h 30m -> 1h 30m debt
        )
        val timeline = listOf(
            snapshotAt(now, usableEnergy = 64, phase = EnergyPhase.REBOUND),
            snapshotAt(now + 30 * 60_000L, usableEnergy = 54, phase = EnergyPhase.DIP),
            snapshotAt(now + 60 * 60_000L, usableEnergy = 50, phase = EnergyPhase.DIP)
        )

        val brief = SmartAssistantBriefEngine.buildBrief(
            nowMillis = now,
            zoneId = zoneId,
            prefs = prefs,
            snapshot = snapshotAt(now, usableEnergy = 64, phase = EnergyPhase.REBOUND),
            energyUi = EnergyUiModel(availableEnergy = 64, sleepPressurePoints = 38, fatigueZone = FatigueZone.MODERATE),
            dayTimeline = timeline,
            allTasks = listOf(completedStep, urgentStep),
            allGoals = listOf(goal),
            sleepLogs = listOf(lastNightSleep),
            todayFocusMinutes = 75,
            appSwitchesToday = 2
        )

        assertEquals(3, brief.pillars.size)
        val byId = brief.pillars.associateBy { it.id }

        val energyPillar = byId["energy_recovery"]!!
        assertTrue(energyPillar.detail.contains("6h 30m"))
        assertTrue(energyPillar.detail.contains("caffeine", ignoreCase = true))
        assertTrue(energyPillar.metrics.any { it.contains("Cutoff") })

        val focusPillar = byId["focus_deadlines"]!!
        assertTrue(focusPillar.detail.contains("Submit Play Store build"))
        assertEquals(BriefTone.CAUTION, focusPillar.tone)

        val goalsFuelPillar = byId["goals_fuel"]!!
        assertTrue(goalsFuelPillar.detail.contains("Launch V2 Release"))
        assertTrue(goalsFuelPillar.detail.contains("1/2 steps (50%)"))
        assertTrue(goalsFuelPillar.detail.contains("3/6 cups"))
        assertEquals("Protect your morning focus peak for architecture work.", brief.coachDirective)
    }
}
