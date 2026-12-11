package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class PopupIntelligenceEngineTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun epochMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `overdue Frog task escalates to Tier 3 modal takeover and sticky notification`() {
        val now = epochMillis(2026, 6, 15, 14, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key,
            popupModalTakeoverEnabled = true,
            popupStickyCriticalNotificationsEnabled = true
        )

        val assessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_1",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -45L,
            isFrog = true,
            priority = Priority.HIGH
        )

        assertTrue("Expected score >= 75, got ${assessment.score}", assessment.score >= 75)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, assessment.tier)
        assertTrue(assessment.stickyNotification)
        assertTrue(assessment.escalatedSoundAndHaptics)
        assertEquals(10, assessment.suggestedSnoozeMinutes)
    }

    @Test
    fun `disabling modal takeover caps Tier 3 down to elevated banner`() {
        val now = epochMillis(2026, 6, 15, 14, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.RELENTLESS.key,
            popupModalTakeoverEnabled = false,
            popupStickyCriticalNotificationsEnabled = true
        )

        val assessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_2",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -90L,
            isFrog = true
        )

        assertEquals(PopupEscalationTier.ELEVATED_BANNER, assessment.tier)
        assertTrue(assessment.stickyNotification)
    }

    @Test
    fun `repeated ignores escalate low-stakes check-in through tiers and compress snooze`() {
        val now = epochMillis(2026, 6, 15, 10, 0)
        val prefs = UserPreferences(popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key)

        val attempt0 = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.CHECK_IN,
            itemId = "BREAKFAST",
            nowMillis = now,
            zoneId = zone,
            explicitRetryCount = 0
        )
        val attempt1 = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.CHECK_IN,
            itemId = "BREAKFAST",
            nowMillis = now,
            zoneId = zone,
            explicitRetryCount = 1
        )
        val attempt3 = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.CHECK_IN,
            itemId = "BREAKFAST",
            nowMillis = now,
            zoneId = zone,
            explicitRetryCount = 3
        )

        assertEquals(PopupEscalationTier.INLINE_CARD, attempt0.tier)
        assertEquals(PopupEscalationTier.ELEVATED_BANNER, attempt1.tier)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, attempt3.tier)
        assertTrue(attempt0.suggestedSnoozeMinutes > attempt1.suggestedSnoozeMinutes)
        assertTrue(attempt1.suggestedSnoozeMinutes > attempt3.suggestedSnoozeMinutes)
    }

    @Test
    fun `tier 3 bypasses global cooldown while tier 2 uses compressed cooldown`() {
        val now = epochMillis(2026, 6, 15, 11, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key,
            lastCheckInPromptAtMillis = now - 5 * 60_000L // 5m ago
        )

        assertFalse(
            PopupIntelligenceEngine.isGlobalCooldownBlocking(
                prefs = prefs,
                nowMillis = now,
                tier = PopupEscalationTier.MODAL_TAKEOVER
            )
        )
        assertFalse(
            PopupIntelligenceEngine.isGlobalCooldownBlocking(
                prefs = prefs,
                nowMillis = now,
                tier = PopupEscalationTier.ELEVATED_BANNER
            )
        )
        assertTrue(
            PopupIntelligenceEngine.isGlobalCooldownBlocking(
                prefs = prefs,
                nowMillis = now,
                tier = PopupEscalationTier.INLINE_CARD
            )
        )
    }

    @Test
    fun `habit tracker suppresses chronic dismiss noise hour for wellness but never for deadlines`() {
        val now = epochMillis(2026, 6, 15, 16, 0)
        var json = "{}"
        repeat(5) { idx ->
            json = PopupHabitTracker.recordInteraction(
                existingJson = json,
                category = PopupCategory.WELLNESS_ENERGY,
                itemId = "nudge_$idx",
                outcome = PopupInteractionOutcome.DISMISSED,
                nowMillis = now,
                zoneId = zone
            )
            json = PopupHabitTracker.recordInteraction(
                existingJson = json,
                category = PopupCategory.TASK_DEADLINE,
                itemId = "task_$idx",
                outcome = PopupInteractionOutcome.DISMISSED,
                nowMillis = now,
                zoneId = zone
            )
        }

        val prefs = UserPreferences(
            popupHabitLearningEnabled = true,
            popupHabitTelemetryJson = json
        )

        val wellnessAssessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.WELLNESS_ENERGY,
            itemId = "fresh_nudge",
            nowMillis = now,
            zoneId = zone
        )
        val deadlineAssessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "fresh_task",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = 10L
        )

        assertTrue(wellnessAssessment.suppressedForQuietNoiseHour)
        assertFalse(deadlineAssessment.suppressedForQuietNoiseHour)
        assertTrue(PopupHabitTracker.buildInsightSummary(json, now).contains("action rate"))
    }

    @Test
    fun `deferred queue deduplicates, sorts by urgency, prunes stale items, and removes cleanly`() {
        val now = epochMillis(2026, 6, 15, 15, 0)
        var json = "[]"
        json = DeferredPopupQueueCodec.enqueue(
            json,
            DeferredPopupAlert(
                category = PopupCategory.WELLNESS_ENERGY,
                itemId = "hydrate",
                title = "Hydrate",
                message = "Drink water",
                urgencyScore = 45
            ),
            nowMillis = now
        )
        json = DeferredPopupQueueCodec.enqueue(
            json,
            DeferredPopupAlert(
                category = PopupCategory.TASK_DEADLINE,
                itemId = "task_urgent",
                title = "Ship Release",
                message = "Overdue",
                urgencyScore = 92
            ),
            nowMillis = now
        )
        // Re-enqueue same dedup key with higher urgency
        json = DeferredPopupQueueCodec.enqueue(
            json,
            DeferredPopupAlert(
                category = PopupCategory.WELLNESS_ENERGY,
                itemId = "hydrate",
                title = "Hydrate Now",
                message = "Low energy",
                urgencyScore = 60
            ),
            nowMillis = now
        )

        val parsed = DeferredPopupQueueCodec.parse(json, nowMillis = now)
        assertEquals(2, parsed.size)
        assertEquals("task_urgent", parsed.first().itemId)
        assertEquals(92, parsed.first().urgencyScore)
        assertEquals(60, parsed.last().urgencyScore)

        // Removal by dedup key
        val afterRemove = DeferredPopupQueueCodec.removeByDedupKey(json, parsed.first().dedupKey, nowMillis = now)
        assertEquals(1, DeferredPopupQueueCodec.parse(afterRemove, nowMillis = now).size)

        // TTL expiry after 7 hours
        assertTrue(DeferredPopupQueueCodec.parse(json, nowMillis = now + 7 * 3_600_000L).isEmpty())
    }

    @Test
    fun `evaluateUrgentTaskPopup protects active Focus and surfaces overdue or avoided tasks when idle`() {
        val now = epochMillis(2026, 6, 15, 15, 0)
        val dayStart = epochMillis(2026, 6, 15, 0, 0)
        val overdueTask = TaskEntity(
            id = "task_overdue",
            title = "Submit Q2 Filing",
            status = TaskStatus.ACTIVE,
            isFrog = true,
            priority = Priority.HIGH,
            deadlineDate = dayStart,
            deadlineTime = epochMillis(2026, 6, 15, 14, 0) // 1h overdue
        )
        val prefs = UserPreferences(
            onboardingCompletedAtMillis = now - 5 * 86_400_000L,
            totalTasksCompleted = 5
        )

        // Suppressed during active Focus
        val duringFocus = PopupIntelligenceEngine.evaluateUrgentTaskPopup(
            prefs = prefs,
            activeTasks = listOf(overdueTask),
            completedTasks = emptyList(),
            nowMillis = now,
            isFocusSessionActive = true,
            usableEnergy = 70,
            zoneId = zone
        )
        assertNull(duringFocus)

        // Fires immediately when idle
        val whenIdle = PopupIntelligenceEngine.evaluateUrgentTaskPopup(
            prefs = prefs,
            activeTasks = listOf(overdueTask),
            completedTasks = emptyList(),
            nowMillis = now,
            isFocusSessionActive = false,
            usableEnergy = 70,
            zoneId = zone
        )
        assertNotNull(whenIdle)
        assertEquals(UrgentTaskPopupReason.OVERDUE_TASK, whenIdle?.reason)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, whenIdle?.assessment?.tier)

        // Respects active snooze window
        val snoozedJson = PopupHabitTracker.recordInteraction(
            existingJson = "{}",
            category = PopupCategory.TASK_DEADLINE,
            itemId = overdueTask.id,
            outcome = PopupInteractionOutcome.SNOOZED,
            nowMillis = now,
            zoneId = zone,
            snoozeUntilMillis = now + 10 * 60_000L
        )
        val whileSnoozed = PopupIntelligenceEngine.evaluateUrgentTaskPopup(
            prefs = prefs.copy(popupHabitTelemetryJson = snoozedJson),
            activeTasks = listOf(overdueTask),
            completedTasks = emptyList(),
            nowMillis = now + 2 * 60_000L,
            isFocusSessionActive = false,
            usableEnergy = 70,
            zoneId = zone
        )
        assertNull(whileSnoozed)
    }

    @Test
    fun `high burnout rest check-in escalates urgency with low energy and crash phase`() {
        val now = epochMillis(2026, 6, 15, 16, 30)
        val prefs = UserPreferences(popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key)

        val assessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.BURNOUT_REST,
            itemId = "burnout_1",
            nowMillis = now,
            zoneId = zone,
            usableEnergy = 24,
            energyPhase = EnergyPhase.CRASH,
            burnoutRiskLevel = BurnoutRiskLevel.HIGH,
            unbrokenLoadMinutes = 115
        )

        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, assessment.tier)
        assertTrue(assessment.stickyNotification)
    }

    @Test
    fun `stale alert does not decay at or below threshold and drops linearly past threshold`() {
        val now = epochMillis(2026, 6, 15, 16, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key,
            popupStaleDecayEnabled = true,
            popupStaleThresholdMinutes = 90,
            popupStaleDecayRatePerHour = 20,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.DROP_TO_INLINE.key,
            popupStaleDecayExemptCritical = false
        )

        val atThreshold = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_thresh",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -90L,
            isFrog = true,
            priority = Priority.HIGH,
            alertAgeMinutes = 90L
        )
        assertFalse(atThreshold.isStaleDecayed)
        assertEquals(0, atThreshold.staleDecayPoints)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, atThreshold.tier)
        assertTrue(atThreshold.stickyNotification)

        // 4 hours past threshold (330m total): 4 * 20 = 80 pts penalty -> drops to Inline Card floor
        val veryStale = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_stale",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -330L,
            isFrog = true,
            priority = Priority.HIGH,
            alertAgeMinutes = 330L
        )
        assertTrue(veryStale.isStaleDecayed)
        assertTrue(veryStale.staleDecayPoints >= 60)
        assertEquals(PopupEscalationTier.INLINE_CARD, veryStale.tier)
        assertFalse(veryStale.stickyNotification)
        assertEquals(30, veryStale.suggestedSnoozeMinutes)
        assertTrue(veryStale.primaryReasonTag.startsWith("Stale · -"))
    }

    @Test
    fun `DROP_TO_BANNER floor policy demotes modal takeover to banner without promoting low-urgency cards`() {
        val now = epochMillis(2026, 6, 15, 17, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key,
            popupStaleDecayEnabled = true,
            popupStaleThresholdMinutes = 60,
            popupStaleDecayRatePerHour = 30,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.DROP_TO_BANNER.key,
            popupStaleDecayExemptCritical = false
        )

        val staleCritical = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_banner_floor",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -240L,
            isFrog = true,
            priority = Priority.HIGH,
            alertAgeMinutes = 240L
        )
        assertEquals(PopupEscalationTier.ELEVATED_BANNER, staleCritical.tier)
        assertEquals(PopupAggressivenessMode.ASSERTIVE.tier2Threshold, staleCritical.score)
        assertFalse(staleCritical.stickyNotification)
        assertFalse(staleCritical.isStaleExpired)

        // Low-urgency check-in (base 30) must NEVER be promoted upward to tier2Threshold (45)
        val staleLowUrgency = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.CHECK_IN,
            itemId = "MORNING_CHECKIN",
            nowMillis = now,
            zoneId = zone,
            alertAgeMinutes = 240L
        )
        assertTrue("Low urgency score should not rise, got ${staleLowUrgency.score}", staleLowUrgency.score <= 30)
        assertEquals(PopupEscalationTier.INLINE_CARD, staleLowUrgency.tier)
    }

    @Test
    fun `AUTO_EXPIRE policy silences stale alerts in assessUrgency, evaluateUrgentTaskPopup, and deferred queue`() {
        val now = epochMillis(2026, 6, 15, 18, 0)
        val dayStart = epochMillis(2026, 6, 15, 0, 0)
        val prefs = UserPreferences(
            popupAggressivenessMode = PopupAggressivenessMode.ASSERTIVE.key,
            popupStaleDecayEnabled = true,
            popupStaleThresholdMinutes = 60,
            popupStaleDecayRatePerHour = 40,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.AUTO_EXPIRE.key,
            popupStaleDecayExemptCritical = false,
            onboardingCompletedAtMillis = now - 5 * 86_400_000L,
            totalTasksCompleted = 5
        )

        val expiredAssessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.WELLNESS_ENERGY,
            itemId = "old_nudge",
            nowMillis = now,
            zoneId = zone,
            alertAgeMinutes = 180L
        )
        assertTrue(expiredAssessment.isStaleExpired)
        assertEquals(0, expiredAssessment.score)
        assertFalse(expiredAssessment.stickyNotification)

        // Overdue task 5h old should auto-expire out of evaluateUrgentTaskPopup
        val staleOverdueTask = TaskEntity(
            id = "task_expired",
            title = "Very Old Deadline",
            status = TaskStatus.ACTIVE,
            isFrog = true,
            priority = Priority.HIGH,
            deadlineDate = dayStart,
            deadlineTime = epochMillis(2026, 6, 15, 13, 0) // 5h overdue
        )
        val proposal = PopupIntelligenceEngine.evaluateUrgentTaskPopup(
            prefs = prefs,
            activeTasks = listOf(staleOverdueTask),
            completedTasks = emptyList(),
            nowMillis = now,
            isFocusSessionActive = false,
            zoneId = zone
        )
        assertNull(proposal)

        // Deferred Focus queue prunes expired alert while keeping fresh one
        val oldTime = now - 4 * 3_600_000L // 4h old
        val freshTime = now - 20 * 60_000L // 20m old
        var queueJson = DeferredPopupQueueCodec.enqueue(
            "[]",
            DeferredPopupAlert(
                category = PopupCategory.WELLNESS_ENERGY,
                itemId = "stale_item",
                title = "Old Hydration",
                message = "Drink water",
                urgencyScore = 65
            ),
            nowMillis = oldTime
        )
        queueJson = DeferredPopupQueueCodec.enqueue(
            queueJson,
            DeferredPopupAlert(
                category = PopupCategory.TASK_DEADLINE,
                itemId = "fresh_item",
                title = "Fresh Deadline",
                message = "Due soon",
                urgencyScore = 80
            ),
            nowMillis = freshTime
        )

        val decayedQueue = DeferredPopupQueueCodec.parseWithDecay(queueJson, prefs, nowMillis = now)
        assertEquals(1, decayedQueue.size)
        assertEquals("fresh_item", decayedQueue.first().itemId)
        assertEquals(80, decayedQueue.first().urgencyScore)
    }

    @Test
    fun `disabling stale decay or exempting critical alerts preserves full priority`() {
        val now = epochMillis(2026, 6, 15, 19, 0)
        val disabledPrefs = UserPreferences(
            popupStaleDecayEnabled = false,
            popupStaleThresholdMinutes = 30,
            popupStaleDecayRatePerHour = 40,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.AUTO_EXPIRE.key
        )
        val noDecay = PopupIntelligenceEngine.assessUrgency(
            prefs = disabledPrefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_nodecay",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -300L,
            isFrog = true,
            alertAgeMinutes = 300L
        )
        assertFalse(noDecay.isStaleDecayed)
        assertFalse(noDecay.isStaleExpired)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, noDecay.tier)

        val exemptPrefs = UserPreferences(
            popupStaleDecayEnabled = true,
            popupStaleThresholdMinutes = 30,
            popupStaleDecayRatePerHour = 40,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.AUTO_EXPIRE.key,
            popupStaleDecayExemptCritical = true
        )
        val exemptDeadline = PopupIntelligenceEngine.assessUrgency(
            prefs = exemptPrefs,
            category = PopupCategory.TASK_DEADLINE,
            itemId = "task_exempt",
            nowMillis = now,
            zoneId = zone,
            minutesUntilDeadline = -240L,
            isFrog = true,
            alertAgeMinutes = 240L
        )
        val nonExemptCheckIn = PopupIntelligenceEngine.assessUrgency(
            prefs = exemptPrefs,
            category = PopupCategory.CHECK_IN,
            itemId = "LUNCH",
            nowMillis = now,
            zoneId = zone,
            alertAgeMinutes = 240L
        )
        assertFalse(exemptDeadline.isStaleDecayed)
        assertFalse(exemptDeadline.isStaleExpired)
        assertEquals(PopupEscalationTier.MODAL_TAKEOVER, exemptDeadline.tier)
        assertTrue(nonExemptCheckIn.isStaleExpired)
    }

    @Test
    fun `habit tracker tracks dailyItemFirstSeen for automatic stale decay and clears on ACTED`() {
        val firstSeenAt = epochMillis(2026, 6, 15, 10, 0)
        val threeHoursLater = epochMillis(2026, 6, 15, 13, 0)

        val afterSnoozeJson = PopupHabitTracker.recordInteraction(
            existingJson = "{}",
            category = PopupCategory.CHECK_IN,
            itemId = "HYDRATION",
            outcome = PopupInteractionOutcome.SNOOZED,
            nowMillis = firstSeenAt,
            zoneId = zone,
            snoozeUntilMillis = firstSeenAt + 15 * 60_000L
        )

        val prefs = UserPreferences(
            popupStaleDecayEnabled = true,
            popupStaleThresholdMinutes = 60,
            popupStaleDecayRatePerHour = 20,
            popupStaleFloorPolicy = PopupStaleFloorPolicy.DROP_TO_INLINE.key,
            popupHabitTelemetryJson = afterSnoozeJson
        )

        // Without passing explicit alertAgeMinutes, engine infers 180m age from dailyItemFirstSeen
        val assessment = PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = PopupCategory.CHECK_IN,
            itemId = "HYDRATION",
            nowMillis = threeHoursLater,
            zoneId = zone
        )
        assertTrue(assessment.isStaleDecayed)
        assertTrue(assessment.staleDecayPoints > 0)
        assertEquals(PopupEscalationTier.INLINE_CARD, assessment.tier)

        // Acting on the item clears firstSeen and retry state
        val afterActedJson = PopupHabitTracker.recordInteraction(
            existingJson = afterSnoozeJson,
            category = PopupCategory.CHECK_IN,
            itemId = "HYDRATION",
            outcome = PopupInteractionOutcome.ACTED,
            nowMillis = threeHoursLater,
            zoneId = zone
        )
        val epochDay = LocalDateTime.of(2026, 6, 15, 13, 0).toLocalDate().toEpochDay()
        val parsedProfile = PopupHabitTracker.parse(afterActedJson, epochDay)
        val key = PopupHabitTracker.itemKey(PopupCategory.CHECK_IN, "HYDRATION")
        assertNull(parsedProfile.dailyItemFirstSeen[key])
        assertNull(parsedProfile.dailyItemRetries[key])
    }

    @Test
    fun `previewDecayTrajectory reflects enabled state and floor policies`() {
        val offPreview = PopupIntelligenceEngine.previewDecayTrajectory(
            UserPreferences(popupStaleDecayEnabled = false)
        )
        assertTrue(offPreview.contains("Stale decay off"))

        val inlinePreview = PopupIntelligenceEngine.previewDecayTrajectory(
            UserPreferences(
                popupStaleDecayEnabled = true,
                popupStaleThresholdMinutes = 90,
                popupStaleDecayRatePerHour = 15,
                popupStaleFloorPolicy = PopupStaleFloorPolicy.DROP_TO_INLINE.key
            )
        )
        assertTrue(inlinePreview.contains("Inline Card"))
        assertTrue(inlinePreview.contains("2h 30m"))

        val expirePreview = PopupIntelligenceEngine.previewDecayTrajectory(
            UserPreferences(
                popupStaleDecayEnabled = true,
                popupStaleThresholdMinutes = 60,
                popupStaleDecayRatePerHour = 25,
                popupStaleFloorPolicy = PopupStaleFloorPolicy.AUTO_EXPIRE.key
            )
        )
        assertTrue(expirePreview.contains("auto-expires"))
    }
}
