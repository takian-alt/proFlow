package com.neuroflow.app.data.usage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.timeusage.TimeBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class UsageTimelineAnalyzerTest {

    private val zone = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 12, 11)
    private val distracting = setOf("com.instagram.android", "com.google.android.youtube", "com.reddit.frontpage")
    private val launchers = setOf("com.google.android.apps.nexuslauncher", "com.sec.android.app.launcher")

    private fun at(hour: Int, minute: Int = 0, second: Int = 0, date: LocalDate = day): Long =
        date.atTime(LocalTime.of(hour, minute, second)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `global screen-off event with android package immediately closes active app and prevents phantom locked time`() {
        val events = listOf(
            RawUsageEvent("com.instagram.android", at(10, 0, 0), isForeground = true, isBackgroundOrStop = false, className = "MainActivity"),
            // Phone locked 6 minutes later -> Android emits SCREEN_NON_INTERACTIVE with packageName="android"
            RawUsageEvent("android", at(10, 6, 0), isForeground = false, isBackgroundOrStop = true, isGlobalScreenOff = true)
        )

        val result = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = at(0, 0),
            windowEndMillis = at(12, 0),
            excludedPackages = setOf("android", "com.android.systemui")
        )

        val spans = result["com.instagram.android"]!!
        assertEquals(1, spans.size)
        assertEquals(at(10, 0, 0), spans[0].first)
        assertEquals(at(10, 6, 0), spans[0].second)
    }

    @Test
    fun `multi-activity transition inside same app ignores stale pause and stop of previous activity`() {
        val events = listOf(
            RawUsageEvent("com.instagram.android", at(11, 0, 0), isForeground = true, isBackgroundOrStop = false, className = "FeedActivity"),
            // User taps Reels -> ReelsActivity resumes, then FeedActivity pauses & stops milliseconds later
            RawUsageEvent("com.instagram.android", at(11, 2, 0), isForeground = true, isBackgroundOrStop = false, className = "ReelsActivity"),
            RawUsageEvent("com.instagram.android", at(11, 2, 1), isForeground = false, isBackgroundOrStop = true, className = "FeedActivity"),
            RawUsageEvent("com.instagram.android", at(11, 2, 2), isForeground = false, isBackgroundOrStop = true, className = "FeedActivity"),
            // User finally exits Instagram at 11:15
            RawUsageEvent("com.instagram.android", at(11, 15, 0), isForeground = false, isBackgroundOrStop = true, className = "ReelsActivity")
        )

        val result = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = at(0, 0),
            windowEndMillis = at(12, 0),
            excludedPackages = emptySet()
        )

        val spans = result["com.instagram.android"]!!
        assertEquals(1, spans.size)
        assertEquals(at(11, 0, 0), spans[0].first)
        assertEquals(at(11, 15, 0), spans[0].second)
    }

    @Test
    fun `midnight-crossing session seeded from pre-window events counts accurately from 00_00`() {
        val prevDay = day.minusDays(1)
        val events = listOf(
            // User opened YouTube at 23:45 the night before
            RawUsageEvent("com.google.android.youtube", at(23, 45, 0, prevDay), isForeground = true, isBackgroundOrStop = false, className = "WatchActivity"),
            // User locked phone at 00:25 on the new day
            RawUsageEvent("android", at(0, 25, 0, day), isForeground = false, isBackgroundOrStop = true, isGlobalScreenOff = true)
        )

        val result = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = at(0, 0, 0, day),
            windowEndMillis = at(12, 0, 0, day),
            excludedPackages = setOf("android")
        )

        val spans = result["com.google.android.youtube"]!!
        assertEquals(1, spans.size)
        assertEquals(at(0, 0, 0, day), spans[0].first)
        assertEquals(at(0, 25, 0, day), spans[0].second)
    }

    @Test
    fun `live interactive long foreground session counts full 75m instead of chopping at 30m`() {
        val events = listOf(
            RawUsageEvent("com.google.android.youtube", at(13, 0, 0), isForeground = true, isBackgroundOrStop = false, className = "WatchActivity")
        )

        val result = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = at(0, 0),
            windowEndMillis = at(14, 15),
            excludedPackages = emptySet(),
            maxUnclosedTailMillis = UsageTimelineAnalyzer.LIVE_INTERACTIVE_MAX_TAIL_MS,
            isScreenCurrentlyActive = true
        )

        val spans = result["com.google.android.youtube"]!!
        assertEquals(1, spans.size)
        assertEquals(75 * 60_000L, spans[0].second - spans[0].first)
    }

    @Test
    fun `roundToAccurateMinutes matches Digital Wellbeing nearest-minute rounding`() {
        assertEquals(0, UsageTimelineAnalyzer.roundToAccurateMinutes(20_000L))
        assertEquals(1, UsageTimelineAnalyzer.roundToAccurateMinutes(35_000L))
        assertEquals(5, UsageTimelineAnalyzer.roundToAccurateMinutes(4 * 60_000L + 50_000L))
        assertEquals(4, UsageTimelineAnalyzer.roundToAccurateMinutes(4 * 60_000L + 10_000L))
    }

    @Test
    fun `buildSnapshotsForDay uses ring-buffer fallback totals when raw UsageEvents were purged`() {
        val snapshots = DailyAppUsageSyncService.buildSnapshotsForDay(
            epochDay = day.toEpochDay(),
            intervalsByPackage = emptyMap(),
            rulesByPackage = emptyMap(),
            prefs = UserPreferences(distractingPackages = distracting),
            labelResolver = { it.substringAfterLast('.') },
            nowMillis = at(18, 0),
            zoneId = zone,
            fallbackAggregatedMillisByPackage = mapOf(
                "com.instagram.android" to (37 * 60_000L + 40_000L) // rounds to 38m
            )
        )

        assertEquals(1, snapshots.size)
        assertEquals("com.instagram.android", snapshots[0].packageName)
        assertEquals(TimeBucket.WASTED_LEAK.code, snapshots[0].bucket)
        assertEquals(38, snapshots[0].totalDurationMinutes)
    }

    @Test
    fun `analyzeLiveDistraction clears foreground when user returns to Home launcher`() {
        val events = listOf(
            RawUsageEvent("com.instagram.android", at(10, 0, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.instagram.android", at(10, 5, 0), isForeground = false, isBackgroundOrStop = true),
            RawUsageEvent("com.google.android.apps.nexuslauncher", at(10, 5, 1), isForeground = true, isBackgroundOrStop = false)
        )

        val analysis = UsageTimelineAnalyzer.analyzeLiveDistraction(
            events = events,
            distractingPackages = distracting,
            launcherPackages = launchers,
            ownPackageName = "com.neuroflow.app",
            nowMillis = at(10, 7, 0),
            isScreenInteractive = true,
            isDeviceLocked = false
        )

        assertNull("Returning to Home must not ghost Instagram", analysis.currentForegroundPackage)
        assertEquals(0, analysis.continuousDwellMinutes)
    }

    @Test
    fun `analyzeLiveDistraction excludes locked screen gap from continuous dwell and detects 42m single-app dwell`() {
        // Case 1: 3m in Instagram, 5m screen locked, then 2m in Instagram -> dwell is 2m (NOT 10m!)
        val withLockGap = listOf(
            RawUsageEvent("com.instagram.android", at(10, 0, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("android", at(10, 3, 0), isForeground = false, isBackgroundOrStop = true, isGlobalScreenOff = true),
            RawUsageEvent("com.instagram.android", at(10, 8, 0), isForeground = true, isBackgroundOrStop = false)
        )
        val lockAnalysis = UsageTimelineAnalyzer.analyzeLiveDistraction(
            events = withLockGap,
            distractingPackages = distracting,
            launcherPackages = launchers,
            ownPackageName = "com.neuroflow.app",
            nowMillis = at(10, 10, 0)
        )
        assertEquals("com.instagram.android", lockAnalysis.currentForegroundPackage)
        assertEquals(2, lockAnalysis.continuousDwellMinutes)

        // Case 2: 42-minute continuous YouTube binge (previously missed by 20m lookback!)
        val longBinge = listOf(
            RawUsageEvent("com.google.android.youtube", at(11, 0, 0), isForeground = true, isBackgroundOrStop = false, className = "WatchActivity"),
            // Brief 5s SystemUI notification shade peek should NOT break dwell
            RawUsageEvent("com.android.systemui", at(11, 20, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.android.systemui", at(11, 20, 5), isForeground = false, isBackgroundOrStop = true)
        )
        val bingeAnalysis = UsageTimelineAnalyzer.analyzeLiveDistraction(
            events = longBinge,
            distractingPackages = distracting,
            launcherPackages = launchers,
            ownPackageName = "com.neuroflow.app",
            nowMillis = at(11, 42, 0)
        )
        assertEquals("com.google.android.youtube", bingeAnalysis.currentForegroundPackage)
        assertEquals(42, bingeAnalysis.continuousDwellMinutes)
    }

    @Test
    fun `analyzeLiveDistraction counts rapid multi-app doomscroll switching accurately`() {
        val events = listOf(
            RawUsageEvent("com.instagram.android", at(15, 0, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.google.android.youtube", at(15, 1, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.reddit.frontpage", at(15, 2, 0), isForeground = true, isBackgroundOrStop = false),
            RawUsageEvent("com.instagram.android", at(15, 3, 0), isForeground = true, isBackgroundOrStop = false)
        )

        val analysis = UsageTimelineAnalyzer.analyzeLiveDistraction(
            events = events,
            distractingPackages = distracting,
            launcherPackages = launchers,
            ownPackageName = "com.neuroflow.app",
            nowMillis = at(15, 3, 30)
        )

        assertEquals("com.instagram.android", analysis.currentForegroundPackage)
        assertTrue("Expected >= 3 rapid switches, got ${analysis.recentDistractingSwitches}", analysis.recentDistractingSwitches >= 3)
        assertEquals(3, analysis.continuousDwellMinutes)
    }
}
