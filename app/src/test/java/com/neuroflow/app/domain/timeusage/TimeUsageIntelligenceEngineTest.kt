package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TimeUsageIntelligenceEngineTest {

    private val zone = ZoneId.of("UTC")
    private val service = DefaultTimeUsageLedgerService()
    private val today = LocalDate.of(2026, 12, 7)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = today): Long =
        date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `suggestAppBucket accurately classifies social, productivity, and utility apps`() {
        val (ytBucket, _) = TimeUsageIntelligenceEngine.suggestAppBucket("com.google.android.youtube", "YouTube")
        assertEquals(TimeBucket.WASTED_LEAK, ytBucket)

        val (notionBucket, _) = TimeUsageIntelligenceEngine.suggestAppBucket("notion.id", "Notion")
        assertEquals(TimeBucket.DEEP_FOCUS, notionBucket)

        val (mapsBucket, _) = TimeUsageIntelligenceEngine.suggestAppBucket("com.google.android.apps.maps", "Google Maps")
        assertEquals(TimeBucket.LIFE_ROUTINE, mapsBucket)
    }

    @Test
    fun `intelligence detects danger hour, post-focus crash, goal alignment, and builds timeUsage7d JSON`() {
        val now = at(21, 0)
        val goal = GoalEntity(id = "g1", title = "Ship v2")
        val goalTask = TaskEntity(id = "t_goal", title = "Build Ledger", goalId = "g1")
        val nonGoalTask = TaskEntity(id = "t_admin", title = "Clean inbox")

        // Two focus sessions ending at 15:00 and 17:00, immediately followed by YouTube crash leaks
        val sessions = listOf(
            TimeSessionEntity(id = "s1", taskId = "t_goal", startedAt = at(13, 30), endedAt = at(15, 0), durationMinutes = 90f),
            TimeSessionEntity(id = "s2", taskId = "t_admin", startedAt = at(16, 30), endedAt = at(17, 0), durationMinutes = 30f)
        )
        val leaks = listOf(
            TimeActivityLogEntity(
                id = "w1",
                bucket = TimeBucket.WASTED_LEAK.code,
                subtype = "APP_LEAK",
                label = "YouTube",
                startedAt = at(15, 3),
                endedAt = at(15, 48),
                durationMinutes = 45,
                source = TimeActivityLogEntity.SOURCE_MANUAL,
                packageName = "com.google.android.youtube"
            ),
            TimeActivityLogEntity(
                id = "w2",
                bucket = TimeBucket.WASTED_LEAK.code,
                subtype = "APP_LEAK",
                label = "YouTube",
                startedAt = at(17, 4),
                endedAt = at(17, 34),
                durationMinutes = 30,
                source = TimeActivityLogEntity.SOURCE_MANUAL,
                packageName = "com.google.android.youtube"
            )
        )

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.TODAY),
            nowMillis = now,
            zoneId = zone,
            tasks = listOf(goalTask, nonGoalTask),
            goals = listOf(goal),
            timeSessions = sessions,
            sleepLogs = listOf(
                SleepLogEntity(id = "sl1", startAt = at(23, 0, today.minusDays(1)), endAt = at(7, 0), durationMinutes = 480, source = "MANUAL")
            ),
            activityLogs = leaks,
            appUsageSnapshots = emptyList(),
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences(peakEnergyStart = 9, peakEnergyEnd = 12)
        )

        // Goal alignment: 90m goal focus out of 120m total = 75%
        assertEquals(75, report.intelligenceDetails.goalAlignmentPercent)
        assertTrue(report.intelligenceDetails.postFocusCrashCount >= 2)
        assertNotNull(report.intelligenceDetails.dangerHourLabel)
        assertTrue(report.insights.isNotEmpty())
        assertTrue(report.insights.size <= 3)

        val json = TimeUsageIntelligenceEngine.buildTimeUsage7dJson(report)
        assertEquals(120, json.getInt("deepFocusMinutes"))
        assertEquals(75, json.getInt("wastedLeakMinutes"))
        assertEquals(75, json.getInt("goalAlignmentPct"))
    }

    @Test
    fun `smart gap guessing uses weekday-weighted historical patterns`() {
        val gapStart = at(18, 0, today)
        val gapEnd = at(19, 0, today)
        val gapSeg = TimeRibbonSegment(
            startMillis = gapStart,
            endMillis = gapEnd,
            bucket = TimeBucket.INVISIBLE,
            title = "Invisible",
            sourceRef = LedgerBlockRef.InvisibleGap(gapStart, gapEnd, 60)
        )

        // User consistently logged Gym at 18:00-19:00 over past 3 Mondays/weekdays
        val history = listOf(1L, 7L, 14L).mapIndexed { i, daysAgo ->
            val d = today.minusDays(daysAgo)
            TimeActivityLogEntity(
                id = "hist_$i",
                bucket = TimeBucket.LIFE_ROUTINE.code,
                subtype = "WORKOUT",
                label = "Gym",
                startedAt = at(18, 0, d),
                endedAt = at(19, 0, d),
                durationMinutes = 60,
                source = TimeActivityLogEntity.SOURCE_MANUAL
            )
        }

        val guesses = TimeUsageIntelligenceEngine.buildSmartGapGuesses(
            ribbonSegments = listOf(gapSeg),
            tasks = emptyList(),
            protectedSlots = emptyList(),
            allActivityLogs = history,
            prefs = UserPreferences(),
            circadianEnergyService = DefaultCircadianEnergyService(),
            wakeTimeMillis = at(7, 0, today),
            lastSleepMinutes = 480,
            zoneId = zone
        )

        val guess = guesses[gapStart]
        assertNotNull(guess)
        assertEquals("Gym", guess?.suggestedLabel)
        assertEquals(TimeBucket.LIFE_ROUTINE, guess?.suggestedBucket)
    }

    @Test
    fun `sleep to waste correlation identifies higher leaks after short sleep nights`() {
        val now = at(20, 0, today)
        val sleepLogs = mutableListOf<SleepLogEntity>()
        val snapshots = mutableListOf<DailyAppUsageSnapshotEntity>()

        // 2 short sleep nights (< 6.5h) with 90m YouTube leak each
        for (offset in listOf(1L, 2L)) {
            val d = today.minusDays(offset)
            sleepLogs.add(
                SleepLogEntity(
                    id = "short_$offset",
                    startAt = at(2, 0, d),
                    endAt = at(7, 0, d),
                    durationMinutes = 300,
                    source = "MANUAL"
                )
            )
            snapshots.add(
                DailyAppUsageSnapshotEntity(
                    id = "${d.toEpochDay()}_yt",
                    epochDay = d.toEpochDay(),
                    packageName = "com.google.android.youtube",
                    appLabel = "YouTube",
                    bucket = TimeBucket.WASTED_LEAK.code,
                    totalDurationMinutes = 90,
                    peakWindowMinutes = 30,
                    intervalsJson = "[[${at(14, 0, d)},${at(15, 30, d)}]]",
                    syncedAtMillis = now
                )
            )
        }
        // 2 rested nights (>= 7.5h) with only 20m leak each
        for (offset in listOf(3L, 4L)) {
            val d = today.minusDays(offset)
            sleepLogs.add(
                SleepLogEntity(
                    id = "good_$offset",
                    startAt = at(23, 0, d.minusDays(1)),
                    endAt = at(7, 0, d),
                    durationMinutes = 480,
                    source = "MANUAL"
                )
            )
            snapshots.add(
                DailyAppUsageSnapshotEntity(
                    id = "${d.toEpochDay()}_yt",
                    epochDay = d.toEpochDay(),
                    packageName = "com.google.android.youtube",
                    appLabel = "YouTube",
                    bucket = TimeBucket.WASTED_LEAK.code,
                    totalDurationMinutes = 20,
                    peakWindowMinutes = 0,
                    intervalsJson = "[[${at(19, 0, d)},${at(19, 20, d)}]]",
                    syncedAtMillis = now
                )
            )
        }

        val report = service.computeReport(
            selection = TimeRangeSelection(TimeRangePreset.SEVEN_DAYS),
            nowMillis = now,
            zoneId = zone,
            tasks = emptyList(),
            timeSessions = emptyList(),
            sleepLogs = sleepLogs,
            activityLogs = emptyList(),
            appUsageSnapshots = snapshots,
            appCategoryRules = emptyList(),
            protectedSlots = emptyList(),
            prefs = UserPreferences()
        )

        assertNotNull(report.intelligenceDetails.sleepWasteIncreasePercent)
        assertTrue((report.intelligenceDetails.sleepWasteIncreasePercent ?: 0) > 100)
    }
}
