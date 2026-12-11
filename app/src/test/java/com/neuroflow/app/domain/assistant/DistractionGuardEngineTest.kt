package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class DistractionGuardEngineTest {

    private val baseNow = 1_760_000_000_000L
    private val zone = ZoneOffset.UTC
    private val distractingApps = setOf("com.instagram.android", "com.zhiliaoapp.musically", "com.google.android.youtube")

    private fun normalTask(id: String = "norm-1", title: String = "Organize notes") = TaskEntity(
        id = id,
        title = title,
        quadrant = Quadrant.SCHEDULE,
        priority = Priority.MEDIUM,
        status = TaskStatus.ACTIVE
    )

    private fun urgentTask(
        id: String = "urg-1",
        title: String = "Ship Q2 Launch",
        isFrog: Boolean = false,
        quadrant: Quadrant = Quadrant.DO_FIRST,
        priority: Priority = Priority.HIGH,
        deadlineMillis: Long? = null
    ) = TaskEntity(
        id = id,
        title = title,
        quadrant = quadrant,
        priority = priority,
        isFrog = isFrog,
        deadlineDate = deadlineMillis,
        deadlineTime = deadlineMillis,
        status = TaskStatus.ACTIVE
    )

    @Test
    fun `stakes router separates Urgent and Important into Track 2 Duolingo Max and normal tasks into Track 1`() {
        val prefs = UserPreferences()
        val state = DistractionGuardState(stateEpochDay = DistractionGuardEngine.currentEpochDay(baseNow, zone))

        val normalOnly = DistractionGuardEngine.selectTargetTask(listOf(normalTask()), prefs, state, baseNow)
        assertNotNull(normalOnly)
        assertEquals(DistractionTrack.NORMAL_ANTI_ANGER, normalOnly!!.second)

        val withDoFirstHigh = DistractionGuardEngine.selectTargetTask(
            listOf(normalTask(), urgentTask()),
            prefs,
            state,
            baseNow
        )
        assertNotNull(withDoFirstHigh)
        assertEquals(DistractionTrack.DUOLINGO_MAX_URGENT, withDoFirstHigh!!.second)
        assertEquals("urg-1", withDoFirstHigh.first.id)

        val frogTask = urgentTask(id = "frog-1", isFrog = true, quadrant = Quadrant.SCHEDULE, priority = Priority.MEDIUM)
        assertTrue(DistractionGuardEngine.isUrgentAndImportant(frogTask, baseNow))

        val dueIn30mHigh = urgentTask(
            id = "due-30",
            quadrant = Quadrant.SCHEDULE,
            priority = Priority.HIGH,
            deadlineMillis = baseNow + 30 * 60_000L
        )
        assertTrue(DistractionGuardEngine.isUrgentAndImportant(dueIn30mHigh, baseNow))
    }

    @Test
    fun `Track 1 waits for sustained dwell unless rapid multi-app doomscroll switching occurs`() {
        val prefs = UserPreferences(
            distractionTriggerMode = DistractionTriggerMode.SMART_HYBRID.key,
            distractionDwellThresholdMinutes = 4
        )
        val tasks = listOf(normalTask())

        // 2 minutes dwell, 1 switch -> stays silent
        val shortDwell = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal(
                foregroundPackage = "com.instagram.android",
                continuousDwellMinutes = 2,
                recentDistractingSwitches = 1
            ),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertFalse(shortDwell.shouldFire)

        // Rapid switching (3+ switches in 5m) -> fires Strike 1 immediately
        val rapidSwitch = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal(
                foregroundPackage = "com.instagram.android",
                continuousDwellMinutes = 1,
                recentDistractingSwitches = 3
            ),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertTrue(rapidSwitch.shouldFire)
        assertEquals(DistractionTrack.NORMAL_ANTI_ANGER, rapidSwitch.track)
        assertEquals(1, rapidSwitch.stage)
        assertFalse(rapidSwitch.stickyNotification)
    }

    @Test
    fun `Track 1 enforces 2-strike hard ceiling and activates passive-ignore automatic cool-off`() {
        val prefs0 = UserPreferences(
            distractionDwellThresholdMinutes = 4,
            distractionMaxStrikesPerEpisode = 2,
            distractionFollowUpGapMinutes = 5
        )
        val tasks = listOf(normalTask())

        // Strike 1 at t=0
        val strike1 = DistractionGuardEngine.evaluate(
            prefs = prefs0,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 4),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertTrue(strike1.shouldFire)
        assertEquals(1, strike1.stage)
        assertFalse(strike1.stickyNotification)

        val prefsAfterS1 = prefs0.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(strike1.updatedState))

        // Strike 2 at t=+5m
        val strike2 = DistractionGuardEngine.evaluate(
            prefs = prefsAfterS1,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 9),
            distractingPackages = distractingApps,
            nowMillis = baseNow + 5 * 60_000L,
            zoneId = zone
        )
        assertTrue(strike2.shouldFire)
        assertEquals(2, strike2.stage)
        assertFalse(strike2.stickyNotification)

        val prefsAfterS2 = prefs0.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(strike2.updatedState))

        // Passive ignore: user kept scrolling for +5m after Strike 2 -> NEVER fires Strike 3; stands down & cools off 45m
        val passiveStandDown = DistractionGuardEngine.evaluate(
            prefs = prefsAfterS2,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 14),
            distractingPackages = distractingApps,
            nowMillis = baseNow + 10 * 60_000L,
            zoneId = zone
        )
        assertFalse(passiveStandDown.shouldFire)
        assertTrue(passiveStandDown.shouldStandDownAndClear)
        assertTrue(passiveStandDown.updatedState.episodeStoodDown)
        assertEquals(1, passiveStandDown.updatedState.passiveIgnoreCount)
        assertEquals(
            baseNow + 10 * 60_000L + 45 * 60_000L,
            passiveStandDown.updatedState.backoffUntilMillis
        )
    }

    @Test
    fun `Track 1 swipe-away and dismiss exponential backoff scales 20m to 45m to 120m to 240m and resets on Focus`() {
        val prefs = UserPreferences(distractionDismissBackoffBaseMinutes = 20)

        val (json1, mins1) = DistractionGuardEngine.recordDismissOrSwipe(null, prefs, false, "norm-1", baseNow, zone)
        assertEquals(20, mins1)

        val (json2, mins2) = DistractionGuardEngine.recordDismissOrSwipe(json1, prefs, false, "norm-1", baseNow + 1_000L, zone)
        assertEquals(45, mins2)

        val (json3, mins3) = DistractionGuardEngine.recordDismissOrSwipe(json2, prefs, false, "norm-1", baseNow + 2_000L, zone)
        assertEquals(120, mins3)

        val (json4, mins4) = DistractionGuardEngine.recordDismissOrSwipe(json3, prefs, false, "norm-1", baseNow + 3_000L, zone)
        assertEquals(240, mins4)

        // Backoff blocks firing during cool-off
        val blocked = DistractionGuardEngine.evaluate(
            prefs = prefs.copy(distractionGuardStateJson = json4),
            activeTasks = listOf(normalTask()),
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 10),
            distractingPackages = distractingApps,
            nowMillis = baseNow + 60 * 60_000L,
            zoneId = zone
        )
        assertFalse(blocked.shouldFire)

        // Starting Focus resets backoff and passive ignore counters completely
        val resetJson = DistractionGuardEngine.recordFocusOrActionReset(json4, nowMillis = baseNow + 65 * 60_000L, zoneId = zone)
        val parsed = DistractionGuardEngine.parseState(resetJson, baseNow + 65 * 60_000L, zone)
        assertEquals(0, parsed.consecutiveDismissCount)
        assertEquals(0, parsed.passiveIgnoreCount)
        assertEquals(0L, parsed.backoffUntilMillis)
    }

    @Test
    fun `Track 1 enforces daily budget ceiling and Off-Duty 2h pause`() {
        val cappedState = DistractionGuardState(
            stateEpochDay = DistractionGuardEngine.currentEpochDay(baseNow, zone),
            dailyInterventionsSent = 4
        )
        val cappedPrefs = UserPreferences(
            distractionDailyBudgetCap = 4,
            distractionGuardStateJson = DistractionGuardEngine.encodeState(cappedState)
        )
        val budgetDecision = DistractionGuardEngine.evaluate(
            prefs = cappedPrefs,
            activeTasks = listOf(normalTask()),
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 10),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertFalse(budgetDecision.shouldFire)

        val offDutyPrefs = UserPreferences(
            distractionOffDutyUntilMillis = baseNow + 2 * 3_600_000L
        )
        val offDutyDecision = DistractionGuardEngine.evaluate(
            prefs = offDutyPrefs,
            activeTasks = listOf(normalTask()),
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 10),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertFalse(offDutyDecision.shouldFire)
    }

    @Test
    fun `Track 2 Duolingo Max intercepts immediately at 0m, climbs all 5 stages with sticky pin at Stage 3+, and bypasses Track 1 budget`() {
        // Even with Track 1 daily budget exhausted and Off-Duty set, Urgent & Important Duolingo Max still fires!
        val exhaustedTrack1 = DistractionGuardState(
            stateEpochDay = DistractionGuardEngine.currentEpochDay(baseNow, zone),
            dailyInterventionsSent = 4
        )
        var prefs = UserPreferences(
            distractionDailyBudgetCap = 4,
            distractionOffDutyUntilMillis = baseNow + 2 * 3_600_000L,
            duolingoMaxUrgentEnabled = true,
            distractionGuardStateJson = DistractionGuardEngine.encodeState(exhaustedTrack1)
        )
        val tasks = listOf(urgentTask())
        var now = baseNow

        // Stage 1: Immediate 0m intercept, not sticky yet
        val s1 = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 0),
            distractingPackages = distractingApps,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue(s1.shouldFire)
        assertEquals(DistractionTrack.DUOLINGO_MAX_URGENT, s1.track)
        assertEquals(1, s1.stage)
        assertFalse(s1.stickyNotification)
        prefs = prefs.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(s1.updatedState))

        // Stage 2 (+3m): Guilt-Trip, still not sticky
        now += 3 * 60_000L
        val s2 = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 3),
            distractingPackages = distractingApps,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue(s2.shouldFire)
        assertEquals(2, s2.stage)
        assertFalse(s2.stickyNotification)
        prefs = prefs.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(s2.updatedState))

        // Stage 3 (+5m): Dramatic Urgency -> STICKY PIN ON!
        now += 5 * 60_000L
        val s3 = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 8),
            distractingPackages = distractingApps,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue(s3.shouldFire)
        assertEquals(3, s3.stage)
        assertTrue(s3.stickyNotification)
        prefs = prefs.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(s3.updatedState))

        // Stage 4 (+8m): Deadpan Owl -> STICKY
        now += 8 * 60_000L
        val s4 = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 16),
            distractingPackages = distractingApps,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue(s4.shouldFire)
        assertEquals(4, s4.stage)
        assertTrue(s4.stickyNotification)
        prefs = prefs.copy(distractionGuardStateJson = DistractionGuardEngine.encodeState(s4.updatedState))

        // Stage 5 (+12m): Final Boss -> STICKY
        now += 12 * 60_000L
        val s5 = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 28),
            distractingPackages = distractingApps,
            nowMillis = now,
            zoneId = zone
        )
        assertTrue(s5.shouldFire)
        assertEquals(5, s5.stage)
        assertTrue(s5.stickyNotification)
        assertTrue(s5.title.contains("FINAL BOSS"))
    }

    @Test
    fun `Track 2 uses compressed snooze cap and respects conscious Mute This Task Today valve`() {
        val prefs = UserPreferences(duolingoMaxSnoozeCapMinutes = 30)

        val (j1, m1) = DistractionGuardEngine.recordDismissOrSwipe(null, prefs, true, "urg-1", baseNow, zone)
        assertEquals(10, m1)
        val (j2, m2) = DistractionGuardEngine.recordDismissOrSwipe(j1, prefs, true, "urg-1", baseNow + 1_000L, zone)
        assertEquals(20, m2)
        val (j3, m3) = DistractionGuardEngine.recordDismissOrSwipe(j2, prefs, true, "urg-1", baseNow + 2_000L, zone)
        assertEquals(30, m3)
        val (_, m4) = DistractionGuardEngine.recordDismissOrSwipe(j3, prefs, true, "urg-1", baseNow + 3_000L, zone)
        assertEquals(30, m4) // never exceeds cap

        // Snooze breather blocks Duolingo alert for 10m
        val snoozed = DistractionGuardEngine.evaluate(
            prefs = prefs.copy(distractionGuardStateJson = j1),
            activeTasks = listOf(urgentTask()),
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 5),
            distractingPackages = distractingApps,
            nowMillis = baseNow + 5 * 60_000L,
            zoneId = zone
        )
        assertFalse(snoozed.shouldFire)

        // Mute This Task Today stops Duolingo escalation for urg-1 completely
        val mutedJson = DistractionGuardEngine.recordMuteUrgentTaskToday(null, "urg-1", baseNow, zone)
        val afterMute = DistractionGuardEngine.evaluate(
            prefs = prefs.copy(distractionGuardStateJson = mutedJson),
            activeTasks = listOf(urgentTask()),
            signal = DistractionUsageSignal("com.instagram.android", continuousDwellMinutes = 1),
            distractingPackages = distractingApps,
            nowMillis = baseNow + 60_000L,
            zoneId = zone
        )
        // With urg-1 muted, it falls back to Track 1 normal dwell (not Duolingo Max)
        assertFalse(afterMute.shouldFire)
        assertEquals(DistractionTrack.NORMAL_ANTI_ANGER, afterMute.track)
    }

    @Test
    fun `active Focus session and DND suppress both Track 1 and Track 2 cleanly`() {
        val prefs = UserPreferences(duolingoMaxUrgentEnabled = true)
        val tasks = listOf(urgentTask())

        val duringFocus = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal(
                foregroundPackage = "com.instagram.android",
                continuousDwellMinutes = 10,
                isFocusSessionActive = true
            ),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertFalse(duringFocus.shouldFire)

        val duringDnd = DistractionGuardEngine.evaluate(
            prefs = prefs,
            activeTasks = tasks,
            signal = DistractionUsageSignal(
                foregroundPackage = "com.instagram.android",
                continuousDwellMinutes = 10,
                isDndActive = true
            ),
            distractingPackages = distractingApps,
            nowMillis = baseNow,
            zoneId = zone
        )
        assertFalse(duringDnd.shouldFire)
    }

    @Test
    fun `status summary reports ARMED, NEEDS USAGE ACCESS, OFF-DUTY, COOL-OFF, and BUDGET REACHED accurately`() {
        val basePrefs = UserPreferences(distractionGuardEnabled = true, distractionDailyBudgetCap = 4)

        assertEquals(
            "NEEDS USAGE ACCESS",
            DistractionGuardEngine.buildStatusSummary(basePrefs, hasUsageAccess = false, nowMillis = baseNow, zoneId = zone).badge
        )
        assertEquals(
            "ARMED",
            DistractionGuardEngine.buildStatusSummary(basePrefs, hasUsageAccess = true, nowMillis = baseNow, zoneId = zone).badge
        )

        val offDuty = basePrefs.copy(distractionOffDutyUntilMillis = baseNow + 90 * 60_000L)
        assertTrue(
            DistractionGuardEngine.buildStatusSummary(offDuty, hasUsageAccess = true, nowMillis = baseNow, zoneId = zone)
                .badge.startsWith("OFF-DUTY")
        )

        val (backoffJson, _) = DistractionGuardEngine.recordDismissOrSwipe(null, basePrefs, false, "n1", baseNow, zone)
        assertTrue(
            DistractionGuardEngine.buildStatusSummary(
                basePrefs.copy(distractionGuardStateJson = backoffJson),
                hasUsageAccess = true,
                nowMillis = baseNow + 60_000L,
                zoneId = zone
            ).badge.startsWith("COOL-OFF")
        )

        val cappedJson = DistractionGuardEngine.encodeState(
            DistractionGuardState(
                stateEpochDay = DistractionGuardEngine.currentEpochDay(baseNow, zone),
                dailyInterventionsSent = 4
            )
        )
        assertEquals(
            "BUDGET REACHED",
            DistractionGuardEngine.buildStatusSummary(
                basePrefs.copy(distractionGuardStateJson = cappedJson),
                hasUsageAccess = true,
                nowMillis = baseNow,
                zoneId = zone
            ).badge
        )
    }
}
