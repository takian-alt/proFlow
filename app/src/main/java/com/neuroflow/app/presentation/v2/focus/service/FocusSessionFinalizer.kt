package com.neuroflow.app.presentation.v2.focus.service

import android.app.NotificationManager
import android.content.Context
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfPreviousLocalDay
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.ml.NextUpMlEngine
import com.neuroflow.app.domain.ml.PositiveFeedbackSignal
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.presentation.v2.focus.FocusTimerModeV2
import com.neuroflow.app.worker.FocusWidgetUpdateWorker
import com.neuroflow.app.worker.TaskReminderWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Atomic, idempotent coordinator for closing focus sessions and crediting task/streak stats.
 * Guarantees that concurrent completion or timer expiry across [FocusViewModelV2],
 * [FocusService], and [com.neuroflow.app.presentation.widget.CompleteTaskWidgetAction]
 * never double-credits focus minutes, session counts, or completion streaks.
 */
@Singleton
class FocusSessionFinalizer private constructor(
    private val taskRepository: TaskRepository,
    private val sessionRepository: SessionRepository?,
    private val preferencesDataStore: UserPreferencesDataStore,
    @Suppress("UNUSED_PARAMETER") unused: Unit
) {
    @Inject
    constructor(
        taskRepository: TaskRepository,
        sessionRepository: SessionRepository,
        preferencesDataStore: UserPreferencesDataStore
    ) : this(
        taskRepository = taskRepository,
        sessionRepository = sessionRepository as SessionRepository?,
        preferencesDataStore = preferencesDataStore,
        unused = Unit
    )

    companion object {
        internal fun createForFallback(
            taskRepository: TaskRepository,
            sessionRepository: SessionRepository?,
            preferencesDataStore: UserPreferencesDataStore
        ): FocusSessionFinalizer = FocusSessionFinalizer(
            taskRepository = taskRepository,
            sessionRepository = sessionRepository,
            preferencesDataStore = preferencesDataStore,
            unused = Unit
        )
    }
    private val mutex = Mutex()
    private val finalizedSessionIds = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > 64
    }

    data class FinalizationResult(
        val task: TaskEntity? = null,
        val durationMinutes: Float = 0f,
        val pointsEarned: Int = 0,
        val didCreditSession: Boolean = false,
        val didCompleteTask: Boolean = false
    )

    suspend fun finalize(
        taskId: String,
        markComplete: Boolean,
        now: Long = System.currentTimeMillis(),
        fallbackStartedAt: Long = 0L,
        fallbackAccumulatedPauseMs: Long = 0L,
        fallbackPausedAtMs: Long? = null,
        fallbackIsPaused: Boolean = false,
        fallbackDurationSeconds: Long = 0L,
        fallbackPauseCount: Int = 0,
        fallbackSessionId: String? = null,
        wasSprintAlreadyCompleted: Boolean = false,
        context: Context? = null
    ): FinalizationResult = withContext(NonCancellable + Dispatchers.IO) {
        mutex.withLock {
            var creditedDurationMins = 0f
            var didCreditSession = false

            val openSession = runCatching { sessionRepository?.getOpenSessionForTask(taskId) }.getOrNull()
            if (openSession != null) {
                if (openSession.id !in finalizedSessionIds) {
                    val baseStartedAt = openSession.startedAt.takeIf { it > 0L }
                        ?: fallbackStartedAt.takeIf { it > 0L }
                        ?: now
                    val targetDurationSec = fallbackDurationSeconds.takeIf { it > 0L }
                        ?: FocusTimerModeV2.entries.firstOrNull { it.name == openSession.sessionType }?.durationSeconds
                        ?: 0L
                    val effectiveAccPause = maxOf(fallbackAccumulatedPauseMs, openSession.totalPausedMs)
                    val pauseStart = openSession.pausedAt ?: if (fallbackIsPaused) fallbackPausedAtMs else null
                    val currentPauseMs = if (pauseStart != null) maxOf(0L, now - pauseStart) else 0L
                    val totalPauseMs = (effectiveAccPause + currentPauseMs).coerceAtLeast(0L)
                    val netDurationMs = maxOf(0L, now - baseStartedAt - totalPauseMs)
                    val maxAllowedMins = if (targetDurationSec > 0L) {
                        targetDurationSec / 60f
                    } else {
                        TimeSessionEntity.LIVE_SESSION_CEILING_MINUTES
                    }
                    val durationMins = (netDurationMs / 60000f).coerceIn(1f, maxAllowedMins)
                    val calculatedEndAt = if (targetDurationSec > 0L) {
                        minOf(now, baseStartedAt + (targetDurationSec * 1000L) + totalPauseMs)
                    } else {
                        minOf(now, baseStartedAt + (maxAllowedMins * 60_000L).toLong() + totalPauseMs)
                    }
                    val mergedPauseCount = maxOf(fallbackPauseCount, openSession.pauseResumeCount)
                    sessionRepository?.update(
                        openSession.copy(
                            endedAt = calculatedEndAt,
                            pausedAt = null,
                            totalPausedMs = totalPauseMs,
                            durationMinutes = durationMins,
                            pauseResumeCount = mergedPauseCount
                        )
                    )
                    finalizedSessionIds[openSession.id] = true
                    creditedDurationMins = durationMins
                    didCreditSession = true
                }
            } else if (!wasSprintAlreadyCompleted &&
                fallbackStartedAt > 0L &&
                fallbackSessionId != null &&
                fallbackSessionId !in finalizedSessionIds
            ) {
                val targetDurationSec = fallbackDurationSeconds
                val currentPauseMs = if (fallbackIsPaused && fallbackPausedAtMs != null) {
                    maxOf(0L, now - fallbackPausedAtMs)
                } else 0L
                val totalPauseMs = (fallbackAccumulatedPauseMs + currentPauseMs).coerceAtLeast(0L)
                val netDurationMs = maxOf(0L, now - fallbackStartedAt - totalPauseMs)
                val maxAllowedMins = if (targetDurationSec > 0L) {
                    targetDurationSec / 60f
                } else {
                    TimeSessionEntity.LIVE_SESSION_CEILING_MINUTES
                }
                creditedDurationMins = (netDurationMs / 60000f).coerceIn(1f, maxAllowedMins)
                finalizedSessionIds[fallbackSessionId] = true
                didCreditSession = true
            }

            if (markComplete && context != null) {
                runCatching { AutonomyNudgeEngine.cancelNudge(context, taskId) }
                runCatching { TaskReminderWorker.cancelReminder(context, taskId) }
                runCatching {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(taskId.hashCode())
                }
            }

            val task = runCatching { taskRepository.getById(taskId) }.getOrNull()
            if (!markComplete) {
                var resultTask = task
                if (didCreditSession && task != null) {
                    val finalTracked = task.totalTimeTrackedMinutes + creditedDurationMins
                    val updatedTask = task.copy(
                        totalTimeTrackedMinutes = finalTracked,
                        actualDurationMinutes = finalTracked,
                        sessionCount = task.sessionCount + 1,
                        lastSessionDurationMinutes = creditedDurationMins
                    )
                    taskRepository.update(updatedTask)
                    resultTask = updatedTask

                    val prefsMinutes = max(1, creditedDurationMins.roundToInt())
                    runCatching {
                        preferencesDataStore.updatePreferences { prefs ->
                            val newTotalFocus = prefs.totalFocusMinutes + prefsMinutes
                            val lastActive = prefs.lastActiveDate
                            val todayStart = startOfLocalDay(now)
                            val isNewDay = lastActive < todayStart
                            val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                            val newStreak = when {
                                isConsecutive -> prefs.dailyStreak + 1
                                isNewDay -> 1
                                else -> prefs.dailyStreak
                            }
                            val longest = maxOf(prefs.longestStreak, newStreak)
                            prefs.copy(
                                totalFocusMinutes = newTotalFocus,
                                dailyStreak = newStreak,
                                longestStreak = longest,
                                lastActiveDate = now
                            )
                        }
                    }
                    if (task.id != TaskEntity.TASK_UNTRACKED_FOCUS && creditedDurationMins >= 5f) {
                        recordPositiveMlSafe(
                            task = resultTask ?: task,
                            signal = PositiveFeedbackSignal.FOCUS_DWELL_DEEP,
                            nowMillis = now
                        )
                    }
                }
                if (context != null) {
                    runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
                }
                flushDeferredPopupsAfterFocus(now = now, context = context)
                return@withContext FinalizationResult(
                    task = resultTask,
                    durationMinutes = creditedDurationMins,
                    pointsEarned = 0,
                    didCreditSession = didCreditSession,
                    didCompleteTask = false
                )
            }

            // markComplete == true
            val isUntracked = taskId == TaskEntity.TASK_UNTRACKED_FOCUS
            if (isUntracked && task != null) {
                val addedMins = if (didCreditSession) creditedDurationMins else 0f
                val finalTracked = task.totalTimeTrackedMinutes + addedMins
                val updatedUntracked = task.copy(
                    status = TaskStatus.ACTIVE,
                    completedAt = null,
                    totalTimeTrackedMinutes = finalTracked,
                    actualDurationMinutes = finalTracked,
                    sessionCount = task.sessionCount + (if (didCreditSession) 1 else 0),
                    lastSessionDurationMinutes = if (didCreditSession) creditedDurationMins else task.lastSessionDurationMinutes,
                    updatedAt = now
                )
                taskRepository.update(updatedUntracked)
                val prefsFocusIncrement = if (didCreditSession) max(1, creditedDurationMins.roundToInt()) else 0
                if (prefsFocusIncrement > 0) {
                    runCatching {
                        preferencesDataStore.updatePreferences { prefs ->
                            val newTotalFocus = prefs.totalFocusMinutes + prefsFocusIncrement
                            val lastActive = prefs.lastActiveDate
                            val todayStart = startOfLocalDay(now)
                            val isNewDay = lastActive < todayStart
                            val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                            val newStreak = when {
                                isConsecutive -> prefs.dailyStreak + 1
                                isNewDay -> 1
                                else -> prefs.dailyStreak
                            }
                            val longest = maxOf(prefs.longestStreak, newStreak)
                            prefs.copy(
                                totalFocusMinutes = newTotalFocus,
                                dailyStreak = newStreak,
                                longestStreak = longest,
                                lastActiveDate = now
                            )
                        }
                    }
                }
                if (context != null) {
                    runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
                }
                flushDeferredPopupsAfterFocus(now = now, context = context)
                return@withContext FinalizationResult(
                    task = updatedUntracked,
                    durationMinutes = creditedDurationMins,
                    pointsEarned = 0,
                    didCreditSession = didCreditSession,
                    didCompleteTask = false
                )
            }

            if (task != null && task.status != TaskStatus.COMPLETED) {
                val addedMins = if (didCreditSession) creditedDurationMins else 0f
                val finalTracked = task.totalTimeTrackedMinutes + addedMins
                val est = TaskBlockPlan.plannedMinutes(task).toFloat()
                val mape = if (est > 0f) abs(finalTracked - est) / est else null
                val smape = if (est > 0f || finalTracked > 0f) {
                    (2f * abs(finalTracked - est)) / (est + finalTracked)
                } else null
                val points = 50 + (if (task.isFrog) 50 else 0) + (task.impactScore / 2)

                val taskToComplete = task.copy(
                    totalTimeTrackedMinutes = finalTracked,
                    actualDurationMinutes = finalTracked,
                    sessionCount = task.sessionCount + (if (didCreditSession) 1 else 0),
                    lastSessionDurationMinutes = if (didCreditSession) creditedDurationMins else task.lastSessionDurationMinutes,
                    estimationErrorMape = mape,
                    estimationErrorSmape = smape,
                    focusModePoints = points
                )
                taskRepository.completeAndRecur(taskToComplete, now)
                val finalSnapshot = runCatching { taskRepository.getById(taskId) }.getOrNull()
                    ?: taskToComplete.copy(status = TaskStatus.COMPLETED, completedAt = now)

                val prefsFocusIncrement = if (didCreditSession) max(1, creditedDurationMins.roundToInt()) else 0
                runCatching {
                    preferencesDataStore.updatePreferences { prefs ->
                        val newTotalFocus = prefs.totalFocusMinutes + prefsFocusIncrement
                        val newCompleted = prefs.totalTasksCompleted + 1
                        val lastActive = prefs.lastActiveDate
                        val todayStart = startOfLocalDay(now)
                        val isNewDay = lastActive < todayStart
                        val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                        val newStreak = when {
                            isConsecutive -> prefs.dailyStreak + 1
                            isNewDay -> 1
                            else -> prefs.dailyStreak
                        }
                        val longest = maxOf(prefs.longestStreak, newStreak)
                        prefs.copy(
                            totalFocusMinutes = newTotalFocus,
                            totalTasksCompleted = newCompleted,
                            lastActiveDate = now,
                            dailyStreak = newStreak,
                            longestStreak = longest
                        )
                    }
                }
                recordPositiveMlSafe(
                    task = finalSnapshot,
                    signal = PositiveFeedbackSignal.TASK_COMPLETED,
                    nowMillis = now
                )
                if (context != null) {
                    runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
                }
                flushDeferredPopupsAfterFocus(now = now, context = context)
                return@withContext FinalizationResult(
                    task = finalSnapshot,
                    durationMinutes = creditedDurationMins,
                    pointsEarned = points,
                    didCreditSession = didCreditSession,
                    didCompleteTask = true
                )
            } else {
                val didComplete = if (task == null) {
                    runCatching { taskRepository.markTaskCompleted(taskId, now) }.getOrDefault(false)
                } else false
                val prefsFocusIncrement = if (didCreditSession) max(1, creditedDurationMins.roundToInt()) else 0
                if (didComplete || prefsFocusIncrement > 0) {
                    runCatching {
                        preferencesDataStore.updatePreferences { prefs ->
                            val newTotalFocus = prefs.totalFocusMinutes + prefsFocusIncrement
                            val newCompleted = prefs.totalTasksCompleted + if (didComplete) 1 else 0
                            val lastActive = prefs.lastActiveDate
                            val todayStart = startOfLocalDay(now)
                            val isNewDay = lastActive < todayStart
                            val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                            val newStreak = when {
                                isConsecutive -> prefs.dailyStreak + 1
                                isNewDay -> 1
                                else -> prefs.dailyStreak
                            }
                            val longest = maxOf(prefs.longestStreak, newStreak)
                            prefs.copy(
                                totalFocusMinutes = newTotalFocus,
                                totalTasksCompleted = newCompleted,
                                lastActiveDate = now,
                                dailyStreak = newStreak,
                                longestStreak = longest
                            )
                        }
                    }
                }
                if (context != null) {
                    runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
                }
                flushDeferredPopupsAfterFocus(now = now, context = context)
                return@withContext FinalizationResult(
                    task = task,
                    durationMinutes = creditedDurationMins,
                    pointsEarned = task?.focusModePoints ?: 0,
                    didCreditSession = didCreditSession,
                    didCompleteTask = didComplete
                )
            }
        }
    }

    private suspend fun flushDeferredPopupsAfterFocus(now: Long, context: Context?) {
        // Completing a Focus session resets Distraction Guard anti-anger & Duolingo backoff counters cleanly
        runCatching {
            preferencesDataStore.recordDistractionFocusReset(taskId = null, nowMillis = now)
        }
        if (context != null) {
            runCatching { com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context) }
        }
        runCatching {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val queued = com.neuroflow.app.domain.assistant.DeferredPopupQueueCodec.parseWithDecay(
                json = prefs.deferredPopupQueueJson,
                prefs = prefs,
                nowMillis = now
            )
            if (queued.isEmpty()) return@runCatching
            preferencesDataStore.markFocusEndedFlushPending(now)

            val top = queued.first()
            val topAgeMins = ((now - top.enqueuedAtMillis) / 60_000L).coerceAtLeast(0L)
            if (context != null && top.urgencyScore >= 75) {
                val canNotify = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!canNotify) return@runCatching

                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return@runCatching
                val extraCount = (queued.size - 1).coerceAtLeast(0)
                val title = if (extraCount > 0) {
                    "Held During Focus (+$extraCount more): ${top.title}"
                } else {
                    "Held During Focus: ${top.title}"
                }
                val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                    prefs = prefs,
                    category = top.category,
                    itemId = top.itemId,
                    nowMillis = now,
                    explicitRetryCount = top.retryCount,
                    alertAgeMinutes = topAgeMins
                )
                if (assessment.isStaleExpired) return@runCatching
                val channelId = com.neuroflow.app.worker.NotificationSoundManager.resolveChannelForAssessment(
                    context = context,
                    prefs = prefs,
                    category = com.neuroflow.app.worker.NotificationCategory.DEADLINES,
                    assessment = assessment
                )
                val openIntent = android.content.Intent(context, com.neuroflow.app.MainActivity::class.java).apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("notificationId", 9810)
                    if (top.category == com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE ||
                        top.category == com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE
                    ) {
                        putExtra("focusTaskId", top.itemId)
                    }
                }
                val pi = android.app.PendingIntent.getActivity(
                    context,
                    9810,
                    openIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val builder = androidx.core.app.NotificationCompat.Builder(context, channelId)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(top.message)
                    .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(top.message))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .addAction(android.R.drawable.ic_media_play, top.primaryActionLabel, pi)
                val notification = com.neuroflow.app.worker.NotificationSoundManager.applyEscalatedAlertStyle(
                    builder = builder,
                    context = context,
                    prefs = prefs,
                    category = com.neuroflow.app.worker.NotificationCategory.DEADLINES,
                    assessment = assessment
                ).build()
                manager.notify(9810, notification)
            }
        }
    }

    private suspend fun recordPositiveMlSafe(
        task: TaskEntity,
        signal: PositiveFeedbackSignal,
        nowMillis: Long
    ) {
        if (task.id == TaskEntity.TASK_UNTRACKED_FOCUS) return
        runCatching {
            val hour = java.time.Instant.ofEpochMilli(nowMillis)
                .atZone(java.time.ZoneId.systemDefault())
                .hour
            val phase = when (hour) {
                in 8..12 -> EnergyPhase.PEAK
                in 13..15 -> EnergyPhase.TROUGH
                in 16..18 -> EnergyPhase.REBOUND
                in 19..23, in 0..4 -> EnergyPhase.WIND_DOWN
                else -> EnergyPhase.MORNING_RAMP
            }
            val approxEnergy = when (phase) {
                EnergyPhase.PEAK, EnergyPhase.SURGE -> 78
                EnergyPhase.REBOUND, EnergyPhase.RECOVERY -> 64
                EnergyPhase.MORNING_RAMP -> 58
                EnergyPhase.TROUGH, EnergyPhase.DIP -> 42
                EnergyPhase.WIND_DOWN, EnergyPhase.INERTIA -> 32
                EnergyPhase.CRASH, EnergyPhase.RECOVERY_NEEDED -> 25
            }
            preferencesDataStore.updatePreferences { prefs ->
                val state = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, nowMillis)
                val ctxSnapshot = com.neuroflow.app.domain.ml.MlContextSnapshot(
                    activeWorkContext = com.neuroflow.app.domain.ml.WorkContextPreset.fromName(prefs.activeWorkContextPreset)
                )
                val updated = NextUpMlEngine.recordPositive(
                    mlState = state,
                    task = task,
                    signal = signal,
                    availableEnergy = approxEnergy,
                    phase = phase,
                    moodJson = prefs.dailyWillpowerMoodJson,
                    nowMillis = nowMillis,
                    wakeHour = prefs.wakeUpHour,
                    contextSnapshot = ctxSnapshot
                )
                prefs.copy(nextUpMlStateJson = NextUpMlEngine.serializeState(updated))
            }
        }
    }
}
