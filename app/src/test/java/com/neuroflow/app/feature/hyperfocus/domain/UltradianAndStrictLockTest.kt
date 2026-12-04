package com.neuroflow.app.feature.hyperfocus.domain

import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.domain.model.RewardTier
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UltradianAndStrictLockTest {

    private val minuteMs = 60_000L

    private fun timedPrefs(
        durationMinutes: Int,
        startedAtWall: Long = 1_000_000L,
        startedElapsed: Long? = 10_000L,
        strictLock: Boolean = true,
        claimedTiers: Set<RewardTier> = emptySet(),
        activeBreakTier: RewardTier? = null,
        activeBreakStartedAt: Long? = null,
        activeBreakExpiresAt: Long? = null,
        accumulatedBreakMillis: Long = 0L
    ): HyperFocusPreferences = HyperFocusPreferences(
        isActive = true,
        sessionMode = HyperFocusSessionMode.TIME_BASED,
        strictLockEnabled = strictLock,
        preferredStrictLock = strictLock,
        sessionDurationMinutes = durationMinutes,
        sessionStartedAtMillis = startedAtWall,
        sessionStartedElapsedRealtimeMillis = startedElapsed,
        sessionEndsAtMillis = startedAtWall + durationMinutes * minuteMs,
        claimedTimeRewardTiers = claimedTiers,
        activeBreakPassTier = activeBreakTier,
        activeBreakPassStartedAtMillis = activeBreakStartedAt,
        activeBreakPassExpiresAtMillis = activeBreakExpiresAt,
        accumulatedBreakMillis = accumulatedBreakMillis
    )

    @Test
    fun `milestones unlock at exact 25m 50m and 90m pure focus thresholds`() {
        val startWall = 100_000L
        val startElapsed = 5_000L
        val prefs = timedPrefs(durationMinutes = 120, startedAtWall = startWall, startedElapsed = startElapsed)

        // At 24m: nothing earned yet, next milestone is 25m
        val at24 = UltradianTimeRewardEngine.evaluateSnapshot(
            prefs,
            nowWallMillis = startWall + 24 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 24 * minuteMs
        )
        assertEquals(RewardTier.NONE, at24.highestEarnedTier)
        assertEquals(0, at24.readyToClaimCount)
        assertEquals(RewardTier.MICRO, at24.nextMilestone?.tier)
        assertEquals(1, at24.minutesToNextMilestone)

        // At 25m: MICRO (5m break) earned and claimable
        val at25 = UltradianTimeRewardEngine.evaluateSnapshot(
            prefs,
            nowWallMillis = startWall + 25 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 25 * minuteMs
        )
        assertEquals(RewardTier.MICRO, at25.highestEarnedTier)
        assertEquals(1, at25.readyToClaimCount)
        assertTrue(at25.milestones.first { it.milestone.tier == RewardTier.MICRO }.canClaimNow)
        assertEquals(RewardTier.PARTIAL, at25.nextMilestone?.tier)

        // At 50m: PARTIAL (10m break) also earned
        val at50 = UltradianTimeRewardEngine.evaluateSnapshot(
            prefs,
            nowWallMillis = startWall + 50 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 50 * minuteMs
        )
        assertEquals(RewardTier.PARTIAL, at50.highestEarnedTier)
        assertEquals(2, at50.readyToClaimCount)
        assertEquals(RewardTier.EARNED, at50.nextMilestone?.tier)

        // At 90m: EARNED (15m break) also earned
        val at90 = UltradianTimeRewardEngine.evaluateSnapshot(
            prefs,
            nowWallMillis = startWall + 90 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 90 * minuteMs
        )
        assertEquals(RewardTier.EARNED, at90.highestEarnedTier)
        assertEquals(3, at90.readyToClaimCount)
        assertNull(at90.nextMilestone)
    }

    @Test
    fun `milestone reachability adapts to session duration`() {
        val startWall = 100_000L
        val startElapsed = 1_000L

        // 20m session: no ultradian milestones reachable (unlocks fully at 20m)
        val snap20 = UltradianTimeRewardEngine.evaluateSnapshot(
            timedPrefs(durationMinutes = 20, startedAtWall = startWall, startedElapsed = startElapsed),
            nowWallMillis = startWall + 10 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 10 * minuteMs
        )
        assertTrue(snap20.milestones.none { it.isReachable })
        assertNull(snap20.nextMilestone)

        // 30m session: only 25m milestone reachable
        val snap30 = UltradianTimeRewardEngine.evaluateSnapshot(
            timedPrefs(durationMinutes = 30, startedAtWall = startWall, startedElapsed = startElapsed),
            nowWallMillis = startWall + 10 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 10 * minuteMs
        )
        assertEquals(listOf(RewardTier.MICRO), snap30.milestones.filter { it.isReachable }.map { it.milestone.tier })

        // 60m session: 25m and 50m reachable
        val snap60 = UltradianTimeRewardEngine.evaluateSnapshot(
            timedPrefs(durationMinutes = 60, startedAtWall = startWall, startedElapsed = startElapsed),
            nowWallMillis = startWall + 10 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 10 * minuteMs
        )
        assertEquals(
            listOf(RewardTier.MICRO, RewardTier.PARTIAL),
            snap60.milestones.filter { it.isReachable }.map { it.milestone.tier }
        )

        // 120m session: all three milestones reachable
        val snap120 = UltradianTimeRewardEngine.evaluateSnapshot(
            timedPrefs(durationMinutes = 120, startedAtWall = startWall, startedElapsed = startElapsed),
            nowWallMillis = startWall + 10 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 10 * minuteMs
        )
        assertEquals(3, snap120.milestones.count { it.isReachable })
    }

    @Test
    fun `break pass duration is excluded from pure focus accrual and blocks duplicate claims`() {
        val startWall = 100_000L
        val startElapsed = 10_000L
        // User focused 25m, then claimed 5m MICRO break pass. Now 3 minutes into the break (28m total elapsed).
        val breakStart = startWall + 25 * minuteMs
        val breakEnd = breakStart + 5 * minuteMs
        val nowWall = startWall + 28 * minuteMs
        val nowElapsed = startElapsed + 28 * minuteMs

        val prefsDuringBreak = timedPrefs(
            durationMinutes = 60,
            startedAtWall = startWall,
            startedElapsed = startElapsed,
            claimedTiers = setOf(RewardTier.MICRO),
            activeBreakTier = RewardTier.MICRO,
            activeBreakStartedAt = breakStart,
            activeBreakExpiresAt = breakEnd
        )

        val snapDuringBreak = UltradianTimeRewardEngine.evaluateSnapshot(prefsDuringBreak, nowWall, nowElapsed)
        assertEquals(25, snapDuringBreak.pureFocusMinutes)
        assertEquals(RewardTier.MICRO, snapDuringBreak.activeBreakTier)
        assertEquals(120L, snapDuringBreak.activeBreakSecondsRemaining)
        assertEquals(0, snapDuringBreak.readyToClaimCount)
        assertFalse(snapDuringBreak.milestones.first { it.milestone.tier == RewardTier.MICRO }.canClaimNow)

        // After the 5m break ends and user focuses 25 more minutes (55m wall elapsed, 5m accumulated break):
        // pure focus = 50m -> PARTIAL unlocked, MICRO remains claimed (single-use)
        val prefsAfterBreak = timedPrefs(
            durationMinutes = 60,
            startedAtWall = startWall,
            startedElapsed = startElapsed,
            claimedTiers = setOf(RewardTier.MICRO),
            accumulatedBreakMillis = 5 * minuteMs
        )
        val snapAt55Wall = UltradianTimeRewardEngine.evaluateSnapshot(
            prefsAfterBreak,
            nowWallMillis = startWall + 55 * minuteMs,
            nowElapsedRealtimeMillis = startElapsed + 55 * minuteMs
        )
        assertEquals(50, snapAt55Wall.pureFocusMinutes)
        assertFalse(snapAt55Wall.milestones.first { it.milestone.tier == RewardTier.MICRO }.canClaimNow)
        assertTrue(snapAt55Wall.milestones.first { it.milestone.tier == RewardTier.PARTIAL }.canClaimNow)
        assertEquals(1, snapAt55Wall.readyToClaimCount)
        assertFalse(UltradianTimeRewardEngine.isSessionExpired(prefsAfterBreak, startWall + 55 * minuteMs, startElapsed + 55 * minuteMs))

        // At 65m total elapsed (60m pure focus + 5m break): session expires
        assertTrue(UltradianTimeRewardEngine.isSessionExpired(prefsAfterBreak, startWall + 65 * minuteMs, startElapsed + 65 * minuteMs))
    }

    @Test
    fun `monotonic uptime resists wall clock forward jump tampering`() {
        val startWall = 1_000_000L
        val startElapsed = 50_000L
        val prefs = timedPrefs(durationMinutes = 60, startedAtWall = startWall, startedElapsed = startElapsed)

        // Attacker jumps system clock forward by 3 hours while monotonic uptime only moved 5 minutes
        val tamperedWall = startWall + 180 * minuteMs
        val realElapsed = startElapsed + 5 * minuteMs

        assertFalse(UltradianTimeRewardEngine.isSessionExpired(prefs, tamperedWall, realElapsed))
        val snap = UltradianTimeRewardEngine.evaluateSnapshot(prefs, tamperedWall, realElapsed)
        assertEquals(5, snap.pureFocusMinutes)
        assertEquals(RewardTier.NONE, snap.highestEarnedTier)
    }

    @Test
    fun `strict lock policy blocks manual deactivation and allowlist edits while active`() {
        val strictActive = timedPrefs(durationMinutes = 45, strictLock = true)
        assertFalse(HyperFocusStrictLockPolicy.canManuallyDeactivate(strictActive))
        assertFalse(HyperFocusStrictLockPolicy.canEditAllowlist(strictActive))

        val standardActive = timedPrefs(durationMinutes = 45, strictLock = false)
        assertTrue(HyperFocusStrictLockPolicy.canManuallyDeactivate(standardActive))
        assertTrue(HyperFocusStrictLockPolicy.canEditAllowlist(standardActive))

        val inactive = strictActive.afterSession()
        assertFalse(inactive.isActive)
        assertFalse(inactive.strictLockEnabled)
        assertTrue(inactive.preferredStrictLock)
        assertTrue(HyperFocusStrictLockPolicy.canManuallyDeactivate(inactive))
        assertTrue(HyperFocusStrictLockPolicy.canEditAllowlist(inactive))
    }

    @Test
    fun `strict lock policy blocks Android Settings and App Info while exempting emergency dialers`() {
        val settingsBlock = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.android.settings",
            className = "com.android.settings.Settings",
            windowSnapshot = "settings",
            strictLockEnabled = true,
            isDeviceAdminActive = false,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNotNull(settingsBlock)
        assertTrue(settingsBlock!!.shouldBlock)

        val installerBlock = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.google.android.packageinstaller",
            className = "com.android.packageinstaller.UninstallerActivity",
            windowSnapshot = "uninstall",
            strictLockEnabled = true,
            isDeviceAdminActive = false,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNotNull(installerBlock)
        assertTrue(installerBlock!!.shouldBlock)

        // Safety compliance: emergency & phone dialer are NEVER blocked even under Strict Lock
        val emergencyDecision = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.android.emergency",
            className = "EmergencyActivity",
            windowSnapshot = "emergency",
            strictLockEnabled = true,
            isDeviceAdminActive = true,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNull(emergencyDecision)

        val dialerDecision = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.google.android.dialer",
            className = "DialtactsActivity",
            windowSnapshot = "dialer",
            strictLockEnabled = true,
            isDeviceAdminActive = true,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNull(dialerDecision)
    }

    @Test
    fun `standard mode permits general Android Settings while still blocking app uninstall targeting neuroFlow`() {
        val generalSettings = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.android.settings",
            className = "com.android.settings.wifi.WifiSettings",
            windowSnapshot = "wi-fi networks",
            strictLockEnabled = false,
            isDeviceAdminActive = false,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNull(generalSettings)

        val targetedUninstall = HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = "com.android.settings",
            className = "com.android.settings.applications.InstalledAppDetails",
            windowSnapshot = "app info neuroflow force stop",
            strictLockEnabled = false,
            isDeviceAdminActive = false,
            appProtectionTokens = setOf("neuroflow")
        )
        assertNotNull(targetedUninstall)
        assertTrue(targetedUninstall!!.shouldBlock)
    }
}
