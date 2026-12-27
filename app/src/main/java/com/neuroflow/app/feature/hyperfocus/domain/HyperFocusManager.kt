package com.neuroflow.app.feature.hyperfocus.domain

import android.content.Context
import android.content.Intent
import android.util.Log
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.domain.model.HyperFocusState
import com.neuroflow.app.domain.model.RewardTier
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.kiosk.DeviceOwnerKioskManager
import com.neuroflow.app.feature.hyperfocus.data.AppCatalogRepository
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusDataStore
import com.neuroflow.app.feature.hyperfocus.surface.FocusSurfaceModel
import com.neuroflow.app.feature.hyperfocus.surface.SystemExempt
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.neuroflow.app.feature.hyperfocus.service.UnlockTimerService
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.neuroflow.app.worker.AccessibilityWatchdogWorker
import com.neuroflow.app.worker.TimeBasedHyperFocusExpiryWorker
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

sealed class UnlockResult {
    data class Success(val unlockMinutes: Int) : UnlockResult()
    object InvalidCode : UnlockResult()
    data class Lockout(val secondsRemaining: Long) : UnlockResult()
}

interface HyperFocusManager {
    suspend fun activate(dailyTaskTarget: Int, lockedTaskIds: Set<String>, strictLock: Boolean = true)
    suspend fun activateTimed(durationMinutes: Int, strictLock: Boolean = true)
    suspend fun activateWaveShield(durationMinutes: Int, strictLock: Boolean = true) {
        activateTimed(durationMinutes, strictLock)
    }
    suspend fun addTasksToSession(taskIds: Set<String>)
    suspend fun isTaskDeletionBlocked(taskId: String): Boolean
    suspend fun deactivate()
    suspend fun requestManualDeactivate(): Boolean
    suspend fun deactivateForWaveCompletion(): Boolean = requestManualDeactivate()
    suspend fun resyncSuspension(active: Boolean)
    suspend fun onTaskCompleted()
    suspend fun submitCode(enteredCode: String): UnlockResult
    suspend fun completePlanning()
    suspend fun updateHeartbeat()
    suspend fun reportTamper(reason: String)
    suspend fun grantPass(packageName: String, durationMinutes: Int)
    suspend fun clearActivePass()
    suspend fun expirePassIfDue(nowMillis: Long)
    suspend fun triggerEmergencyBypass(packageName: String)
    suspend fun claimTimeBasedBreakPass(tier: RewardTier): Boolean
    suspend fun resumeFromBreakPassEarly()
}

@Singleton
class HyperFocusManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hyperFocusDataStore: HyperFocusDataStore,
    private val unlockCodeRepository: UnlockCodeRepository,
    private val taskRepository: TaskRepository,
    private val appCatalogRepository: AppCatalogRepository,
    private val systemExempt: SystemExempt
) : HyperFocusManager {

    companion object {
        private const val TAG = "HyperFocusManager"
        private const val EMERGENCY_MINUTES = 10
    }

    @Volatile
    private var waveShieldSessionId: String? = null

    private fun currentElapsedRealtimeOrNull(): Long? =
        runCatching { android.os.SystemClock.elapsedRealtime() }.getOrNull()

    override suspend fun requestManualDeactivate(): Boolean {
        val currentPrefs = hyperFocusDataStore.current()
        if (!HyperFocusStrictLockPolicy.canManuallyDeactivate(currentPrefs)) {
            Log.w(TAG, "Blocked manual deactivation attempt while Strict Lock is active")
            return false
        }
        deactivate()
        return true
    }

    override suspend fun activateWaveShield(durationMinutes: Int, strictLock: Boolean) {
        activateTimed(durationMinutes = durationMinutes, strictLock = strictLock)
        waveShieldSessionId = hyperFocusDataStore.current().sessionId
    }

    override suspend fun deactivateForWaveCompletion(): Boolean {
        val currentPrefs = hyperFocusDataStore.current()
        if (!currentPrefs.isActive) {
            waveShieldSessionId = null
            return true
        }
        val isWaveOwned = (waveShieldSessionId != null && currentPrefs.sessionId == waveShieldSessionId) ||
            currentPrefs.sessionMode == HyperFocusSessionMode.TIME_BASED
        if (!isWaveOwned) {
            return requestManualDeactivate()
        }
        Log.d(TAG, "Wave-completion auto-unlock token granted for HyperFocus session ${currentPrefs.sessionId}")
        waveShieldSessionId = null
        deactivate()
        return true
    }

    override suspend fun deactivate() {
        waveShieldSessionId = null
        val currentPrefs = hyperFocusDataStore.current()
        val sessionId = currentPrefs.sessionId
        Log.d(TAG, "Deactivating Hyper Focus session: $sessionId")
        runCatching { DeviceOwnerKioskManager.setHyperFocusSelfProtection(context, false) }
        // Must precede the reset below: afterSession() drops the pass the keep-set is built from.
        runCatching { resyncSuspension(false) }
        hyperFocusDataStore.update { it.afterSession() }
        if (sessionId != null) {
            unlockCodeRepository.deleteSessionCodes(sessionId)
        }
        // Stop both timer and monitor services
        runCatching { context.stopService(Intent(context, UnlockTimerService::class.java)) }
        runCatching {
            context.stopService(
                Intent(context, com.neuroflow.app.feature.hyperfocus.service.HyperFocusMonitorService::class.java)
            )
        }
        runCatching {
            com.neuroflow.app.worker.ExactReminderAlarmScheduler.cancelTimedHyperFocusExpiry(context)
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(AccessibilityWatchdogWorker.WORK_NAME)
            wm.cancelUniqueWork(TimeBasedHyperFocusExpiryWorker.WORK_NAME)
        }
    }

    /**
     * Re-derive the device-owner suspension set from the allowlist. Callers that only know whether a
     * session is live — boot, process restart, a kiosk toggle — use this instead of reading a
     * denylist that no longer decides anything.
     */
    override suspend fun resyncSuspension(active: Boolean) {
        withContext(Dispatchers.IO) {
            // Without device owner the DevicePolicyManager call below no-ops, so the catalog query
            // and the set arithmetic would be work done for nothing.
            if (!DeviceOwnerKioskManager.isDeviceOwner(context)) return@withContext
            val now = System.currentTimeMillis()
            val prefs = hyperFocusDataStore.current()
            val breakPassActive = UltradianTimeRewardEngine.isBreakPassActive(prefs, now)
            val keepSet = FocusSurfaceModel.resolvedAllowlist(
                prefs,
                systemExempt.packages(),
                BuildConfig.APPLICATION_ID,
                now
            )
            val launchable = appCatalogRepository.launchableApps().map { it.packageName }.toSet()
            DeviceOwnerKioskManager.syncAllowlistSuspension(
                context,
                keepSet,
                launchable,
                active && !breakPassActive && DeviceOwnerKioskManager.isStrictKioskEnforcementEnabled(context)
            )
        }
    }

    override suspend fun activate(dailyTaskTarget: Int, lockedTaskIds: Set<String>, strictLock: Boolean) {
        activateInternal(
            dailyTaskTarget = dailyTaskTarget,
            lockedTaskIds = lockedTaskIds,
            sessionMode = HyperFocusSessionMode.TASK_BASED,
            sessionDurationMinutes = null,
            strictLock = strictLock
        )
    }

    override suspend fun activateTimed(durationMinutes: Int, strictLock: Boolean) {
        val safeDuration = durationMinutes.coerceAtLeast(1)
        activateInternal(
            dailyTaskTarget = 0,
            lockedTaskIds = emptySet(),
            sessionMode = HyperFocusSessionMode.TIME_BASED,
            sessionDurationMinutes = safeDuration,
            strictLock = strictLock
        )
    }

    override suspend fun addTasksToSession(taskIds: Set<String>) {
        if (taskIds.isEmpty()) return

        val prefs = hyperFocusDataStore.current()
        if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TASK_BASED) return

        val now = System.currentTimeMillis()
        val validIds = taskRepository.getAllTasks()
            .filter { task ->
                val sDate = task.effectiveScheduledDateMillis()
                task.id in taskIds &&
                    task.status == TaskStatus.ACTIVE &&
                    (sDate == null || sDate <= now)
            }
            .map { it.id }
            .toSet()

        if (validIds.isEmpty()) return

        hyperFocusDataStore.update {
            val mergedIds = it.lockedTaskIds + validIds
            if (mergedIds == it.lockedTaskIds) {
                it
            } else {
                it.copy(
                    lockedTaskIds = mergedIds,
                    dailyTaskTarget = mergedIds.size
                )
            }
        }

        // Recompute tier after adding tasks because newly-added tasks may already be completed later in the session.
        onTaskCompleted()
    }

    override suspend fun isTaskDeletionBlocked(taskId: String): Boolean {
        val prefs = hyperFocusDataStore.current()
        if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TASK_BASED) return false
        return taskId in prefs.lockedTaskIds
    }

    private suspend fun activateInternal(
        dailyTaskTarget: Int,
        lockedTaskIds: Set<String>,
        sessionMode: HyperFocusSessionMode,
        sessionDurationMinutes: Int?,
        strictLock: Boolean
    ) {
        val sessionId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val elapsedRealtime = currentElapsedRealtimeOrNull()
        val sessionEndsAtMillis = if (sessionMode == HyperFocusSessionMode.TIME_BASED) {
            now + (sessionDurationMinutes ?: 1) * 60_000L
        } else {
            null
        }

        Log.d(TAG, "Activating Hyper Focus - Session: $sessionId (strictLock=$strictLock)")
        val keep = FocusSurfaceModel.resolvedAllowlist(
            hyperFocusDataStore.current(),
            systemExempt.packages(),
            BuildConfig.APPLICATION_ID,
            now
        )
        Log.d(TAG, "Allowlist keeps $keep; everything else is gated")
        Log.d(TAG, "Session mode: $sessionMode")
        if (sessionMode == HyperFocusSessionMode.TASK_BASED) {
            Log.d(TAG, "Daily task target: $dailyTaskTarget")
        } else {
            Log.d(TAG, "Duration: ${sessionDurationMinutes ?: 0} minute(s)")
        }

        // Clean up expired codes from previous sessions, then generate fresh pool
        unlockCodeRepository.deleteExpiredCodes()
        unlockCodeRepository.generateCodePool(sessionId)

        val baselineCompleted = taskRepository.getAllTasks().count { it.status == TaskStatus.COMPLETED }

        hyperFocusDataStore.update {
            // afterSession() gives the same clean slate the old fresh object did, without taking the
            // user's global tiers down with it.
            it.afterSession().copy(
                isActive = true,
                sessionId = sessionId,
                state = HyperFocusState.ACTIVE,
                dailyTaskTarget = dailyTaskTarget,
                lockedTaskIds = lockedTaskIds,
                tasksCompletedAtActivation = baselineCompleted,
                sessionMode = sessionMode,
                sessionDurationMinutes = sessionDurationMinutes,
                sessionEndsAtMillis = sessionEndsAtMillis,
                strictLockEnabled = strictLock,
                preferredStrictLock = strictLock,
                sessionStartedAtMillis = now,
                sessionStartedElapsedRealtimeMillis = elapsedRealtime,
                lastServiceHeartbeat = now
            )
        }

        // Start the monitor service to keep Hyper Focus active
        runCatching {
            context.startForegroundService(
                Intent(context, com.neuroflow.app.feature.hyperfocus.service.HyperFocusMonitorService::class.java)
            )
        }

        // Schedule periodic accessibility watchdog (every 15 min)
        runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                AccessibilityWatchdogWorker.WORK_NAME,
                androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AccessibilityWatchdogWorker>(15, TimeUnit.MINUTES).build()
            )
        }

        // Schedule reliable background expiry for time-based HyperFocus sessions
        if (sessionMode == HyperFocusSessionMode.TIME_BASED && sessionDurationMinutes != null) {
            scheduleTimedExpiryWork(sessionDurationMinutes.toLong() * 60_000L)
        }

        // Ensure strict kiosk protections are applied however activation was reached, including from
        // the allowlist editor while the black home is not yet the foreground activity.
        if (DeviceOwnerKioskManager.isStrictKioskEnforcementEnabled(context)) {
            runCatching { DeviceOwnerKioskManager.enableHybridProtection(context) }
            runCatching { DeviceOwnerKioskManager.bringHyperFocusHomeToFront(context) }
        }

        runCatching { DeviceOwnerKioskManager.setHyperFocusSelfProtection(context, true) }
        // Reads hyperFocusDataStore.current(), so it must stay below the update {} above: run it
        // first and the keep-set is the previous session's, suspending the wrong apps.
        runCatching { resyncSuspension(true) }
    }

    private fun scheduleTimedExpiryWork(delayMillis: Long) {
        runCatching {
            val safeDelay = delayMillis.coerceAtLeast(1_000L)
            val triggerAt = System.currentTimeMillis() + safeDelay
            val exactArmed = com.neuroflow.app.worker.ExactReminderAlarmScheduler.scheduleTimedHyperFocusExpiry(
                triggerAtMillis = triggerAt,
                contextOverride = context
            )
            if (exactArmed) {
                WorkManager.getInstance(context).cancelUniqueWork(TimeBasedHyperFocusExpiryWorker.WORK_NAME)
                return@runCatching
            }
            val expiryRequest = OneTimeWorkRequestBuilder<TimeBasedHyperFocusExpiryWorker>()
                .setInitialDelay(safeDelay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                TimeBasedHyperFocusExpiryWorker.WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                expiryRequest
            )
        }
    }

    override suspend fun onTaskCompleted() {
        val prefs = hyperFocusDataStore.current()
        if (!prefs.isActive) return
        if (prefs.sessionMode == HyperFocusSessionMode.TIME_BASED) return

        // Legacy sessions left in FULL_REWARD_PENDING auto-unlock immediately.
        if (prefs.state == HyperFocusState.FULL_REWARD_PENDING) {
            Log.d(TAG, "Auto-deactivating HyperFocus session already in FULL_REWARD_PENDING")
            deactivate()
            return
        }

        val allTasks = taskRepository.getAllTasks()
        // Only count tasks that were active when the session started
        val completedLockedTasks = if (prefs.lockedTaskIds.isNotEmpty()) {
            allTasks.count { it.id in prefs.lockedTaskIds && it.status == TaskStatus.COMPLETED }
        } else {
            // Fallback for sessions started before lockedTaskIds was stored
            allTasks.count { it.status == TaskStatus.COMPLETED } - prefs.tasksCompletedAtActivation
        }
        val completedSinceActivation = completedLockedTasks.coerceAtLeast(0)
        val remainingActiveLocked = if (prefs.lockedTaskIds.isNotEmpty()) {
            allTasks.count { it.id in prefs.lockedTaskIds && it.status == TaskStatus.ACTIVE }
        } else {
            Int.MAX_VALUE
        }
        val effectiveTarget = if (prefs.lockedTaskIds.isNotEmpty()) {
            prefs.lockedTaskIds.size.coerceAtMost(prefs.dailyTaskTarget.coerceAtLeast(1))
        } else {
            prefs.dailyTaskTarget.coerceAtLeast(1)
        }

        val allLockedTasksDone = completedSinceActivation >= effectiveTarget ||
            (prefs.lockedTaskIds.isNotEmpty() && remainingActiveLocked == 0)

        if (allLockedTasksDone) {
            Log.d(
                TAG,
                "All HyperFocus tasks completed ($completedSinceActivation/$effectiveTarget, remainingActive=$remainingActiveLocked) — auto-deactivating session"
            )
            deactivate()
            return
        }

        val newTier = RewardEngine.computeTier(completedSinceActivation, effectiveTarget, prefs.emergencyUsed)
        if (newTier.ordinal > prefs.currentTier.ordinal) {
            hyperFocusDataStore.update {
                val updatedTier = if (newTier.ordinal > it.currentTier.ordinal) newTier else it.currentTier
                it.copy(currentTier = updatedTier)
            }
        }
    }

    override suspend fun submitCode(enteredCode: String): UnlockResult {
        val prefs = hyperFocusDataStore.current()
        val now = System.currentTimeMillis()

        if (prefs.lockoutExpiresAt != null && prefs.lockoutExpiresAt > now) {
            return UnlockResult.Lockout((prefs.lockoutExpiresAt - now) / 1000)
        }

        val normalized = enteredCode.trim().uppercase()
        val sessionId = prefs.sessionId ?: return UnlockResult.InvalidCode
        val match = unlockCodeRepository.validateAndClaim(sessionId, normalized)

        if (match == null) {
            val newAttempts = prefs.wrongCodeAttempts + 1
            if (newAttempts >= 3) {
                hyperFocusDataStore.update {
                    it.copy(wrongCodeAttempts = 0, lockoutExpiresAt = now + 5 * 60 * 1000L)
                }
            } else {
                hyperFocusDataStore.update { it.copy(wrongCodeAttempts = newAttempts) }
            }
            return UnlockResult.InvalidCode
        }

        val deadline = now + match.tier.unlockMinutes.toLong() * 60_000L
        unlockCodeRepository.markUsed(match.id, deadline)
        hyperFocusDataStore.update {
            val newState = if (match.tier == RewardTier.FULL)
                com.neuroflow.app.domain.model.HyperFocusState.FULL_REWARD_PENDING
            else
                it.state
            it.copy(
                // A code buys minutes, never access to a specific app (D3).
                activePassPackage = null,
                activePassExpiresAt = deadline,
                wrongCodeAttempts = 0,
                pendingCodeId = null,
                state = newState
            )
        }

        // An unspent budget must keep ticking, so the timer owns it from now on. FULL's deadline
        // never arrives, so there is nothing for it to count down.
        if (match.tier != RewardTier.FULL) {
            runCatching { context.startForegroundService(Intent(context, UnlockTimerService::class.java)) }
        }
        // Resync Device Owner package suspension so newly unlocked tier apps are un-suspended (BUG-155)
        runCatching { resyncSuspension(true) }

        return UnlockResult.Success(match.tier.unlockMinutes)
    }

    override suspend fun completePlanning() {
        // Planning completion marks the end of a Hyper Focus session.
        // Deactivate so the user can immediately start a new session.
        deactivate()
    }

    override suspend fun updateHeartbeat() {
        hyperFocusDataStore.updateHeartbeat(System.currentTimeMillis())
    }

    override suspend fun reportTamper(reason: String) {
        val timestamp = System.currentTimeMillis()
        Log.w(TAG, "HyperFocus tamper detected: $reason")
        hyperFocusDataStore.update {
            it.copy(
                isTamperDetected = true,
                tamperReason = reason,
                tamperDetectedAt = timestamp
            )
        }
    }

    override suspend fun grantPass(packageName: String, durationMinutes: Int) {
        if (packageName.isBlank() || durationMinutes <= 0) return
        if (!hyperFocusDataStore.current().isActive) return
        val now = System.currentTimeMillis()
        // Default to true after the pre-read; the atomic update below flips it if the session
        // ended in between, so a stale grant cannot start the timer.
        var shouldStartTimer = true
        hyperFocusDataStore.update { prefs ->
            if (!prefs.isActive) {
                shouldStartTimer = false
                prefs
            } else {
                // E1: an unspent budget keeps ticking, so a re-grant inherits its deadline
                // instead of starting a fresh window.
                prefs.copy(
                    activePassPackage = packageName,
                    activePassExpiresAt = RewardEngine.passDeadline(
                        prefs.activePassExpiresAt, now, durationMinutes
                    )
                )
            }
        }
        if (shouldStartTimer) {
            runCatching { context.startForegroundService(Intent(context, UnlockTimerService::class.java)) }
        }
        // Resync Device Owner suspension so the granted package is un-suspended by DPM (BUG-155)
        runCatching { resyncSuspension(true) }
    }

    /** Leaving the granted app closes it, but the budget stays and keeps ticking (E1). */
    override suspend fun clearActivePass() {
        hyperFocusDataStore.update { it.copy(activePassPackage = null) }
        runCatching { resyncSuspension(true) }
    }

    override suspend fun expirePassIfDue(nowMillis: Long) {
        var didExpire = false
        hyperFocusDataStore.update { prefs ->
            var updated = prefs
            val deadline = prefs.activePassExpiresAt
            if (deadline != null && deadline <= nowMillis) {
                didExpire = true
                updated = updated.copy(activePassPackage = null, activePassExpiresAt = null)
            }
            val breakEnd = prefs.activeBreakPassExpiresAtMillis
            if (breakEnd != null && breakEnd <= nowMillis) {
                didExpire = true
                val breakStart = prefs.activeBreakPassStartedAtMillis ?: breakEnd
                val spentBreakMillis = (breakEnd - breakStart).coerceAtLeast(0L)
                updated = updated.copy(
                    activeBreakPassTier = null,
                    activeBreakPassStartedAtMillis = null,
                    activeBreakPassExpiresAtMillis = null,
                    accumulatedBreakMillis = updated.accumulatedBreakMillis + spentBreakMillis
                )
            }
            updated
        }
        if (didExpire) {
            runCatching { resyncSuspension(true) }
        }
    }

    override suspend fun claimTimeBasedBreakPass(tier: RewardTier): Boolean {
        val milestone = UltradianTimeRewardEngine.milestoneForTier(tier) ?: return false
        val now = System.currentTimeMillis()
        val elapsedRealtime = currentElapsedRealtimeOrNull()
        var granted = false
        var newSessionEndsAt: Long? = null

        hyperFocusDataStore.update { prefs ->
            if (!prefs.isActive || prefs.sessionMode != HyperFocusSessionMode.TIME_BASED) {
                return@update prefs
            }
            val snapshot = UltradianTimeRewardEngine.evaluateSnapshot(prefs, now, elapsedRealtime)
            val status = snapshot.milestones.firstOrNull { it.milestone.tier == tier }
            if (status == null || !status.canClaimNow) {
                return@update prefs
            }
            granted = true
            val breakDurationMillis = milestone.breakMinutes.toLong() * 60_000L
            val breakExpiresAt = now + breakDurationMillis
            val currentEndsAt = prefs.sessionEndsAtMillis ?: now
            val shiftedEndsAt = maxOf(currentEndsAt, now) + breakDurationMillis
            newSessionEndsAt = shiftedEndsAt
            prefs.copy(
                claimedTimeRewardTiers = prefs.claimedTimeRewardTiers + tier,
                activeBreakPassTier = tier,
                activeBreakPassStartedAtMillis = now,
                activeBreakPassExpiresAtMillis = breakExpiresAt,
                sessionEndsAtMillis = shiftedEndsAt,
                currentTier = if (tier.ordinal > prefs.currentTier.ordinal) tier else prefs.currentTier
            )
        }

        if (!granted) return false

        newSessionEndsAt?.let { endsAt ->
            scheduleTimedExpiryWork((endsAt - now).coerceAtLeast(1_000L))
        }
        runCatching { context.startForegroundService(Intent(context, UnlockTimerService::class.java)) }
        runCatching { resyncSuspension(true) }
        return true
    }

    override suspend fun resumeFromBreakPassEarly() {
        val now = System.currentTimeMillis()
        val elapsedRealtime = currentElapsedRealtimeOrNull()
        var didResume = false
        var remainingSessionMillis: Long? = null

        hyperFocusDataStore.update { prefs ->
            val breakStart = prefs.activeBreakPassStartedAtMillis
            val breakEnd = prefs.activeBreakPassExpiresAtMillis
            if (!prefs.isActive || breakEnd == null || breakEnd <= now) {
                return@update prefs
            }
            didResume = true
            val actualBreakSpent = if (breakStart != null) {
                (now - breakStart).coerceAtLeast(0L)
            } else {
                0L
            }
            val updatedAccumulated = prefs.accumulatedBreakMillis + actualBreakSpent
            val tempPrefs = prefs.copy(
                activeBreakPassTier = null,
                activeBreakPassStartedAtMillis = null,
                activeBreakPassExpiresAtMillis = null,
                accumulatedBreakMillis = updatedAccumulated
            )
            val remainingSec = UltradianTimeRewardEngine.computeRemainingSessionSeconds(
                prefs = tempPrefs,
                nowWallMillis = now,
                nowElapsedRealtimeMillis = elapsedRealtime
            )
            val adjustedEndsAt = remainingSec?.let { now + it * 1_000L } ?: prefs.sessionEndsAtMillis
            remainingSessionMillis = remainingSec?.let { it * 1_000L }
            tempPrefs.copy(sessionEndsAtMillis = adjustedEndsAt)
        }

        if (!didResume) return

        remainingSessionMillis?.let { scheduleTimedExpiryWork(it.coerceAtLeast(1_000L)) }
        runCatching { context.stopService(Intent(context, UnlockTimerService::class.java)) }
        runCatching { resyncSuspension(true) }
        runCatching {
            context.sendBroadcast(
                Intent(UnlockTimerService.ACTION_UNLOCK_EXPIRED).setPackage(context.packageName)
            )
        }
    }

    override suspend fun triggerEmergencyBypass(packageName: String) {
        if (packageName.isBlank()) return
        val prefs = hyperFocusDataStore.current()
        if (!prefs.isActive || prefs.emergencyUsed) return

        val now = System.currentTimeMillis()
        val expiresAt = now + EMERGENCY_MINUTES * 60_000L
        // Default to true after the pre-checks above. If the atomic update lambda observes
        // a conflicting state change, it flips this to false to avoid starting the timer.
        var shouldStartService = true

        hyperFocusDataStore.update {
            if (!it.isActive || it.emergencyUsed) {
                shouldStartService = false
                it
            } else {
                it.copy(
                    activePassPackage = packageName,
                    activePassExpiresAt = expiresAt,
                    emergencyUsed = true,
                    currentTier = RewardTier.NONE
                )
            }
        }

        if (shouldStartService) {
            runCatching { context.startForegroundService(Intent(context, UnlockTimerService::class.java)) }
        }
        // Resync Device Owner suspension so emergency package is un-suspended by DPM immediately (BUG-155)
        runCatching { resyncSuspension(true) }
    }
}

