package com.neuroflow.app.data.sleep

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.usage.RawUsageEvent
import com.neuroflow.app.domain.assistant.CheckInConfigEntry
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.ProactiveCheckInCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class OvernightSleepDetectorTest {

    private val zone = ZoneId.of("UTC")
    private val morningDate = LocalDate.of(2026, 12, 11)
    private val prevEveningDate = morningDate.minusDays(1)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = morningDate): Long =
        date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private fun usageSpan(
        pkg: String,
        startHour: Int,
        startMin: Int,
        startDate: LocalDate,
        endHour: Int,
        endMin: Int,
        endDate: LocalDate = startDate
    ): List<RawUsageEvent> = listOf(
        RawUsageEvent(
            packageName = pkg,
            timestampMillis = at(startHour, startMin, startDate),
            isForeground = true,
            isBackgroundOrStop = false,
            className = "MainActivity"
        ),
        RawUsageEvent(
            packageName = "android",
            timestampMillis = at(endHour, endMin, endDate),
            isForeground = false,
            isBackgroundOrStop = true,
            isGlobalScreenOff = true
        )
    )

    @Test
    fun `late night phone usage until 1_40 AM shifts detected bedtime instead of asking 11 PM`() {
        val events = buildList {
            // Evening usage + scrolling past midnight until 1:40 AM
            addAll(usageSpan("com.instagram.android", 22, 30, prevEveningDate, 23, 50, prevEveningDate))
            addAll(usageSpan("com.google.android.youtube", 0, 5, morningDate, 1, 40, morningDate))
            // First morning unlock at 8:15 AM
            addAll(usageSpan("com.whatsapp", 8, 15, morningDate, 8, 25, morningDate))
        }

        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = events,
            targetWakeDate = morningDate,
            nowMillis = at(9, 0, morningDate),
            zoneId = zone
        )

        assertNotNull(detected)
        assertEquals(1, detected!!.bedtimeHour(zone))
        assertEquals(40, detected.bedtimeMinute(zone))
        assertEquals(8, detected.wakeHour(zone))
        assertEquals(15, detected.wakeMinute(zone))
        assertEquals(395, detected.durationMinutes)
        assertEquals(0, detected.ignoredBriefChecksCount)
        assertEquals(SleepDetectionConfidence.HIGH, detected.confidence)
        assertTrue(detected.evidenceSummary.contains("1:40 AM"))
    }

    @Test
    fun `brief under-5-min midnight phone check is ignored and preserves full sleep span`() {
        val events = buildList {
            // Last active at 11:30 PM
            addAll(usageSpan("com.reddit.frontpage", 22, 45, prevEveningDate, 23, 30, prevEveningDate))
            // Quick 2-minute clock/message check at 3:15 AM (flanked by >45m quiet on both sides)
            addAll(usageSpan("com.android.deskclock", 3, 15, morningDate, 3, 17, morningDate))
            // Morning wake at 7:20 AM
            addAll(usageSpan("com.whatsapp", 7, 20, morningDate, 7, 30, morningDate))
        }

        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = events,
            targetWakeDate = morningDate,
            nowMillis = at(8, 0, morningDate),
            zoneId = zone
        )

        assertNotNull(detected)
        assertEquals(23, detected!!.bedtimeHour(zone))
        assertEquals(30, detected.bedtimeMinute(zone))
        assertEquals(7, detected.wakeHour(zone))
        assertEquals(20, detected.wakeMinute(zone))
        assertEquals(1, detected.ignoredBriefChecksCount)
        assertTrue(detected.evidencePill.contains("1 BRIEF CHECK IGNORED"))
    }

    @Test
    fun `sustained 20-minute nocturnal awakening is not ignored and picks main quiet gap`() {
        val events = buildList {
            // Slept 11:00 PM -> 2:00 AM (3h)
            addAll(usageSpan("com.whatsapp", 22, 30, prevEveningDate, 23, 0, prevEveningDate))
            // Sustained 20-minute phone session 2:00 AM -> 2:20 AM (must NOT be ignored)
            addAll(usageSpan("com.google.android.youtube", 2, 0, morningDate, 2, 20, morningDate))
            // Longer sleep stretch 2:20 AM -> 8:00 AM (5h40m)
            addAll(usageSpan("com.whatsapp", 8, 0, morningDate, 8, 10, morningDate))
        }

        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = events,
            targetWakeDate = morningDate,
            nowMillis = at(8, 30, morningDate),
            zoneId = zone
        )

        assertNotNull(detected)
        assertEquals(0, detected!!.ignoredBriefChecksCount)
        assertEquals(2, detected.bedtimeHour(zone))
        assertEquals(20, detected.bedtimeMinute(zone))
        assertEquals(8, detected.wakeHour(zone))
        assertEquals(0, detected.wakeMinute(zone))
    }

    @Test
    fun `trailing quiet gap detects sleep when user just unlocked phone and opened app in morning`() {
        val events = buildList {
            // Last phone usage ended at 12:45 AM; user opens NeuroFlow right at 8:00 AM
            addAll(usageSpan("com.instagram.android", 23, 30, prevEveningDate, 0, 45, morningDate))
        }

        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = events,
            targetWakeDate = morningDate,
            nowMillis = at(8, 0, morningDate),
            zoneId = zone
        )

        assertNotNull(detected)
        assertEquals(0, detected!!.bedtimeHour(zone))
        assertEquals(45, detected.bedtimeMinute(zone))
        assertEquals(8, detected.wakeHour(zone))
        assertEquals(0, detected.wakeMinute(zone))
        assertEquals(SleepDetectionConfidence.MEDIUM, detected.confidence)
    }

    @Test
    fun `empty usage events returns null for graceful default fallback`() {
        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = emptyList(),
            targetWakeDate = morningDate,
            nowMillis = at(8, 30, morningDate),
            zoneId = zone
        )
        assertNull(detected)
    }

    @Test
    fun `schedule shift proposal triggers after 3 shifted nights across midnight and respects cooldown`() {
        val prefs = UserPreferences(
            sleepHour = 23,
            wakeUpHour = 7,
            usageSmartSleepEnabled = true,
            sleepScheduleShiftDismissedUntilMillis = 0L
        )
        val now = at(9, 0, morningDate)

        // 3 consecutive nights averaging ~1:00 AM -> ~8:15 AM (shifted >= 45m from 11 PM -> 7 AM)
        val shiftedLogs = listOf(
            SleepLogEntity(
                id = "n1",
                startAt = at(0, 50, morningDate.minusDays(2)),
                endAt = at(8, 10, morningDate.minusDays(2)),
                durationMinutes = 440,
                source = OvernightSleepDetector.SOURCE_AUTO_USAGE_ESTIMATE
            ),
            SleepLogEntity(
                id = "n2",
                startAt = at(1, 10, morningDate.minusDays(1)),
                endAt = at(8, 20, morningDate.minusDays(1)),
                durationMinutes = 430,
                source = "MANUAL"
            ),
            SleepLogEntity(
                id = "n3",
                startAt = at(1, 0, morningDate),
                endAt = at(8, 15, morningDate),
                durationMinutes = 435,
                source = OvernightSleepDetector.SOURCE_AUTO_USAGE_ESTIMATE
            )
        )

        val proposal = OvernightSleepDetector.evaluateScheduleShiftProposal(
            sleepLogs = shiftedLogs,
            prefs = prefs,
            nowMillis = now,
            zoneId = zone
        )
        assertNotNull(proposal)
        assertEquals(1, proposal!!.suggestedSleepHour)
        assertEquals(8, proposal.suggestedWakeHour)
        assertEquals(3, proposal.shiftedNightCount)

        // Fewer than 3 nights should NOT propose a shift
        assertNull(
            OvernightSleepDetector.evaluateScheduleShiftProposal(
                sleepLogs = shiftedLogs.take(2),
                prefs = prefs,
                nowMillis = now,
                zoneId = zone
            )
        )

        // Blind AUTO_DEFAULT logs should NEVER trigger a schedule shift
        val autoDefaultOnly = shiftedLogs.map { it.copy(source = OvernightSleepDetector.SOURCE_AUTO_DEFAULT) }
        assertNull(
            OvernightSleepDetector.evaluateScheduleShiftProposal(
                sleepLogs = autoDefaultOnly,
                prefs = prefs,
                nowMillis = now,
                zoneId = zone
            )
        )

        // Dismiss cooldown suppresses proposal for 7 days
        val dismissedPrefs = prefs.copy(
            sleepScheduleShiftDismissedUntilMillis = now + OvernightSleepDetector.SCHEDULE_SHIFT_DISMISS_COOLDOWN_MILLIS
        )
        assertNull(
            OvernightSleepDetector.evaluateScheduleShiftProposal(
                sleepLogs = shiftedLogs,
                prefs = dismissedPrefs,
                nowMillis = now,
                zoneId = zone
            )
        )

        // Feature toggle disabled suppresses proposal
        assertNull(
            OvernightSleepDetector.evaluateScheduleShiftProposal(
                sleepLogs = shiftedLogs,
                prefs = prefs.copy(usageSmartSleepEnabled = false),
                nowMillis = now,
                zoneId = zone
            )
        )
    }

    @Test
    fun `proactive check-in opens sleep recap post-detected wake and invites confirming auto usage estimate`() {
        val prefs = UserPreferences(
            sleepHour = 23,
            wakeUpHour = 7,
            usageSmartSleepEnabled = true,
            checkInsMasterEnabled = true,
            firstAppOpenMillis = at(8, 0, morningDate.minusDays(3))
        )
        val detected = DetectedOvernightSleep(
            detectedBedtimeMillis = at(1, 30, morningDate),
            detectedWakeMillis = at(8, 10, morningDate),
            rawLastEveningActivityMillis = at(1, 30, morningDate),
            rawFirstMorningActivityMillis = at(8, 10, morningDate),
            durationMinutes = 400,
            ignoredBriefChecksCount = 0,
            confidence = SleepDetectionConfidence.HIGH,
            evidencePill = "PHONE DETECTED · HIGH CONFIDENCE",
            evidenceSummary = "Detected from phone rest · Last active 1:30 AM"
        )
        val sleepConfig = CheckInConfigEntry(type = CheckInLogType.SLEEP_RECAP)

        // Effective window aligns to detected wake (8:10 AM = 490 min)
        val (startMin, endMin) = ProactiveCheckInCoordinator.resolveEffectiveWindow(
            cfg = sleepConfig,
            prefs = prefs,
            detectedOvernightSleep = detected,
            zoneId = zone
        )
        assertEquals(490, startMin)
        assertTrue(endMin >= startMin + 120)

        // Even when an AUTO_USAGE_ESTIMATE row already exists in Room, popup still invites 1-tap confirmation
        val autoEstimateLog = SleepLogEntity(
            id = "auto_est",
            startAt = detected.detectedBedtimeMillis,
            endAt = detected.detectedWakeMillis,
            durationMinutes = 400,
            source = OvernightSleepDetector.SOURCE_AUTO_USAGE_ESTIMATE
        )
        val proposalWhileUnconfirmed = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = at(8, 25, morningDate),
            isFocusSessionActive = false,
            sleepLogs = listOf(autoEstimateLog),
            zoneId = zone,
            detectedOvernightSleep = detected
        )
        assertNotNull(proposalWhileUnconfirmed)
        assertEquals(CheckInLogType.SLEEP_RECAP, proposalWhileUnconfirmed!!.config.type)
        assertEquals(detected.evidenceSummary, proposalWhileUnconfirmed.reasonSubtitle)

        // Once user confirms (MANUAL), popup stops appearing for SLEEP_RECAP
        val confirmedLog = autoEstimateLog.copy(id = "manual_1", source = "MANUAL")
        val proposalAfterConfirm = ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
            prefs = prefs,
            nowMillis = at(8, 25, morningDate),
            isFocusSessionActive = false,
            sleepLogs = listOf(confirmedLog),
            zoneId = zone,
            detectedOvernightSleep = detected
        )
        assertTrue(proposalAfterConfirm == null || proposalAfterConfirm.config.type != CheckInLogType.SLEEP_RECAP)
    }
}
