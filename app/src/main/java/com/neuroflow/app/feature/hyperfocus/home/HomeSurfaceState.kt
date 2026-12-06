package com.neuroflow.app.feature.hyperfocus.home

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import com.neuroflow.app.feature.hyperfocus.domain.RewardEngine
import com.neuroflow.app.feature.hyperfocus.domain.UltradianTimeRewardEngine

data class HomeTile(val packageName: String, val label: String)

data class LockedTaskSummary(
    val id: String,
    val title: String,
    val isCompleted: Boolean,
    val estimatedMinutes: Int = 0
)

data class LockedTaskProgress(
    val tasks: List<LockedTaskSummary>,
    val completedCount: Int,
    val totalTarget: Int
)

sealed interface HomeSurfaceState {
    /**
     * Initial state while the first HyperFocusPreferences snapshot is still loading from DataStore.
     * Prevents premature hand-off to the stock launcher when an active session is actually running.
     */
    data object Loading : HomeSurfaceState

    /** Session is off: the shell must give the device back to the user's real launcher. */
    data object HandOff : HomeSurfaceState

    data class Active(
        val essentials: List<HomeTile>,
        val passSecondsRemaining: Long?,
        val passPackage: String?,
        val sessionRemainingSeconds: Long? = null,
        val isTimeBasedMode: Boolean = false,
        val isBreakPassActive: Boolean = false,
        val lockedTasks: List<LockedTaskSummary> = emptyList(),
        val completedLockedCount: Int = 0,
        val totalLockedTarget: Int = 0
    ) : HomeSurfaceState
}

/**
 * Exemption means "never gated", not "shown as an icon" (spec 6.4): Settings keeps working while
 * Hyper Focus is on, but it does not live on the home surface. Task 16's activation guard calls this
 * too, so "there is nothing to show" and "the session would start with an empty home" are one fact.
 */
fun renderableEssentials(
    prefs: HyperFocusPreferences,
    systemExempt: Set<String>,
    selfPackage: String
): Set<String> = prefs.essentialPackages - systemExempt - selfPackage

/**
 * The dead-end placeholder claims no other launcher exists. That is only a fact once a resolution
 * has completed: on a cold start `handoffTarget` is still null while the DataStore read is in
 * flight, and showing the dead end there announces a conclusion we have not reached yet.
 */
fun showsOffPlaceholder(handoffResolved: Boolean, canHandOff: Boolean): Boolean =
    handoffResolved && !canHandOff

/**
 * Projects locked tasks and completion counts for a Task-Based HyperFocus session, sorting active
 * (remaining) tasks first so the user immediately sees what unlocks the phone.
 */
fun projectLockedTasks(
    prefs: HyperFocusPreferences,
    allTasks: List<TaskEntity>
): LockedTaskProgress {
    if (!prefs.isActive || prefs.sessionMode == HyperFocusSessionMode.TIME_BASED) {
        return LockedTaskProgress(tasks = emptyList(), completedCount = 0, totalTarget = 0)
    }
    if (prefs.lockedTaskIds.isNotEmpty()) {
        val summaries = allTasks
            .filter { it.id in prefs.lockedTaskIds }
            .map { task ->
                LockedTaskSummary(
                    id = task.id,
                    title = task.title.ifBlank { "Untitled task" },
                    isCompleted = task.status == TaskStatus.COMPLETED,
                    estimatedMinutes = task.estimatedDurationMinutes.coerceAtLeast(0)
                )
            }
            .sortedWith(compareBy<LockedTaskSummary> { it.isCompleted }.thenBy { it.title.lowercase() })

        val effectiveTarget = prefs.lockedTaskIds.size.coerceAtMost(prefs.dailyTaskTarget.coerceAtLeast(1))
        val completedCount = summaries.count { it.isCompleted }.coerceAtMost(effectiveTarget)
        return LockedTaskProgress(
            tasks = summaries,
            completedCount = completedCount,
            totalTarget = effectiveTarget
        )
    }
    val effectiveTarget = prefs.dailyTaskTarget.coerceAtLeast(1)
    val completedCount = (allTasks.count { it.status == TaskStatus.COMPLETED } - prefs.tasksCompletedAtActivation)
        .coerceIn(0, effectiveTarget)
    return LockedTaskProgress(
        tasks = emptyList(),
        completedCount = completedCount,
        totalTarget = effectiveTarget
    )
}

fun homeSurfaceStateOf(
    prefs: HyperFocusPreferences,
    labels: Map<String, String>,
    systemExempt: Set<String>,
    selfPackage: String,
    nowMillis: Long,
    nowElapsedRealtimeMillis: Long? = null,
    lockedTasks: List<LockedTaskSummary> = emptyList(),
    completedLockedCount: Int = 0,
    totalLockedTarget: Int = 0
): HomeSurfaceState {
    if (!prefs.isActive) return HomeSurfaceState.HandOff
    val seconds = RewardEngine.passSecondsRemaining(prefs, nowMillis)
    val breakActive = UltradianTimeRewardEngine.isBreakPassActive(prefs, nowMillis)
    val isTimed = prefs.sessionMode == HyperFocusSessionMode.TIME_BASED
    val sessionRemaining = if (isTimed) {
        UltradianTimeRewardEngine.computeRemainingSessionSeconds(prefs, nowMillis, nowElapsedRealtimeMillis)
    } else {
        null
    }
    return HomeSurfaceState.Active(
        essentials = renderableEssentials(prefs, systemExempt, selfPackage)
            .map { HomeTile(packageName = it, label = labels[it] ?: it) }
            .sortedBy { it.label.lowercase() },
        passSecondsRemaining = seconds,
        passPackage = if (seconds != null && !breakActive) prefs.activePassPackage else null,
        sessionRemainingSeconds = sessionRemaining,
        isTimeBasedMode = isTimed,
        isBreakPassActive = breakActive,
        lockedTasks = if (isTimed) emptyList() else lockedTasks,
        completedLockedCount = if (isTimed) 0 else completedLockedCount,
        totalLockedTarget = if (isTimed) 0 else totalLockedTarget
    )
}
