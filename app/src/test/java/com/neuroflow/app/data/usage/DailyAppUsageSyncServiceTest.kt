package com.neuroflow.app.data.usage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.domain.timeusage.TimeBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class DailyAppUsageSyncServiceTest {

    private val zone = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 12, 7)

    private fun at(hour: Int, minute: Int = 0, second: Int = 0): Long =
        day.atTime(LocalTime.of(hour, minute, second)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `reconstructIntervals drops blips under 3s, merges gaps under 10s, caps unclosed tail at 30m, and ignores system UI`() {
        val windowStart = at(0, 0)
        val windowEnd = at(14, 0)

        val events = listOf(
            // 2-second blip -> must be dropped
            RawUsageEvent("com.instagram.android", at(9, 0, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.instagram.android", at(9, 0, 2), isForeground = false, isBackgroundOrStop = true),
            // System UI -> ignored
            RawUsageEvent("com.android.systemui", at(9, 5, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.android.systemui", at(9, 25, 0), isForeground = false, isBackgroundOrStop = true),
            // Two adjacent YouTube segments separated by 5s -> merged into 1 single 15m interval
            RawUsageEvent("com.google.android.youtube", at(10, 0, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.google.android.youtube", at(10, 10, 0), isForeground = false, isBackgroundOrStop = true),
            RawUsageEvent("com.google.android.youtube", at(10, 10, 5), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.google.android.youtube", at(10, 15, 0), isForeground = false, isBackgroundOrStop = true),
            // Unclosed foreground tail starting at 12:00 with windowEnd at 14:00 -> capped at 30m (12:30)
            RawUsageEvent("com.reddit.frontpage", at(12, 0, 0), isForeground = true, isBackgroundOrStop = false)
        )

        val result = DailyAppUsageSyncService.reconstructIntervals(
            events = events,
            windowStartMillis = windowStart,
            windowEndMillis = windowEnd,
            excludedPackages = setOf("com.neuroflow.app", "com.android.systemui")
        )

        assertTrue("Blip should be dropped", result["com.instagram.android"].isNullOrEmpty())
        assertTrue("System UI should be ignored", result["com.android.systemui"].isNullOrEmpty())

        val ytIntervals = result["com.google.android.youtube"]!!
        assertEquals(1, ytIntervals.size)
        assertEquals(at(10, 0, 0), ytIntervals[0].first)
        assertEquals(at(10, 15, 0), ytIntervals[0].second)

        val redditIntervals = result["com.reddit.frontpage"]!!
        assertEquals(1, redditIntervals.size)
        assertEquals(at(12, 0, 0), redditIntervals[0].first)
        assertEquals(at(12, 30, 0), redditIntervals[0].second)
    }

    @Test
    fun `buildSnapshotsForDay resolves rule over distractingPackages and skips unclassified under 15m`() {
        val intervals = mapOf(
            // Distracting default -> WASTED_LEAK even at 8m
            "com.google.android.youtube" to listOf(at(10, 0) to at(10, 8)),
            // Explicit learned rule -> DEEP_FOCUS
            "notion.id" to listOf(at(11, 0) to at(11, 25)),
            // Explicit IGNORED rule -> dropped
            "com.example.ignored" to listOf(at(12, 0) to at(12, 45)),
            // Unknown app with 20m -> UNCLASSIFIED candidate
            "com.example.mystery" to listOf(at(13, 0) to at(13, 20)),
            // Unknown app with 6m -> skipped (< 15m threshold)
            "com.example.minor" to listOf(at(14, 0) to at(14, 6))
        )
        val rules = mapOf(
            "notion.id" to AppCategoryRuleEntity("notion.id", "Notion", TimeBucket.DEEP_FOCUS.code, at(15, 0)),
            "com.example.ignored" to AppCategoryRuleEntity("com.example.ignored", "IgnoredApp", "IGNORED", at(15, 0))
        )

        val snapshots = DailyAppUsageSyncService.buildSnapshotsForDay(
            epochDay = day.toEpochDay(),
            intervalsByPackage = intervals,
            rulesByPackage = rules,
            prefs = UserPreferences(distractingPackages = setOf("com.google.android.youtube")),
            labelResolver = { it.substringAfterLast('.') },
            nowMillis = at(16, 0),
            zoneId = zone
        ).associateBy { it.packageName }

        assertEquals(TimeBucket.WASTED_LEAK.code, snapshots["com.google.android.youtube"]?.bucket)
        assertEquals(8, snapshots["com.google.android.youtube"]?.totalDurationMinutes)
        assertEquals(TimeBucket.DEEP_FOCUS.code, snapshots["notion.id"]?.bucket)
        assertEquals("UNCLASSIFIED", snapshots["com.example.mystery"]?.bucket)
        assertTrue("IGNORED app must be excluded", "com.example.ignored" !in snapshots)
        assertTrue("Minor unclassified app < 15m must be excluded", "com.example.minor" !in snapshots)
    }
}
