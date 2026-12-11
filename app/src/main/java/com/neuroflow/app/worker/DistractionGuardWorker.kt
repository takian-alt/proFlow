package com.neuroflow.app.worker

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.neuroflow.app.MainActivity
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.assistant.DistractionDecision
import com.neuroflow.app.domain.assistant.DistractionGuardEngine
import com.neuroflow.app.domain.assistant.DistractionTrack
import com.neuroflow.app.domain.assistant.DistractionUsageSignal
import com.neuroflow.app.domain.assistant.DuolingoEscalationStage
import com.neuroflow.app.domain.assistant.PopupEscalationTier
import com.neuroflow.app.domain.assistant.PopupUrgencyAssessment
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import com.neuroflow.app.receiver.PopupNotificationActionReceiver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

const val WORK_DISTRACTION_GUARD_PERIODIC = "distraction_guard_periodic"
const val WORK_DISTRACTION_GUARD_FOLLOWUP = "distraction_guard_followup"

/**
 * Shared notification presenter for both Track 1 (Calm Anti-Anger Guard) and Track 2
 * (Duolingo Max 5-Stage Escalation for Urgent & Important tasks).
 * Attaches Android `deleteIntent` so swiping a notification away triggers backoff cleanly.
 */
object DistractionGuardNotifier {

    const val NOTIFICATION_ID_DISTRACTION = 4810

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFICATION_ID_DISTRACTION)
    }

    fun postDecision(
        context: Context,
        prefs: UserPreferences,
        decision: DistractionDecision
    ): Boolean {
        if (!decision.shouldFire) return false
        val task = decision.targetTask
        val isDuolingo = decision.track == DistractionTrack.DUOLINGO_MAX_URGENT
        return postNotification(
            context = context,
            prefs = prefs,
            isDuolingoTrack = isDuolingo,
            stage = decision.stage,
            taskId = task?.id,
            title = decision.title,
            message = decision.message,
            stageBadge = decision.stageBadge,
            sticky = decision.stickyNotification
        )
    }

    fun postDuolingoPreview(
        context: Context,
        prefs: UserPreferences,
        stage: DuolingoEscalationStage,
        sampleTaskTitle: String = "Ship Critical Milestone"
    ): Boolean {
        val copy = DistractionGuardEngine.buildDuolingoCopy(
            stage = stage,
            taskTitle = sampleTaskTitle,
            appLabel = "Instagram",
            elapsedMinutes = stage.stage * 3
        )
        return postNotification(
            context = context,
            prefs = prefs,
            isDuolingoTrack = true,
            stage = stage.stage,
            taskId = null,
            title = copy.title,
            message = copy.message,
            stageBadge = "${copy.badge} · PREVIEW",
            sticky = false
        )
    }

    private fun postNotification(
        context: Context,
        prefs: UserPreferences,
        isDuolingoTrack: Boolean,
        stage: Int,
        taskId: String?,
        title: String,
        message: String,
        stageBadge: String,
        sticky: Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        val notifId = NOTIFICATION_ID_DISTRACTION
        val assessment = PopupUrgencyAssessment(
            score = if (isDuolingoTrack) (65 + stage * 7).coerceAtMost(100) else (48 + stage * 10),
            tier = when {
                isDuolingoTrack && stage >= 3 -> PopupEscalationTier.MODAL_TAKEOVER
                isDuolingoTrack || stage >= 2 -> PopupEscalationTier.ELEVATED_BANNER
                else -> PopupEscalationTier.INLINE_CARD
            },
            retryCount = (stage - 1).coerceAtLeast(0),
            suggestedSnoozeMinutes = if (isDuolingoTrack) {
                DistractionGuardEngine.computeDuolingoCompressedSnoozeMinutes(stage, prefs.duolingoMaxSnoozeCapMinutes)
            } else {
                prefs.distractionDismissBackoffBaseMinutes
            },
            stickyNotification = sticky && prefs.popupStickyCriticalNotificationsEnabled,
            escalatedSoundAndHaptics = isDuolingoTrack || stage >= 2,
            primaryReasonTag = stageBadge
        )

        val category = if (isDuolingoTrack) NotificationCategory.DEADLINES else NotificationCategory.FOCUS
        val channelId = NotificationSoundManager.resolveChannelForAssessment(
            context = context,
            prefs = prefs,
            category = category,
            assessment = assessment
        )

        // Content & Primary 1-tap Focus Launch Intent
        val focusIntent = Intent(context, MainActivity::class.java).apply {
            action = if (!taskId.isNullOrBlank()) "com.procus.ACTION_OPEN_FOCUS" else "com.procus.ACTION_OPEN_SCHEDULE"
            if (!taskId.isNullOrBlank()) putExtra("taskId", taskId)
            putExtra("notificationId", notifId)
            putExtra("fromDistractionGuard", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val focusPendingIntent = PendingIntent.getActivity(
            context,
            notifId + 1,
            focusIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Swipe-Away (`deleteIntent`) -> automatically triggers exponential backoff (Track 1) or compressed breather (Track 2)
        val swipeIntent = Intent(context, PopupNotificationActionReceiver::class.java).apply {
            action = PopupNotificationActionReceiver.ACTION_DISTRACTION_SWIPED_AWAY
            putExtra(PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
            putExtra(PopupNotificationActionReceiver.EXTRA_IS_DUOLINGO_TRACK, isDuolingoTrack)
            if (!taskId.isNullOrBlank()) putExtra(PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
        }
        val swipePendingIntent = PendingIntent.getBroadcast(
            context,
            notifId + 2,
            swipeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(
                if (isDuolingoTrack && stage >= 3) android.R.drawable.ic_dialog_alert
                else android.R.drawable.ic_lock_idle_alarm
            )
            .setContentTitle(title)
            .setContentText(message)
            .setSubText(stageBadge)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(!assessment.stickyNotification)
            .setContentIntent(focusPendingIntent)
            .setDeleteIntent(swipePendingIntent)

        if (isDuolingoTrack) {
            // Track 2: 2m Micro-Start | Reschedule +1h | Compressed Snooze
            builder.addAction(
                android.R.drawable.ic_media_play,
                "2m Micro-Start",
                focusPendingIntent
            )
            if (!taskId.isNullOrBlank()) {
                val rescheduleIntent = Intent(context, PopupNotificationActionReceiver::class.java).apply {
                    action = PopupNotificationActionReceiver.ACTION_RESCHEDULE_TASK_1H
                    putExtra(PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
                    putExtra(PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
                }
                val reschedulePending = PendingIntent.getBroadcast(
                    context,
                    notifId + 3,
                    rescheduleIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "Reschedule +1h", reschedulePending)
            }

            val snoozeMins = assessment.suggestedSnoozeMinutes
            val snoozeIntent = Intent(context, PopupNotificationActionReceiver::class.java).apply {
                action = PopupNotificationActionReceiver.ACTION_DISTRACTION_DISMISS
                putExtra(PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
                putExtra(PopupNotificationActionReceiver.EXTRA_IS_DUOLINGO_TRACK, true)
                if (!taskId.isNullOrBlank()) putExtra(PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
            }
            val snoozePending = PendingIntent.getBroadcast(
                context,
                notifId + 4,
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Snooze ${snoozeMins}m", snoozePending)
        } else {
            // Track 1 (Anti-Anger): Start Focus | Off-Duty 2h | Dismiss (Backoff)
            builder.addAction(
                android.R.drawable.ic_media_play,
                "Start Focus",
                focusPendingIntent
            )
            val offDutyIntent = Intent(context, PopupNotificationActionReceiver::class.java).apply {
                action = PopupNotificationActionReceiver.ACTION_DISTRACTION_OFF_DUTY_2H
                putExtra(PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
            }
            val offDutyPending = PendingIntent.getBroadcast(
                context,
                notifId + 5,
                offDutyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Off-Duty 2h", offDutyPending)

            val dismissIntent = Intent(context, PopupNotificationActionReceiver::class.java).apply {
                action = PopupNotificationActionReceiver.ACTION_DISTRACTION_DISMISS
                putExtra(PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
                putExtra(PopupNotificationActionReceiver.EXTRA_IS_DUOLINGO_TRACK, false)
                if (!taskId.isNullOrBlank()) putExtra(PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
            }
            val dismissPending = PendingIntent.getBroadcast(
                context,
                notifId + 6,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Dismiss", dismissPending)
        }

        val styled = NotificationSoundManager.applyEscalatedAlertStyle(
            builder = builder,
            context = context,
            prefs = prefs,
            category = category,
            assessment = assessment
        ).build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(notifId, styled)
            true
        }.getOrDefault(false)
    }
}

/**
 * Android UsageStatsManager-driven background watchdog for the Zero-Nag Distraction Guard.
 * Reads real foreground dwell time, rapid distracting app switches, screen/lock state, DND, and
 * active Focus sessions to fire ONLY when the user is actively distracted.
 */
@HiltWorker
class DistractionGuardWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = try {
        val prefs = preferencesDataStore.preferencesFlow.first()
        if (!prefs.distractionGuardEnabled) {
            DistractionGuardNotifier.cancel(appContext)
            Result.success()
        } else {
            val now = System.currentTimeMillis()
            val hintedPkg = inputData.getString(KEY_FOREGROUND_PKG_HINT)?.takeIf { it.isNotBlank() }
            val hasUsage = BehavioralSupportService.hasUsagePermission(appContext)
            if (!hasUsage && hintedPkg == null) {
                Result.success()
            } else {
                val distractingPackages = prefs.distractingPackages.ifEmpty {
                    BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES
                }
                val signal = collectLiveUsageSignal(
                    context = appContext,
                    distractingPackages = distractingPackages,
                    foregroundHint = hintedPkg,
                    nowMillis = now
                )
                val activeTasks = taskRepository.getActiveTasks()
                val decision = DistractionGuardEngine.evaluate(
                    prefs = prefs,
                    activeTasks = activeTasks,
                    signal = signal,
                    distractingPackages = distractingPackages,
                    nowMillis = now
                )

                val encoded = DistractionGuardEngine.encodeState(decision.updatedState)
                if (encoded != prefs.distractionGuardStateJson) {
                    preferencesDataStore.updateDistractionGuardState(encoded)
                }

                if (decision.shouldStandDownAndClear) {
                    DistractionGuardNotifier.cancel(appContext)
                    cancelEpisodeFollowUp(appContext)
                } else if (decision.shouldFire) {
                    DistractionGuardNotifier.postDecision(appContext, prefs, decision)
                    decision.nextCheckDelayMinutes?.let { delayMins ->
                        scheduleEpisodeFollowUp(appContext, delayMins)
                    }
                } else if (decision.nextCheckDelayMinutes != null) {
                    scheduleEpisodeFollowUp(appContext, decision.nextCheckDelayMinutes)
                }

                Result.success()
            }
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.w("DistractionGuardWorker", "Evaluation skipped due to transient error", e)
        Result.success()
    }

    companion object {
        const val KEY_FOREGROUND_PKG_HINT = "foregroundPkgHint"

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<DistractionGuardWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_DISTRACTION_GUARD_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun scheduleEpisodeFollowUp(context: Context, delayMinutes: Int) {
            val safeDelay = delayMinutes.coerceIn(1, 30).toLong()
            val request = OneTimeWorkRequestBuilder<DistractionGuardWorker>()
                .setInitialDelay(safeDelay, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_DISTRACTION_GUARD_FOLLOWUP,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun runImmediateCheck(context: Context, foregroundPkgHint: String? = null) {
            val builder = OneTimeWorkRequestBuilder<DistractionGuardWorker>()
            if (!foregroundPkgHint.isNullOrBlank()) {
                builder.setInputData(workDataOf(KEY_FOREGROUND_PKG_HINT to foregroundPkgHint))
            }
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_DISTRACTION_GUARD_FOLLOWUP,
                ExistingWorkPolicy.REPLACE,
                builder.build()
            )
        }

        fun cancelEpisodeFollowUp(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_DISTRACTION_GUARD_FOLLOWUP)
        }

        fun cancelAll(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(WORK_DISTRACTION_GUARD_PERIODIC)
            wm.cancelUniqueWork(WORK_DISTRACTION_GUARD_FOLLOWUP)
            DistractionGuardNotifier.cancel(context)
        }

        fun collectLiveUsageSignal(
            context: Context,
            distractingPackages: Set<String>,
            foregroundHint: String? = null,
            nowMillis: Long = System.currentTimeMillis()
        ): DistractionUsageSignal {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

            val isInteractive = pm?.isInteractive ?: true
            val isLocked = km?.isKeyguardLocked ?: false
            val isDnd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null) {
                nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                    nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            } else {
                false
            }
            val activeFocus = FocusService.activeSession.value
            val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
                FocusService.isFlowChainTransitionActive.value

            var resolvedPkg = foregroundHint
            var dwellMinutes = 0
            var rapidSwitches = 0

            if (BehavioralSupportService.hasUsagePermission(context)) {
                val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                if (usm != null) {
                    val events = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.queryRawUsageEvents(
                        usm = usm,
                        startMillis = nowMillis - com.neuroflow.app.data.usage.UsageTimelineAnalyzer.LIVE_GUARD_LOOKBACK_MS,
                        endMillis = nowMillis
                    )
                    val launchers = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.resolveLauncherPackages(context)
                    val analysis = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.analyzeLiveDistraction(
                        events = events,
                        distractingPackages = distractingPackages,
                        launcherPackages = launchers,
                        ownPackageName = context.packageName,
                        nowMillis = nowMillis,
                        isScreenInteractive = isInteractive,
                        isDeviceLocked = isLocked,
                        foregroundHint = foregroundHint
                    )
                    resolvedPkg = analysis.currentForegroundPackage
                    dwellMinutes = analysis.continuousDwellMinutes
                    rapidSwitches = analysis.recentDistractingSwitches
                }
            }

            val label = resolvedPkg?.let { pkg ->
                runCatching {
                    val appInfo = context.packageManager.getApplicationInfo(pkg, 0)
                    context.packageManager.getApplicationLabel(appInfo).toString()
                }.getOrElse { DistractionGuardEngine.friendlyLabelFromPackage(pkg) }
            }.orEmpty()

            return DistractionUsageSignal(
                foregroundPackage = resolvedPkg,
                foregroundAppLabel = label,
                continuousDwellMinutes = dwellMinutes,
                recentDistractingSwitches = rapidSwitches,
                isScreenInteractive = isInteractive,
                isDeviceLocked = isLocked,
                isDndActive = isDnd,
                isFocusSessionActive = isFocusRunning
            )
        }
    }
}
