package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.StimulantType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SmartCheckInCoordinatorEnhancementTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val testDate: LocalDate = LocalDate.of(2026, 11, 21)

    private fun epochAt(hour: Int, minute: Int = 0): Long =
        testDate.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private fun singleTypeConfig(
        type: CheckInLogType,
        minuteOfDay: Int = type.defaultMinuteOfDay,
        isUserCustomized: Boolean = false
    ): String = SmartAssistantCodecs.encodeCheckInConfigs(
        CheckInLogType.entries.map {
            CheckInConfigEntry(
                type = it,
                enabled = it == type,
                defaultMinuteOfDay = if (it == type) minuteOfDay else it.defaultMinuteOfDay,
                isUserCustomized = if (it == type) isUserCustomized else false
            )
        }
    )

    @Test
    fun `stale morning prompts expire cleanly and never resurface at night`() {
        // Only SLEEP_RECAP and BREAKFAST enabled; user opens app at 20:45
        val configsJson = SmartAssistantCodecs.encodeCheckInConfigs(
            CheckInLogType.entries.map {
                CheckInConfigEntry(
                    type = it,
                    enabled = it == CheckInLogType.SLEEP_RECAP || it == CheckInLogType.BREAKFAST
                )
            }
        )
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = configsJson,
            wakeUpHour = 7,
            sleepHour = 23
        )

        val dueAtNight = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = epochAt(20, 45),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Expired Sleep and Breakfast prompts must not fire at 8:45 PM", dueAtNight)
    }

    @Test
    fun `windows adapt to wake time, bedtime, and chronotype unless explicitly user-customized`() {
        val lunchCfg = CheckInConfigEntry(type = CheckInLogType.LUNCH, enabled = true, isUserCustomized = false)

        val earlyBirdPrefs = UserPreferences(
            wakeUpHour = 5,
            sleepHour = 21,
            manualChronotype = ChronotypeProfile.DEFINITE_MORNING.name
        )
        val nightOwlPrefs = UserPreferences(
            wakeUpHour = 10,
            sleepHour = 2,
            manualChronotype = ChronotypeProfile.DEFINITE_EVENING.name
        )

        val (earlyStart, _) = ProactiveCheckInCoordinator.resolveEffectiveWindow(lunchCfg, earlyBirdPrefs)
        val (owlStart, _) = ProactiveCheckInCoordinator.resolveEffectiveWindow(lunchCfg, nightOwlPrefs)

        assertTrue(
            "Early riser lunch ($earlyStart) must open significantly earlier than night owl lunch ($owlStart)",
            earlyStart + 240 < owlStart
        )

        // Explicitly customized time must override adaptive calculation
        val customLunchCfg = CheckInConfigEntry(
            type = CheckInLogType.LUNCH,
            enabled = true,
            defaultMinuteOfDay = 12 * 60 + 15,
            isUserCustomized = true
        )
        val (customStart, _) = ProactiveCheckInCoordinator.resolveEffectiveWindow(customLunchCfg, nightOwlPrefs)
        assertEquals(12 * 60 + 15, customStart)
    }

    @Test
    fun `late caffeine prompt is hidden past safe circadian cutoff and when daily intake already high`() {
        // User sleeps at 21:00 -> safe caffeine cutoff is ~13:26
        val prefsLate = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = singleTypeConfig(
                type = CheckInLogType.CAFFEINE,
                minuteOfDay = 15 * 60, // customized to 3 PM (past safe cutoff for 9 PM bedtime)
                isUserCustomized = true
            ),
            wakeUpHour = 6,
            sleepHour = 21
        )

        val lateCaffeine = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefsLate,
            nowMillis = epochAt(15, 10),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Caffeine prompt past safe cutoff must be hidden", lateCaffeine)

        // Snoozed caffeine must also hide if user already consumed >= 250mg today
        val epochDay = testDate.toEpochDay()
        val snoozedState = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay = epochDay,
            records = mapOf(
                CheckInLogType.CAFFEINE to CheckInDailyRecord(
                    type = CheckInLogType.CAFFEINE,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = epochAt(11, 0)
                )
            )
        )
        val heavyCaffeineJson = JSONArray().put(
            JSONObject().apply {
                put("type", StimulantType.CAFFEINE.name)
                put("timestampMillis", epochAt(8, 30))
                put("doseMg", 260.0)
            }
        ).toString()
        val prefsHighIntake = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = singleTypeConfig(CheckInLogType.CAFFEINE),
            dailyCheckInStateJson = snoozedState,
            stimulantLogsJson = heavyCaffeineJson,
            wakeUpHour = 7,
            sleepHour = 23
        )
        val highIntakePrompt = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefsHighIntake,
            nowMillis = epochAt(11, 5),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Caffeine prompt must hide when daily caffeine already logged", highIntakePrompt)
    }

    @Test
    fun `unneeded nap prompt is hidden when energy is high and sleep pressure is low, or within 6h of bedtime`() {
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = singleTypeConfig(CheckInLogType.NAP),
            wakeUpHour = 7,
            sleepHour = 23 // 6h cutoff is 17:00
        )

        // At 15:15 with high energy & low sleep pressure -> hidden
        val energizedNap = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = epochAt(15, 15),
            isFocusSessionActive = false,
            zoneId = zone,
            usableEnergy = 78,
            sleepPressureS = 0.30
        )
        assertNull("Nap prompt must hide when energy is high and sleep pressure is low", energizedNap)

        // At 15:15 with afternoon dip & higher sleep pressure -> shown!
        val tiredNap = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = epochAt(15, 15),
            isFocusSessionActive = false,
            zoneId = zone,
            usableEnergy = 46,
            sleepPressureS = 0.62
        )
        assertNotNull("Nap prompt should appear during afternoon dip with elevated sleep pressure", tiredNap)
        assertEquals(CheckInLogType.NAP, tiredNap?.type)

        // At 17:15 (< 6h before 23:00 bedtime) -> hidden even if tired
        val tooCloseToBedNap = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = epochAt(17, 15),
            isFocusSessionActive = false,
            zoneId = zone,
            usableEnergy = 40,
            sleepPressureS = 0.70
        )
        assertNull("Nap prompt must never appear within 6h of bedtime", tooCloseToBedNap)
    }

    @Test
    fun `snack prompt hides when a meal was logged within the last 120 minutes`() {
        val recentMealJson = JSONArray().put(
            JSONObject().apply {
                put("type", PhysiologicalEventType.MEAL.name)
                put("timestampMillis", epochAt(15, 30)) // 50 mins before 16:20
                put("durationMinutes", 30)
                put("intensity", 1.0)
            }
        ).toString()
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = singleTypeConfig(CheckInLogType.SNACKS),
            quickPhysiologicalLogsJson = recentMealJson,
            wakeUpHour = 7,
            sleepHour = 23
        )

        val snackRightAfterMeal = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = epochAt(16, 20),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Snack prompt should not fire right after a recent meal", snackRightAfterMeal)
    }

    @Test
    fun `global cross-popup cooldown blocks fresh check-ins for 20m after any popup dismissal`() {
        val nowLunch = epochAt(13, 40)
        val prefsAfterWellnessDismiss = UserPreferences(
            checkInsMasterEnabled = true,
            lastWellnessNudgeDismissedAtMillis = nowLunch - 10 * 60_000L // 10m ago
        )

        assertTrue(ProactiveCheckInCoordinator.isInGlobalPopupCooldown(prefsAfterWellnessDismiss, nowLunch))
        val suppressed = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefsAfterWellnessDismiss,
            nowMillis = nowLunch,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Fresh check-in must pause during 20m global cooldown after another popup", suppressed)

        // 21 minutes later -> cooldown cleared and Lunch proposal fires cleanly
        val afterCooldown = nowLunch + 11 * 60_000L
        assertFalse(ProactiveCheckInCoordinator.isInGlobalPopupCooldown(prefsAfterWellnessDismiss, afterCooldown))
        val due = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefsAfterWellnessDismiss,
            nowMillis = afterCooldown,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNotNull(due)
        assertEquals(CheckInLogType.LUNCH, due?.type)
        assertTrue(due!!.contextBadge.isNotBlank())
        assertTrue(due.reasonSubtitle.isNotBlank())
    }

    @Test
    fun `past-time presets include 15m, 30m, 1h, and 2h ago and resolve timestamps accurately`() {
        val labels = SmartAssistantCodecs.DEFAULT_PAST_TIME_PRESETS.map { it.label }
        assertEquals(listOf("Just now", "15m ago", "30m ago", "1h ago", "2h ago"), labels)

        val nowAtEightPm = epochAt(20, 0)
        // Index 0 -> Just now
        assertEquals(
            nowAtEightPm,
            SmartAssistantCodecs.resolvePastCheckInTimestampMillis(0, customPastMillis = 0L, nowMillis = nowAtEightPm)
        )
        // Index 2 -> 30m ago (7:30 PM)
        val resolved30m = SmartAssistantCodecs.resolvePastCheckInTimestampMillis(2, customPastMillis = 0L, nowMillis = nowAtEightPm)
        assertEquals(epochAt(19, 30), resolved30m)
        assertEquals(
            "Log Dinner · 30m ago (7:30 PM)",
            SmartAssistantCodecs.formatCheckInConfirmLabel(CheckInLogType.DINNER, 2, resolved30m, zone)
        )

        // Custom exact time (-1) -> uses customPastMillis, clamped at now
        val customTs = epochAt(19, 15)
        val resolvedCustom = SmartAssistantCodecs.resolvePastCheckInTimestampMillis(-1, customPastMillis = customTs, nowMillis = nowAtEightPm)
        assertEquals(customTs, resolvedCustom)
        assertEquals(
            "Log Dinner at 7:15 PM",
            SmartAssistantCodecs.formatCheckInConfirmLabel(CheckInLogType.DINNER, -1, resolvedCustom, zone)
        )

        // Future custom timestamp is clamped to now
        val futureTs = epochAt(21, 0)
        assertEquals(
            nowAtEightPm,
            SmartAssistantCodecs.resolvePastCheckInTimestampMillis(-1, customPastMillis = futureTs, nowMillis = nowAtEightPm)
        )
    }

    @Test
    fun `non-sleep check-in types use explicit Yes confirmation labels for step 1`() {
        val nonSleepTypes = CheckInLogType.entries.filter { it != CheckInLogType.SLEEP_RECAP }
        nonSleepTypes.forEach { type ->
            assertTrue(
                "${type.name} primaryYesLabel (${type.primaryYesLabel}) should start with 'Yes,'",
                type.primaryYesLabel.startsWith("Yes,")
            )
        }
    }

    @Test
    fun `evaluateMissedCheckInCatchUp surfaces closed unlogged bio items across all 8 types and excludes skipped or telemetry-covered ones`() {
        val nowEvening = epochAt(20, 0) // 8:00 PM: Sleep, Breakfast, Caffeine, Lunch, Nap, Snack have closed; Dinner is open
        val epochDay = testDate.toEpochDay()
        val stateJson = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay,
            mapOf(
                // Explicitly skipped Lunch -> must NOT be asked again
                CheckInLogType.LUNCH to CheckInDailyRecord(CheckInLogType.LUNCH, CheckInDailyStatus.SKIPPED)
            )
        )
        // Breakfast covered by telemetry meal at 9:15 AM
        val breakfastPhysJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "m1")
                put("type", PhysiologicalEventType.MEAL.name)
                put("timestampMillis", epochAt(9, 15))
                put("durationMinutes", 30)
                put("intensity", 1.0)
                put("sourceCheckInType", CheckInLogType.BREAKFAST.name)
            })
        }.toString()

        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            wakeUpHour = 7,
            sleepHour = 23,
            dailyCheckInStateJson = stateJson,
            quickPhysiologicalLogsJson = breakfastPhysJson
        )

        val catchUp = ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp(
            prefs = prefs,
            nowMillis = nowEvening,
            isFocusSessionActive = false,
            zoneId = zone
        )

        assertNotNull(catchUp)
        val missedTypes = catchUp!!.items.map { it.type }
        // Breakfast (telemetry) and Lunch (skipped) excluded; Workout (18:00..22:00) and Dinner (20:00..23:30) still active/open
        assertFalse(CheckInLogType.BREAKFAST in missedTypes)
        assertFalse(CheckInLogType.LUNCH in missedTypes)
        assertFalse(CheckInLogType.DINNER in missedTypes)
        // Sleep, Caffeine, Nap, Snacks all closed unlogged and must appear chronologically
        assertEquals(
            listOf(CheckInLogType.SLEEP_RECAP, CheckInLogType.CAFFEINE, CheckInLogType.NAP, CheckInLogType.SNACKS),
            missedTypes
        )
    }

    @Test
    fun `snoozed missed catch-up pauses until snoozedUntilMillis then resurfaces persistently as follow-up`() {
        val nowAfternoon = epochAt(16, 0)
        val snoozeTarget = epochAt(16, 45)
        val epochDay = testDate.toEpochDay()
        val stateJson = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay,
            mapOf(
                CheckInLogType.BREAKFAST to CheckInDailyRecord(
                    type = CheckInLogType.BREAKFAST,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = snoozeTarget,
                    retryCount = 1
                ),
                CheckInLogType.CAFFEINE to CheckInDailyRecord(
                    type = CheckInLogType.CAFFEINE,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = snoozeTarget,
                    retryCount = 1
                )
            )
        )
        val configsJson = SmartAssistantCodecs.encodeCheckInConfigs(
            CheckInLogType.entries.map {
                CheckInConfigEntry(
                    type = it,
                    enabled = it == CheckInLogType.BREAKFAST || it == CheckInLogType.CAFFEINE
                )
            }
        )
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = configsJson,
            dailyCheckInStateJson = stateJson,
            wakeUpHour = 7,
            sleepHour = 23,
            lastCheckInPromptAtMillis = nowAfternoon - 5 * 60_000L // within 20m global cooldown
        )

        // Before snooze expires -> suppressed
        val beforeExpiry = ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp(
            prefs = prefs,
            nowMillis = epochAt(16, 20),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull(beforeExpiry)

        // After snooze expires -> resurfaces even if another popup cooldown hasn't passed, marked as follow-up
        val afterExpiry = ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp(
            prefs = prefs,
            nowMillis = epochAt(16, 46),
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNotNull(afterExpiry)
        assertTrue(afterExpiry!!.isFollowUp)
        assertEquals(listOf(CheckInLogType.BREAKFAST, CheckInLogType.CAFFEINE), afterExpiry.items.map { it.type })
    }

    @Test
    fun `Day-1 live check-ins wait until firstWinCompleted or 10m grace elapses`() {
        val onboardingTime = epochAt(13, 30) // During lunch check-in window
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            checkInConfigJson = singleTypeConfig(CheckInLogType.LUNCH),
            wakeUpHour = 7,
            sleepHour = 23,
            onboardingCompleted = true,
            onboardingCompletedAtMillis = onboardingTime,
            firstWinCompleted = false
        )

        // 4 minutes post-onboarding without first win -> held quietly
        val heldDuringGrace = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = onboardingTime + 4 * 60_000L,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull("Day-1 live check-in should hold during 10m grace before first win", heldDuringGrace)

        // With firstWinCompleted = true -> fires immediately even at +4 minutes
        val releasedByWin = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs.copy(firstWinCompleted = true),
            nowMillis = onboardingTime + 4 * 60_000L,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNotNull("Day-1 live check-in should release immediately after firstWinCompleted", releasedByWin)
        assertEquals(CheckInLogType.LUNCH, releasedByWin?.type)

        // Without first win, once 10 minutes elapse -> fires automatically
        val releasedAfterGrace = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = onboardingTime + 10 * 60_000L,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNotNull("Day-1 live check-in should release after 10m grace elapses", releasedAfterGrace)
        assertEquals(CheckInLogType.LUNCH, releasedAfterGrace?.type)
    }

    @Test
    fun `install-day missed catch-up ignores windows that closed before onboardingCompletedAtMillis`() {
        // User installs & completes onboarding at 16:30 -> Sleep, Breakfast, Caffeine, Lunch, Nap already closed prior to install
        val onboardingAt = epochAt(16, 30)
        val prefs = UserPreferences(
            checkInsMasterEnabled = true,
            wakeUpHour = 7,
            sleepHour = 23,
            onboardingCompleted = true,
            onboardingCompletedAtMillis = onboardingAt,
            firstWinCompleted = true
        )

        val catchUpAtEvening = ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp(
            prefs = prefs,
            nowMillis = epochAt(20, 0),
            isFocusSessionActive = false,
            zoneId = zone
        )
        val missedTypes = catchUpAtEvening?.items?.map { it.type }.orEmpty()
        assertFalse("Pre-install Sleep window must not appear in Day-1 catch-up", CheckInLogType.SLEEP_RECAP in missedTypes)
        assertFalse("Pre-install Breakfast window must not appear in Day-1 catch-up", CheckInLogType.BREAKFAST in missedTypes)
        assertFalse("Pre-install Lunch window must not appear in Day-1 catch-up", CheckInLogType.LUNCH in missedTypes)
    }
}


