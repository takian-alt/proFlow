package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TimeUsageHourGridBuilderTest {

    private val zone = ZoneId.of("UTC")
    private val service = DefaultTimeUsageLedgerService()
    private val day = LocalDate.of(2026, 12, 7)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `buildDayHourSlots partitions 00_00 to current partial hour, marks overnight, and splits multi-hour blocks`() {
        val now = at(12, 25)
        val sleep = SleepLogEntity(
            id = "s1",
            startAt = at(23, 0, day.minusDays(1)),
            endAt = at(7, 0, day),
            durationMinutes = 480,
            source = "MANUAL"
        )
        // Multi-hour Deep Focus: 09:15 -> 11:30
        val focus = TimeSessionEntity(
            id = "f1",
            taskId = "t1",
            startedAt = at(9, 15),
            endedAt = at(11, 30),
            durationMinutes = 135f
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(TaskEntity(id = "t1", title = "Deep Spec")),
            timeSessions = listOf(focus),
            sleepLogs = listOf(sleep),
            activityLogs = emptyList(),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences(wakeUpHour = 7)
        )

        val slots = TimeUsageHourGridBuilder.buildDayHourSlots(report, zone)
        // Hours 0..12 (13 slots total, with hour 12 partial ending at 12:25)
        assertEquals(13, slots.size)
        assertEquals(0, slots.first().hourOfDay)
        assertEquals(12, slots.last().hourOfDay)
        assertTrue(slots.last().isPartialCurrentHour)
        assertEquals(at(12, 25), slots.last().hourEndMillis)

        // Overnight = 0..6 (end <= 07:00), Awake = 7..12
        assertTrue(slots.filter { it.hourOfDay < 7 }.all { it.isOvernight && it.blocks.all { b -> b.bucket == TimeBucket.SLEEP_RECOVERY } })
        assertTrue(slots.filter { it.hourOfDay >= 7 }.none { it.isOvernight })

        // Check 9 AM slot: 09:00..09:15 INVISIBLE (15m), 09:15..10:00 DEEP_FOCUS (45m, continues)
        val hour9 = slots[9]
        assertEquals(2, hour9.blocks.size)
        assertEquals(TimeBucket.INVISIBLE, hour9.blocks[0].bucket)
        assertEquals(15, hour9.blocks[0].durationMinutes)
        assertEquals(TimeBucket.DEEP_FOCUS, hour9.blocks[1].bucket)
        assertEquals(45, hour9.blocks[1].durationMinutes)
        assertFalse(hour9.blocks[1].isContinuationFromPrevHour)
        assertTrue(hour9.blocks[1].continuesIntoNextHour)
        // Underlying source segment keeps full continuous 09:15..11:30 window
        assertEquals(at(9, 15), hour9.blocks[1].sourceSegment.startMillis)
        assertEquals(at(11, 30), hour9.blocks[1].sourceSegment.endMillis)

        // Check 10 AM slot: 10:00..11:00 DEEP_FOCUS (60m, prev & next)
        val hour10 = slots[10]
        assertEquals(1, hour10.blocks.size)
        assertTrue(hour10.blocks[0].isContinuationFromPrevHour)
        assertTrue(hour10.blocks[0].continuesIntoNextHour)

        // Check 11 AM slot: 11:00..11:30 DEEP_FOCUS (30m), 11:30..12:00 INVISIBLE (30m)
        val hour11 = slots[11]
        assertEquals(2, hour11.blocks.size)
        assertEquals(TimeBucket.DEEP_FOCUS, hour11.blocks[0].bucket)
        assertEquals(30, hour11.blocks[0].durationMinutes)
        assertTrue(hour11.blocks[0].isContinuationFromPrevHour)
        assertFalse(hour11.blocks[0].continuesIntoNextHour)
        assertEquals(TimeBucket.INVISIBLE, hour11.blocks[1].bucket)
        assertEquals(30, hour11.blocks[1].durationMinutes)
    }

    @Test
    fun `buildDayHourSlots anchors overnight unlogged stretch to wake time inside awake hours`() {
        val now = at(9, 0)
        // No sleep logged -> 00:00..09:00 is one continuous INVISIBLE segment, wakeUpHour = 7
        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = emptyList(),
            timeSessions = emptyList(),
            sleepLogs = emptyList(),
            activityLogs = emptyList(),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences(wakeUpHour = 7)
        )

        val slots = TimeUsageHourGridBuilder.buildDayHourSlots(report, zone)
        val hour7 = slots.first { it.hourOfDay == 7 }
        assertFalse(hour7.isOvernight)
        val block7 = hour7.blocks.first()
        // Tapping awake hour 7 must anchor gap start to 07:00, not 00:00
        assertEquals(at(7, 0), block7.sourceSegment.startMillis)
        assertEquals(at(9, 0), block7.sourceSegment.endMillis)
    }
}
