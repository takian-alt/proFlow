package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import com.neuroflow.app.domain.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TimeUsageLedgerServiceTest {

    private val zone = ZoneId.of("UTC")
    private val service = DefaultTimeUsageLedgerService()
    private val day = LocalDate.of(2026, 12, 7) // Monday
    private val epochDay = day.toEpochDay()

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `today window ends at nowMillis and conserves exact minutes across all 5 buckets`() {
        val now = at(18, 0) // 1080 elapsed minutes since midnight
        val sleep = SleepLogEntity(
            id = "s1",
            startAt = at(23, 0, day.minusDays(1)),
            endAt = at(7, 0, day),
            durationMinutes = 480,
            source = "MANUAL"
        )
        val focus = TimeSessionEntity(
            id = "f1",
            taskId = "t1",
            startedAt = at(9, 0),
            endedAt = at(11, 30),
            durationMinutes = 150f
        )
        val lunch = TimeActivityLogEntity(
            id = "l1",
            bucket = TimeBucket.LIFE_ROUTINE.code,
            subtype = "MEAL",
            label = "Lunch",
            startedAt = at(12, 30),
            endedAt = at(13, 15),
            durationMinutes = 45,
            source = TimeActivityLogEntity.SOURCE_MANUAL
        )
        val leak = TimeActivityLogEntity(
            id = "w1",
            bucket = TimeBucket.WASTED_LEAK.code,
            subtype = "APP_LEAK",
            label = "YouTube",
            startedAt = at(15, 0),
            endedAt = at(15, 45),
            durationMinutes = 45,
            source = TimeActivityLogEntity.SOURCE_MANUAL,
            packageName = "com.google.android.youtube"
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(TaskEntity(id = "t1", title = "Deep Architecture")),
            timeSessions = listOf(focus),
            sleepLogs = listOf(sleep),
            activityLogs = listOf(lunch, leak),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        assertTrue(report.isTodayPartial)
        assertEquals(1080, report.windowDurationMinutes)
        assertEquals(360, report.remainingTodayMinutes)
        // Cross-midnight sleep only counts 00:00 -> 07:00 = 420m on Today
        assertEquals(420, report.minutesOf(TimeBucket.SLEEP_RECOVERY))
        assertEquals(150, report.minutesOf(TimeBucket.DEEP_FOCUS))
        assertEquals(45, report.minutesOf(TimeBucket.LIFE_ROUTINE))
        assertEquals(45, report.minutesOf(TimeBucket.WASTED_LEAK))
        assertEquals(420, report.minutesOf(TimeBucket.INVISIBLE))
        assertEquals(report.windowDurationMinutes, report.bucketTotalsMinutes.values.sum())
    }

    @Test
    fun `AUTO_DEFAULT sleep has lowest active priority so real focus overrides estimated sleep`() {
        val now = at(12, 0)
        val estimatedSleep = SleepLogEntity(
            id = "auto1",
            startAt = at(0, 0),
            endAt = at(8, 0),
            durationMinutes = 480,
            source = "AUTO_DEFAULT"
        )
        // User actually worked 06:30 -> 07:30 while AUTO_DEFAULT thought they were asleep
        val earlyFocus = TimeSessionEntity(
            id = "f_early",
            taskId = "t1",
            startedAt = at(6, 30),
            endedAt = at(7, 30),
            durationMinutes = 60f
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(TaskEntity(id = "t1", title = "Early Sprint")),
            timeSessions = listOf(earlyFocus),
            sleepLogs = listOf(estimatedSleep),
            activityLogs = emptyList(),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        assertTrue(report.sleepSummary.hasEstimatedAutoDefault)
        assertEquals(60, report.minutesOf(TimeBucket.DEEP_FOCUS))
        // 480 - 60 overridden = 420m estimated sleep remaining
        assertEquals(420, report.minutesOf(TimeBucket.SLEEP_RECOVERY))
    }

    @Test
    fun `overrideAutoSnapshot suppresses auto snapshot for same package and day without double counting`() {
        val now = at(20, 0)
        val autoYt = DailyAppUsageSnapshotEntity(
            id = "${epochDay}_com.google.android.youtube",
            epochDay = epochDay,
            packageName = "com.google.android.youtube",
            appLabel = "YouTube",
            bucket = TimeBucket.WASTED_LEAK.code,
            totalDurationMinutes = 60,
            peakWindowMinutes = 0,
            intervalsJson = "[[${at(14, 0)},${at(15, 0)}]]",
            syncedAtMillis = now
        )
        val manualReplaceYt = TimeActivityLogEntity(
            id = "manual_yt",
            bucket = TimeBucket.WASTED_LEAK.code,
            subtype = "APP_LEAK",
            label = "YouTube",
            startedAt = at(16, 0),
            endedAt = at(17, 30),
            durationMinutes = 90,
            source = TimeActivityLogEntity.SOURCE_MANUAL,
            packageName = "com.google.android.youtube",
            overrideAutoSnapshot = true
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = emptyList(),
            timeSessions = emptyList(),
            sleepLogs = emptyList(),
            activityLogs = listOf(manualReplaceYt),
            appUsageSnapshots = listOf(autoYt),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        // Should be 90m (replaced), NOT 60 + 90 = 150m
        assertEquals(90, report.minutesOf(TimeBucket.WASTED_LEAK))
    }

    @Test
    fun `distracting app during paused focus session wins as WASTED_LEAK`() {
        val now = at(15, 0)
        // Session spans 10:00 -> 11:00 (60m wall) with 15m pause (45m tracked)
        val pausedSession = TimeSessionEntity(
            id = "f_paused",
            taskId = "t1",
            startedAt = at(10, 0),
            endedAt = at(11, 0),
            durationMinutes = 45f,
            totalPausedMs = 15 * 60_000L,
            pauseResumeCount = 1
        )
        val igSnap = DailyAppUsageSnapshotEntity(
            id = "${epochDay}_com.instagram.android",
            epochDay = epochDay,
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            bucket = TimeBucket.WASTED_LEAK.code,
            totalDurationMinutes = 15,
            peakWindowMinutes = 15,
            intervalsJson = "[[${at(10, 20)},${at(10, 35)}]]",
            syncedAtMillis = now
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(TaskEntity(id = "t1", title = "Write Spec")),
            timeSessions = listOf(pausedSession),
            sleepLogs = emptyList(),
            activityLogs = emptyList(),
            appUsageSnapshots = listOf(igSnap),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        assertEquals(15, report.minutesOf(TimeBucket.WASTED_LEAK))
        assertEquals(45, report.minutesOf(TimeBucket.DEEP_FOCUS))
    }

    @Test
    fun `PtsCategory maps WORK and STUDY to DEEP_FOCUS, BREAK to SLEEP_RECOVERY, and others to LIFE_ROUTINE`() {
        assertEquals(TimeBucket.DEEP_FOCUS, TimeBucket.forProtectedSlotCategory(PtsCategory.WORK))
        assertEquals(TimeBucket.DEEP_FOCUS, TimeBucket.forProtectedSlotCategory(PtsCategory.STUDY))
        assertEquals(TimeBucket.SLEEP_RECOVERY, TimeBucket.forProtectedSlotCategory(PtsCategory.BREAK))
        assertEquals(TimeBucket.LIFE_ROUTINE, TimeBucket.forProtectedSlotCategory(PtsCategory.MEAL))
        assertEquals(TimeBucket.LIFE_ROUTINE, TimeBucket.forProtectedSlotCategory(PtsCategory.EXERCISE))
        assertEquals(TimeBucket.LIFE_ROUTINE, TimeBucket.forProtectedSlotCategory(PtsCategory.FAMILY))
    }

    @Test
    fun `evaluateDueProtectedSlotPopup waits for post-buffer and suppresses SKIPPED slots`() {
        val gymSlot = ProtectedTimeSlot(
            id = "gym_1",
            label = "Gym",
            startMinuteOfDay = 17 * 60,
            durationMinutes = 60,
            category = PtsCategory.EXERCISE,
            recoveryBufferMinutes = 15,
            isEnabled = true
        )

        // At 18:05 (during 15m post-buffer ending 18:15) -> not due yet
        assertNull(
            service.evaluateDueProtectedSlotPopup(
                protectedSlots = listOf(gymSlot),
                activityLogs = emptyList(),
                nowMillis = at(18, 5),
                zoneId = zone
            )
        )

        // At 18:20 (after 18:15 buffer end) -> due!
        val due = service.evaluateDueProtectedSlotPopup(
            protectedSlots = listOf(gymSlot),
            activityLogs = emptyList(),
            nowMillis = at(18, 20),
            zoneId = zone
        )
        assertNotNull(due)
        assertEquals("gym_1", due?.slot?.id)
        assertEquals(TimeBucket.LIFE_ROUTINE, due?.mappedBucket)

        // Once SKIPPED, never re-prompts
        val skippedLog = TimeActivityLogEntity(
            id = "skip1",
            bucket = TimeBucket.LIFE_ROUTINE.code,
            subtype = "PROTECTED_SLOT",
            label = "Gym",
            startedAt = at(17, 0),
            endedAt = at(18, 0),
            durationMinutes = 0,
            source = TimeActivityLogEntity.SOURCE_PROTECTED_SLOT,
            sourceRefId = due!!.sourceRefId,
            status = TimeActivityLogEntity.STATUS_SKIPPED
        )
        assertNull(
            service.evaluateDueProtectedSlotPopup(
                protectedSlots = listOf(gymSlot),
                activityLogs = listOf(skippedLog),
                nowMillis = at(18, 25),
                zoneId = zone
            )
        )
    }

    @Test
    fun `All Time window starts at earliest recorded epochDay`() {
        val earliestDay = day.minusDays(20).toEpochDay()
        val bounds = service.resolveWindow(
            selection = TimeRangeSelection(TimeRangePreset.ALL_TIME),
            nowMillis = at(14, 0),
            zoneId = zone,
            earliestRecordedEpochDay = earliestDay
        )
        assertEquals(earliestDay, bounds.startEpochDay)
        assertEquals(epochDay, bounds.endEpochDay)
        assertFalse(bounds.dayCount < 21)
    }

    @Test
    fun `single-day Invisible entries clip at wake time, include 10m+ gaps, and sort chronologically`() {
        val now = at(18, 0)
        // Wake default = 7 (07:00), no sleep log -> 00:00..07:00 must be clipped from gap list
        // Focus blocks split awake day into chronological gaps:
        // 07:00..09:00 (120m), 11:00..11:12 (12m), 12:00..16:00 (240m), 17:00..18:00 (60m)
        val focus1 = TimeSessionEntity(
            id = "f1",
            taskId = "t1",
            startedAt = at(9, 0),
            endedAt = at(11, 0),
            durationMinutes = 120f
        )
        val focus2 = TimeSessionEntity(
            id = "f2",
            taskId = "t1",
            startedAt = at(11, 12),
            endedAt = at(12, 0),
            durationMinutes = 48f
        )
        val focus3 = TimeSessionEntity(
            id = "f3",
            taskId = "t1",
            startedAt = at(16, 0),
            endedAt = at(17, 0),
            durationMinutes = 60f
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(TaskEntity(id = "t1", title = "Build")),
            timeSessions = listOf(focus1, focus2, focus3),
            sleepLogs = emptyList(),
            activityLogs = emptyList(),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences(wakeUpHour = 7)
        )

        val gaps = report.groupedBucketItems[TimeBucket.INVISIBLE].orEmpty()
        assertEquals(4, gaps.size)

        val refs = gaps.map { it.editableRef as LedgerBlockRef.InvisibleGap }
        // First gap starts at wake time (07:00), NOT midnight (00:00)
        assertEquals(at(7, 0), refs[0].startMillis)
        assertEquals(120, refs[0].durationMinutes)
        // Includes 12m gap (>= 10m threshold) in chronological position
        assertEquals(at(11, 0), refs[1].startMillis)
        assertEquals(12, refs[1].durationMinutes)
        // Chronological order: 07:00 < 11:00 < 12:00 < 17:00
        assertEquals(at(12, 0), refs[2].startMillis)
        assertEquals(at(17, 0), refs[3].startMillis)
    }

    @Test
    fun `multi-day Invisible entries emit DayDrillDown rows instead of individual time gaps`() {
        val now = at(15, 0)
        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.SEVEN_DAYS),
            nowMillis = now,
            zoneId = zone,
            tasks = emptyList(),
            timeSessions = emptyList(),
            sleepLogs = emptyList(),
            activityLogs = emptyList(),
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        val invEntries = report.groupedBucketItems[TimeBucket.INVISIBLE].orEmpty()
        assertEquals(7, invEntries.size)
        assertTrue(invEntries.all { it.editableRef is LedgerBlockRef.DayDrillDown })
        assertEquals(epochDay, (invEntries.first().editableRef as LedgerBlockRef.DayDrillDown).epochDay)
    }

    @Test
    fun `custom label, subtype, and notes show together and manual leak beats overlapping auto snapshot`() {
        val now = at(20, 0)
        val autoYt = DailyAppUsageSnapshotEntity(
            id = "${epochDay}_com.google.android.youtube",
            epochDay = epochDay,
            packageName = "com.google.android.youtube",
            appLabel = "YouTube",
            bucket = TimeBucket.WASTED_LEAK.code,
            totalDurationMinutes = 30,
            peakWindowMinutes = 0,
            intervalsJson = "[[${at(19, 0)},${at(19, 30)}]]",
            syncedAtMillis = now
        )
        val manualProcrastination = TimeActivityLogEntity(
            id = "proc_1",
            bucket = TimeBucket.WASTED_LEAK.code,
            subtype = "PROCRASTINATION",
            label = "Daydreaming",
            startedAt = at(19, 0),
            endedAt = at(19, 30),
            durationMinutes = 30,
            source = TimeActivityLogEntity.SOURCE_MANUAL,
            notes = "Before report"
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = emptyList(),
            timeSessions = emptyList(),
            sleepLogs = emptyList(),
            activityLogs = listOf(manualProcrastination),
            appUsageSnapshots = listOf(autoYt),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        val leakEntries = report.groupedBucketItems[TimeBucket.WASTED_LEAK].orEmpty()
        assertEquals(1, leakEntries.size)
        val entry = leakEntries.first()
        assertEquals("Daydreaming", entry.label)
        assertTrue(entry.subtitle.contains("Procrastinating"))
        assertTrue(entry.subtitle.contains("Before report"))
        val ref = entry.editableRef as LedgerBlockRef.ActivityLog
        assertEquals("PROCRASTINATION", ref.subtype)
        assertEquals("Before report", ref.notes)
    }
}
