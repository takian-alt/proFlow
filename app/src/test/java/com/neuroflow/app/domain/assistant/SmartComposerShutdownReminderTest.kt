package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.ReminderAlertSpec
import com.neuroflow.app.data.local.entity.ReminderCategory
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.formatCountdown
import com.neuroflow.app.data.local.entity.formatDisplayLabel
import com.neuroflow.app.data.local.entity.parsedAlertOffsets
import com.neuroflow.app.data.local.entity.parsedAlertSpecs
import com.neuroflow.app.data.local.entity.serializeAlertSpecs
import com.neuroflow.app.domain.inference.TaskInferenceEngine
import com.neuroflow.app.domain.model.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SmartComposerShutdownReminderTest {

    private val zone = ZoneId.of("UTC")

    @Test
    fun `task inference parses recurrence, month-day, bare weekday stripping, auto tags, and summary`() {
        val dailyResult = TaskInferenceEngine.inferFromInput("Review flashcards 30m daily", zoneId = zone)
        assertEquals(Recurrence.DAILY, dailyResult.recurrence)
        assertTrue(dailyResult.isRecurrenceExplicit)
        assertEquals(30, dailyResult.durationMinutes)
        assertEquals("Review flashcards", dailyResult.sanitizedTitle)
        assertTrue(dailyResult.inferenceSummary.isNotBlank())

        val customRepeat = TaskInferenceEngine.inferFromInput("Water plants every 3 days", zoneId = zone)
        assertEquals(Recurrence.CUSTOM, customRepeat.recurrence)
        assertEquals(3, customRepeat.recurrenceIntervalDays)
        assertEquals("Water plants", customRepeat.sanitizedTitle)

        val bareWeekday = TaskInferenceEngine.inferFromInput("Call Alex Friday", zoneId = zone)
        assertEquals("Call Alex", bareWeekday.sanitizedTitle)
        assertNotNull(bareWeekday.scheduledDate)

        val codingTask = TaskInferenceEngine.inferFromInput("Debug auth crash 45m", zoneId = zone)
        assertTrue("coding" in codingTask.suggestedContextTags)
        assertTrue(codingTask.energyReason.isNotBlank())
    }

    @Test
    fun `reminder inference detects exam category, date, time, and clean title`() {
        val inferred = TaskInferenceEngine.inferReminderFromInput(
            rawInput = "Physics Final Exam May 14 9am",
            zoneId = zone
        )
        assertEquals(ReminderCategory.EXAM, inferred.category)
        assertEquals("Physics Final Exam", inferred.cleanTitle)
        assertNotNull(inferred.eventDateMillis)
        assertNotNull(inferred.eventTimeMillis)
        assertEquals(9 * 3600_000L, inferred.eventTimeMillis)
    }

    @Test
    fun `evening shutdown at 12_20 AM protects 9 AM morning task and rolls only unfinished prior work to This Morning`() {
        val dayDate = LocalDate.of(2026, 5, 14)
        val yesterdayDate = dayDate.minusDays(1)
        val now1220Am = dayDate.atTime(LocalTime.of(0, 20)).atZone(zone).toInstant().toEpochMilli()

        val morningTask = TaskEntity(
            id = "morning_9am",
            title = "Morning Standup",
            scheduledDate = dayDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            scheduledTime = 9 * 3600_000L
        )
        val unfinishedYesterdayTask = TaskEntity(
            id = "yesterday_unfinished",
            title = "Finish Lab Writeup",
            scheduledDate = yesterdayDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            scheduledTime = 17 * 3600_000L
        )
        val lateNightPreWakeTask = TaskEntity(
            id = "late_prewake",
            title = "Send Draft Email",
            scheduledDate = dayDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            scheduledTime = 1 * 3600_000L
        )

        val summary = EveningShutdownPlanner.buildSummary(
            activeTasks = listOf(morningTask, unfinishedYesterdayTask, lateNightPreWakeTask),
            completedTasks = emptyList(),
            nowMillis = now1220Am,
            wakeUpHour = 7,
            workDayStartHour = 9,
            zoneId = zone
        )

        assertTrue(summary.morningAnchor.isAfterMidnightPreWake)
        assertEquals("This Morning", summary.morningAnchor.label)
        assertEquals(yesterdayDate.toEpochDay(), summary.cycleKey)
        assertEquals(
            dayDate.atStartOfDay(zone).toInstant().toEpochMilli(),
            summary.morningAnchor.targetDateMillis
        )

        // The 9:00 AM task is kept untouched in alreadyMorningReadyTasks!
        assertEquals(listOf("morning_9am"), summary.alreadyMorningReadyTasks.map { it.id })
        // Yesterday's unfinished task and 1:00 AM pre-wake task are proposed for rollover to This Morning
        assertEquals(
            setOf("yesterday_unfinished", "late_prewake"),
            summary.tasksToRollOver.map { it.id }.toSet()
        )

        val rolled = EveningShutdownPlanner.rollTaskToMorning(
            task = unfinishedYesterdayTask,
            anchor = summary.morningAnchor,
            nowMillis = now1220Am
        )
        assertEquals(dayDate.atStartOfDay(zone).toInstant().toEpochMilli(), rolled.scheduledDate)
        assertEquals(1, rolled.postponeCount)
    }

    @Test
    fun `evening shutdown at 9_30 PM rolls unfinished today task to Tomorrow Morning`() {
        val today = LocalDate.of(2026, 5, 14)
        val tomorrow = today.plusDays(1)
        val now930Pm = today.atTime(LocalTime.of(21, 30)).atZone(zone).toInstant().toEpochMilli()

        val unfinishedToday = TaskEntity(
            id = "today_leftover",
            title = "Prepare Slides",
            scheduledDate = today.atStartOfDay(zone).toInstant().toEpochMilli(),
            scheduledTime = 14 * 3600_000L
        )
        val alreadyTomorrow = TaskEntity(
            id = "tomorrow_morning",
            title = "Dentist",
            scheduledDate = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli(),
            scheduledTime = 10 * 3600_000L
        )

        val summary = EveningShutdownPlanner.buildSummary(
            activeTasks = listOf(unfinishedToday, alreadyTomorrow),
            completedTasks = emptyList(),
            nowMillis = now930Pm,
            wakeUpHour = 7,
            workDayStartHour = 9,
            zoneId = zone
        )

        assertFalse(summary.morningAnchor.isAfterMidnightPreWake)
        assertEquals("Tomorrow Morning", summary.morningAnchor.label)
        assertEquals(today.toEpochDay(), summary.cycleKey)
        assertEquals(listOf("today_leftover"), summary.tasksToRollOver.map { it.id })
        assertEquals(listOf("tomorrow_morning"), summary.alreadyMorningReadyTasks.map { it.id })
    }

    @Test
    fun `event reminder formats countdown badges and parses alert offsets`() {
        val today = LocalDate.of(2026, 5, 10)
        val nowMillis = today.atTime(LocalTime.of(10, 0)).atZone(zone).toInstant().toEpochMilli()

        val examIn4Days = EventReminderEntity(
            title = "Organic Chem Exam",
            category = ReminderCategory.EXAM,
            eventDateMillis = today.plusDays(4).atStartOfDay(zone).toInstant().toEpochMilli(),
            eventTimeMillis = 9 * 3600_000L,
            alertOffsetsMinutes = "10080,1440,60,0"
        )
        val fourDayCountdown = examIn4Days.formatCountdown(nowMillis = nowMillis, zoneId = zone)
        assertEquals("In 4d", fourDayCountdown.badgeText)
        assertFalse(fourDayCountdown.isPast)
        assertEquals(listOf(10080L, 1440L, 60L, 0L), examIn4Days.parsedAlertOffsets())

        val tomorrowMorning = EventReminderEntity(
            title = "Flight to Tokyo",
            category = ReminderCategory.TRAVEL,
            eventDateMillis = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            eventTimeMillis = 9 * 3600_000L
        )
        val tomorrowCountdown = tomorrowMorning.formatCountdown(nowMillis = nowMillis, zoneId = zone)
        assertEquals("Tomorrow · 9:00 AM", tomorrowCountdown.badgeText)
        assertTrue(tomorrowCountdown.isUrgent)

        val in2Hours = EventReminderEntity(
            title = "Doctor Checkup",
            category = ReminderCategory.APPOINTMENT,
            eventDateMillis = today.atStartOfDay(zone).toInstant().toEpochMilli(),
            eventTimeMillis = 12 * 3600_000L
        )
        val twoHourCountdown = in2Hours.formatCountdown(nowMillis = nowMillis, zoneId = zone)
        assertEquals("In 2h", twoHourCountdown.badgeText)
        assertTrue(twoHourCountdown.isUrgent)
    }

    @Test
    fun `event reminder supports unlimited manual custom lead times and exact timestamps`() {
        val examDay = LocalDate.of(2026, 5, 14)
        val exactAlert1 = LocalDate.of(2026, 5, 11).atTime(LocalTime.of(20, 0)).atZone(zone).toInstant().toEpochMilli()
        val exactAlert2 = LocalDate.of(2026, 5, 13).atTime(LocalTime.of(19, 30)).atZone(zone).toInstant().toEpochMilli()

        val specs = listOf(
            ReminderAlertSpec.BeforeMinutes(4320L), // 3 days before
            ReminderAlertSpec.BeforeMinutes(180L),  // 3 hours before
            ReminderAlertSpec.BeforeMinutes(15L),   // 15 min before
            ReminderAlertSpec.ExactTime(exactAlert1),
            ReminderAlertSpec.ExactTime(exactAlert2)
        )
        val serialized = serializeAlertSpecs(specs)
        val reminder = EventReminderEntity(
            title = "Final Exam",
            category = ReminderCategory.EXAM,
            eventDateMillis = examDay.atStartOfDay(zone).toInstant().toEpochMilli(),
            eventTimeMillis = 9 * 3600_000L,
            alertOffsetsMinutes = serialized
        )

        val parsed = reminder.parsedAlertSpecs()
        assertEquals(5, parsed.size)
        assertEquals("3 days before", ReminderAlertSpec.BeforeMinutes(4320L).formatDisplayLabel(zone))
        assertEquals("May 11 · 8:00 PM", ReminderAlertSpec.ExactTime(exactAlert1).formatDisplayLabel(zone))
    }
}
