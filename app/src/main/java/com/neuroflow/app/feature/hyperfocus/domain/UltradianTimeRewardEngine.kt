package com.neuroflow.app.feature.hyperfocus.domain

import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.domain.model.RewardTier
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import java.util.Locale

data class UltradianMilestone(
    val tier: RewardTier,
    val requiredFocusMinutes: Int,
    val breakMinutes: Int,
    val title: String,
    val scienceLabel: String,
    val scienceNote: String
)

data class UltradianMilestoneStatus(
    val milestone: UltradianMilestone,
    val isReachable: Boolean,
    val isEarned: Boolean,
    val isClaimed: Boolean,
    val isCurrentlyActive: Boolean,
    val canClaimNow: Boolean
)

data class UltradianProgressSnapshot(
    val pureFocusMillis: Long,
    val pureFocusMinutes: Int,
    val sessionDurationMinutes: Int,
    val progressFraction: Float,
    val highestEarnedTier: RewardTier,
    val nextMilestone: UltradianMilestone?,
    val minutesToNextMilestone: Int,
    val secondsToNextMilestone: Long,
    val milestones: List<UltradianMilestoneStatus>,
    val activeBreakTier: RewardTier?,
    val activeBreakSecondsRemaining: Long?,
    val readyToClaimCount: Int
)

/**
 * Neuroscience-backed reward progression for Time-Based HyperFocus sessions.
 *
 * Milestones align with established human sustained-attention and ultradian rhythm thresholds:
 * - 25 min: Pomodoro / Prefrontal ramp-up sprint -> 5 min micro-recharge break pass
 * - 50 min: DeskTime 52/17 sustained attention peak -> 10 min cognitive reset pass
 * - 90 min: Kleitman Basic Rest-Activity Cycle (BRAC) -> 15 min deep recovery pass
 */
object UltradianTimeRewardEngine {

    val MILESTONES: List<UltradianMilestone> = listOf(
        UltradianMilestone(
            tier = RewardTier.MICRO,
            requiredFocusMinutes = 25,
            breakMinutes = 5,
            title = "5m Micro Recharge",
            scienceLabel = "25m · Pomodoro Sprint",
            scienceNote = "Protects prefrontal focus momentum with a brief dopamine reset before urges spike."
        ),
        UltradianMilestone(
            tier = RewardTier.PARTIAL,
            requiredFocusMinutes = 50,
            breakMinutes = 10,
            title = "10m Cognitive Reset",
            scienceLabel = "50m · 52/17 Attention Peak",
            scienceNote = "Matches peak sustained executive output just before measurable cognitive fatigue sets in."
        ),
        UltradianMilestone(
            tier = RewardTier.EARNED,
            requiredFocusMinutes = 90,
            breakMinutes = 15,
            title = "15m Deep Recovery",
            scienceLabel = "90m · Ultradian BRAC Cycle",
            scienceNote = "Completes a full Kleitman ultradian focus cycle requiring deeper neural recovery."
        )
    )

    fun milestoneForTier(tier: RewardTier): UltradianMilestone? =
        MILESTONES.firstOrNull { it.tier == tier }

    fun isBreakPassActive(prefs: HyperFocusPreferences, nowWallMillis: Long): Boolean {
        if (!prefs.isActive) return false
        val expiresAt = prefs.activeBreakPassExpiresAtMillis ?: return false
        return expiresAt > nowWallMillis
    }

    fun breakPassSecondsRemaining(prefs: HyperFocusPreferences, nowWallMillis: Long): Long? {
        if (!isBreakPassActive(prefs, nowWallMillis)) return null
        val expiresAt = prefs.activeBreakPassExpiresAtMillis ?: return null
        return ((expiresAt - nowWallMillis).coerceAtLeast(0L) + 999L) / 1000L
    }

    /**
     * Computes total wall/monotonic elapsed time since session start.
     * Prefers monotonic `elapsedRealtime` when available and coherent so wall-clock edits cannot
     * spoof session expiry or unlock milestones early.
     */
    fun computeSessionElapsedMillis(
        prefs: HyperFocusPreferences,
        nowWallMillis: Long,
        nowElapsedRealtimeMillis: Long? = null
    ): Long {
        val startElapsed = prefs.sessionStartedElapsedRealtimeMillis
        if (startElapsed != null && nowElapsedRealtimeMillis != null && nowElapsedRealtimeMillis >= startElapsed) {
            return (nowElapsedRealtimeMillis - startElapsed).coerceAtLeast(0L)
        }
        val startWall = prefs.sessionStartedAtMillis
        if (startWall != null) {
            return (nowWallMillis - startWall).coerceAtLeast(0L)
        }
        // Legacy fallback for sessions started prior to sessionStartedAtMillis persistence
        val durationMs = (prefs.sessionDurationMinutes ?: 0).toLong() * 60_000L
        val endsAt = prefs.sessionEndsAtMillis ?: return 0L
        if (durationMs <= 0L) return 0L
        val inferredStart = endsAt - durationMs
        return (nowWallMillis - inferredStart).coerceAtLeast(0L)
    }

    /**
     * Pure active focus duration excludes both completed break passes and any currently running break
     * pass, so break minutes can never count toward the next ultradian focus milestone.
     */
    fun computePureFocusMillis(
        prefs: HyperFocusPreferences,
        nowWallMillis: Long,
        nowElapsedRealtimeMillis: Long? = null
    ): Long {
        if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TIME_BASED) return 0L
        val totalElapsed = computeSessionElapsedMillis(prefs, nowWallMillis, nowElapsedRealtimeMillis)
        val ongoingBreakMillis = run {
            val breakStart = prefs.activeBreakPassStartedAtMillis
            val breakEnd = prefs.activeBreakPassExpiresAtMillis
            if (breakStart != null && breakEnd != null && nowWallMillis > breakStart) {
                (minOf(nowWallMillis, breakEnd) - breakStart).coerceAtLeast(0L)
            } else {
                0L
            }
        }
        val totalBreak = (prefs.accumulatedBreakMillis + ongoingBreakMillis).coerceAtLeast(0L)
        val pureFocus = (totalElapsed - totalBreak).coerceAtLeast(0L)
        val maxFocusMillis = (prefs.sessionDurationMinutes ?: 0).toLong() * 60_000L
        return if (maxFocusMillis > 0L) pureFocus.coerceAtMost(maxFocusMillis) else pureFocus
    }

    fun computeRemainingSessionSeconds(
        prefs: HyperFocusPreferences,
        nowWallMillis: Long,
        nowElapsedRealtimeMillis: Long? = null
    ): Long? {
        if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TIME_BASED) return null
        val durationMinutes = prefs.sessionDurationMinutes
        if (durationMinutes != null && durationMinutes > 0 &&
            (prefs.sessionStartedAtMillis != null || prefs.sessionStartedElapsedRealtimeMillis != null)
        ) {
            val targetFocusMillis = durationMinutes.toLong() * 60_000L
            val pureFocusMillis = computePureFocusMillis(prefs, nowWallMillis, nowElapsedRealtimeMillis)
            val remainingFocusMillis = (targetFocusMillis - pureFocusMillis).coerceAtLeast(0L)
            return (remainingFocusMillis + 999L) / 1000L
        }
        val endsAt = prefs.sessionEndsAtMillis ?: return null
        return ((endsAt - nowWallMillis).coerceAtLeast(0L)) / 1000L
    }

    fun isSessionExpired(
        prefs: HyperFocusPreferences,
        nowWallMillis: Long,
        nowElapsedRealtimeMillis: Long? = null
    ): Boolean {
        if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TIME_BASED) return false
        if (isBreakPassActive(prefs, nowWallMillis)) return false
        val durationMinutes = prefs.sessionDurationMinutes
        if (durationMinutes != null && durationMinutes > 0 &&
            (prefs.sessionStartedAtMillis != null || prefs.sessionStartedElapsedRealtimeMillis != null)
        ) {
            val targetFocusMillis = durationMinutes.toLong() * 60_000L
            val pureFocusMillis = computePureFocusMillis(prefs, nowWallMillis, nowElapsedRealtimeMillis)
            return pureFocusMillis >= targetFocusMillis
        }
        val endsAt = prefs.sessionEndsAtMillis ?: return false
        return endsAt <= nowWallMillis
    }

    fun evaluateSnapshot(
        prefs: HyperFocusPreferences,
        nowWallMillis: Long,
        nowElapsedRealtimeMillis: Long? = null
    ): UltradianProgressSnapshot {
        val durationMinutes = (prefs.sessionDurationMinutes ?: 0).coerceAtLeast(0)
        val pureFocusMillis = computePureFocusMillis(prefs, nowWallMillis, nowElapsedRealtimeMillis)
        val pureFocusMinutes = (pureFocusMillis / 60_000L).toInt()
        val breakActive = isBreakPassActive(prefs, nowWallMillis)
        val activeBreakTier = if (breakActive) prefs.activeBreakPassTier else null
        val activeBreakSecs = breakPassSecondsRemaining(prefs, nowWallMillis)

        val statuses = MILESTONES.map { milestone ->
            // A milestone is reachable when the planned session duration is at least the milestone
            // (and strictly less than full unlock, or equal so even a 25m / 50m / 90m sprint honors it,
            // though at 100% completion the full session ends automatically).
            val isReachable = durationMinutes >= milestone.requiredFocusMinutes
            val isEarned = isReachable && pureFocusMillis >= milestone.requiredFocusMinutes.toLong() * 60_000L
            val isClaimed = milestone.tier in prefs.claimedTimeRewardTiers
            val isCurrentlyActive = breakActive && activeBreakTier == milestone.tier
            val canClaimNow = isEarned && !isClaimed && !breakActive
            UltradianMilestoneStatus(
                milestone = milestone,
                isReachable = isReachable,
                isEarned = isEarned,
                isClaimed = isClaimed,
                isCurrentlyActive = isCurrentlyActive,
                canClaimNow = canClaimNow
            )
        }

        val highestEarned = statuses
            .filter { it.isEarned }
            .maxByOrNull { it.milestone.tier.ordinal }
            ?.milestone
            ?.tier
            ?: RewardTier.NONE

        val nextUnreached = statuses
            .firstOrNull { it.isReachable && !it.isEarned }
            ?.milestone

        val secondsToNext = if (nextUnreached != null) {
            val targetMs = nextUnreached.requiredFocusMinutes.toLong() * 60_000L
            ((targetMs - pureFocusMillis).coerceAtLeast(0L) + 999L) / 1000L
        } else {
            val sessionTargetMs = durationMinutes.toLong() * 60_000L
            ((sessionTargetMs - pureFocusMillis).coerceAtLeast(0L) + 999L) / 1000L
        }
        val minutesToNext = ((secondsToNext + 59L) / 60L).toInt().coerceAtLeast(0)

        val progressFraction = if (durationMinutes > 0) {
            (pureFocusMillis.toFloat() / (durationMinutes.toLong() * 60_000L).toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        return UltradianProgressSnapshot(
            pureFocusMillis = pureFocusMillis,
            pureFocusMinutes = pureFocusMinutes,
            sessionDurationMinutes = durationMinutes,
            progressFraction = progressFraction,
            highestEarnedTier = highestEarned,
            nextMilestone = nextUnreached,
            minutesToNextMilestone = minutesToNext,
            secondsToNextMilestone = secondsToNext,
            milestones = statuses,
            activeBreakTier = activeBreakTier,
            activeBreakSecondsRemaining = activeBreakSecs,
            readyToClaimCount = statuses.count { it.canClaimNow }
        )
    }
}

data class ProtectedSurfaceBlockDecision(
    val shouldBlock: Boolean,
    val tamperReason: String?
)

/**
 * Pure domain guard for Strict Lock enforcement across ViewModels, Managers, and AccessibilityService.
 */
object HyperFocusStrictLockPolicy {

    val SETTINGS_PACKAGES: Set<String> = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.miui.securitycenter",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.huawei.systemmanager"
    )

    val PERMISSION_CONTROLLER_PACKAGES: Set<String> = setOf(
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller"
    )

    val PACKAGE_INSTALLER_PACKAGES: Set<String> = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.miui.packageinstaller"
    )

    val EMERGENCY_SAFETY_EXEMPT_PACKAGES: Set<String> = setOf(
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.emergency"
    )

    private val APP_MANAGEMENT_KEYWORDS: Set<String> = setOf(
        "app info",
        "app details",
        "manage app",
        "uninstall",
        "remove app",
        "delete app",
        "force stop"
    )

    private val DEVICE_ADMIN_KEYWORDS: Set<String> = setOf(
        "device admin",
        "device administrator",
        "device admin apps",
        "admin app",
        "deviceadminadd",
        "add device admin"
    )

    fun canManuallyDeactivate(prefs: HyperFocusPreferences): Boolean =
        !prefs.isActive || !prefs.strictLockEnabled

    fun canEditAllowlist(prefs: HyperFocusPreferences): Boolean =
        !prefs.isActive || !prefs.strictLockEnabled

    fun evaluateProtectedSurface(
        packageName: String,
        className: String?,
        windowSnapshot: String,
        strictLockEnabled: Boolean,
        isDeviceAdminActive: Boolean,
        appProtectionTokens: Set<String>
    ): ProtectedSurfaceBlockDecision? {
        if (packageName in EMERGENCY_SAFETY_EXEMPT_PACKAGES) return null

        val inSettingsSurface = packageName in SETTINGS_PACKAGES || packageName in PERMISSION_CONTROLLER_PACKAGES
        val inInstallerSurface = packageName in PACKAGE_INSTALLER_PACKAGES

        if (!inSettingsSurface && !inInstallerSurface) return null

        if (strictLockEnabled) {
            val reason = if (inInstallerSurface) {
                "Strict Lock blocked app installer/uninstall screen: $packageName"
            } else {
                "Strict Lock blocked Android Settings/App Info: $packageName"
            }
            return ProtectedSurfaceBlockDecision(
                shouldBlock = true,
                tamperReason = reason
            )
        }

        val loweredClassName = className?.lowercase(Locale.ROOT).orEmpty()
        val snapshot = windowSnapshot.lowercase(Locale.ROOT)

        val looksLikeDeviceAdmin =
            loweredClassName.contains("deviceadmin") || DEVICE_ADMIN_KEYWORDS.any { snapshot.contains(it) }
        if (looksLikeDeviceAdmin) {
            return if (isDeviceAdminActive) {
                ProtectedSurfaceBlockDecision(
                    shouldBlock = true,
                    tamperReason = "Protected device-admin settings opened: $packageName"
                )
            } else {
                ProtectedSurfaceBlockDecision(shouldBlock = false, tamperReason = null)
            }
        }

        val looksLikeAppManagement =
            loweredClassName.contains("installedappdetails") ||
                loweredClassName.contains("appinfo") ||
                loweredClassName.contains("uninstall") ||
                loweredClassName.contains("manageapplications") ||
                loweredClassName.contains("applicationsdetails") ||
                loweredClassName.contains("settings\$appinfo") ||
                APP_MANAGEMENT_KEYWORDS.any { snapshot.contains(it) }
        val isTargetingThisApp =
            appProtectionTokens.any { snapshot.contains(it) } ||
                loweredClassName.contains("installedappdetails") ||
                loweredClassName.contains("uninstall")

        if (looksLikeAppManagement && isTargetingThisApp) {
            return ProtectedSurfaceBlockDecision(
                shouldBlock = true,
                tamperReason = "Protected app-management screen opened: $packageName"
            )
        }

        return null
    }
}
