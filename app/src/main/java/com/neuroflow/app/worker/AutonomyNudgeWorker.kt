package com.neuroflow.app.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.neuroflow.app.MainActivity
import com.neuroflow.app.R
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.effectiveReminderTargetMillis
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.receiver.NudgeSnoozeReceiver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class AutonomyNudgeWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = preferencesDataStore.preferencesFlow.first()
        if (!prefs.autonomyNudgeNotificationsEnabled) return Result.success()

        val taskId = inputData.getString("taskId") ?: return Result.success()
        val inputRetryCount = inputData.getInt("retryCount", 0).coerceAtLeast(0)

        // Never interrupt an active Focus session or Flow Chain transition — enqueue for immediate post-Focus flush!
        val activeFocus = com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession.value
        val inFlowChain = com.neuroflow.app.presentation.v2.focus.service.FocusService.isFlowChainTransitionActive.value
        val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) || inFlowChain

        return try {
            val task = taskRepository.getById(taskId)

            // Idempotent: skip if task gone or already started or not active
            if (task == null || task.status != TaskStatus.ACTIVE || task.sessionCount > 0) return Result.success()

            // Skip if task is in the Icebox (Quadrant.ELIMINATE) or waiting for external response
            if (task.quadrant == Quadrant.ELIMINATE || task.waitingFor.isNotBlank()) return Result.success()

            val allActive = taskRepository.getActiveTasks()
            val activeIds = allActive.map { it.id }.toSet()

            // Skip if blocked by unfinished prerequisites
            val isBlockedByPrereq = task.dependsOnTaskIds.isNotBlank() &&
                task.dependsOnTaskIds.split(',')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .any { it in activeIds }
            if (isBlockedByPrereq) return Result.success()

            // Skip if continuation part whose parent or preceding parts are incomplete
            val partNumMatch = Regex("""[#_]part(\d+)""").find(task.id)
            val partNum = partNumMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""\(Part (\d+)/""").find(task.title)?.groupValues?.get(1)?.toIntOrNull()
            val isContinuation = (partNum != null && partNum >= 2) ||
                task.id.contains(Regex("""[#_]part\d+""")) ||
                task.parentTaskId != null
            if (isContinuation) {
                val parentSlug = task.parentTaskId ?: task.id.replace(Regex("""[#_]part\d+.*$"""), "")
                val isParentActive = (task.parentTaskId != null && task.parentTaskId in activeIds) ||
                    (parentSlug != task.id && parentSlug in activeIds)
                val isPart1Active = task.id.replace(Regex("""([#_]part)\d+"""), "$1" + "1") in activeIds
                val isPrecedingPartActive = partNum != null && (1 until partNum).any { prevPart ->
                    task.id.replace(Regex("""([#_]part)\d+"""), "$1$prevPart") in activeIds
                }
                if (isParentActive || isPart1Active || isPrecedingPartActive) return Result.success()
            }

            val now = System.currentTimeMillis()
            val dueAt = task.effectiveReminderTargetMillis()
            // Don't nudge tasks that are clearly in the future. Re-enqueue for the actual due/start time.
            if (dueAt != null && dueAt > now + 10 * 60_000L) {
                runCatching { com.neuroflow.app.domain.engine.AutonomyNudgeEngine.scheduleNudge(appContext, task) }
                return Result.success()
            }
            val dayEnd = com.neuroflow.app.data.local.entity.startOfNextLocalDay(now) - 1
            val sDate = task.effectiveScheduledDateMillis()
            val dEpoch = task.resolveDeadlineEpochMillis(now)

            // Skip unscheduled backlog tasks (no scheduled date and no deadline)
            if (sDate == null && dEpoch == null) return Result.success()

            if ((sDate != null && sDate > dayEnd) ||
                (sDate == null && dEpoch != null && dEpoch > dayEnd)) {
                return Result.success()
            }

            val minsUntilDue = dueAt?.let { (it - now) / 60_000L }
            val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE,
                itemId = task.id,
                nowMillis = now,
                minutesUntilDeadline = minsUntilDue,
                isFrog = task.isFrog,
                priority = task.priority,
                explicitRetryCount = inputRetryCount,
                taskPostponeCount = task.postponeCount
            )

            val escalatedTitle = when {
                assessment.retryCount >= 2 -> "Break the stall (${assessment.retryCount + 1}×): ${task.title}"
                assessment.retryCount == 1 -> "Still waiting on you: ${task.title}"
                else -> appContext.getString(R.string.autonomy_nudge_title)
            }
            val escalatedBody = if (assessment.retryCount >= 1) {
                "\"${task.title}\" has been put off ${assessment.retryCount}× today (${assessment.primaryReasonTag}). Tap 2m Micro-Start to break resistance right now."
            } else {
                appContext.getString(R.string.autonomy_nudge_bigtext_task_pending, task.title) + "\n" +
                    appContext.getString(R.string.autonomy_nudge_bigtext_not_ready) + "\n" +
                    appContext.getString(R.string.autonomy_nudge_bigtext_woop)
            }

            if (isFocusRunning) {
                preferencesDataStore.enqueueDeferredPopupAlert(
                    com.neuroflow.app.domain.assistant.DeferredPopupAlert(
                        category = com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE,
                        itemId = task.id,
                        title = escalatedTitle,
                        message = escalatedBody,
                        urgencyScore = assessment.score,
                        retryCount = assessment.retryCount,
                        primaryActionLabel = "2m Micro-Start",
                        actionPayload = task.id
                    ),
                    nowMillis = now
                )
                return Result.success()
            }

            val notificationId = taskId.hashCode()
            val snoozeMins = assessment.suggestedSnoozeMinutes

            // Escalated compressed snooze — tracks retryCount and tightens interval
            val notReadyPendingIntent = PendingIntent.getBroadcast(
                appContext,
                notificationId + 1,
                Intent(appContext, com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java).apply {
                    action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_ESCALATED_SNOOZE_TASK
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(
                        com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_POPUP_CATEGORY,
                        com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE.key
                    )
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_SNOOZE_MINUTES, snoozeMins)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // "WOOP Unblock" — open MainActivity with WOOP_REFLECT action
            val woopReflectPendingIntent = PendingIntent.getActivity(
                appContext,
                notificationId + 2,
                Intent(appContext, MainActivity::class.java).apply {
                    action = "WOOP_REFLECT"
                    putExtra("taskId", taskId)
                    putExtra("notificationId", notificationId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val contentIntent = Intent(appContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_OPEN_FOCUS"
                putExtra("taskId", taskId)
                putExtra("notificationId", notificationId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                appContext,
                (taskId.hashCode() * 31) xor 0x1F,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val channelId = NotificationSoundManager.resolveChannelForAssessment(
                appContext,
                prefs,
                NotificationCategory.FOCUS,
                assessment
            )
            val builder = NotificationCompat.Builder(appContext, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(escalatedTitle)
                .setContentText(
                    if (assessment.retryCount >= 1) escalatedBody else appContext.getString(R.string.autonomy_nudge_summary)
                )
                .setStyle(NotificationCompat.BigTextStyle().bigText(escalatedBody))
                .setAutoCancel(true)
                .setContentIntent(contentPendingIntent)
                .addAction(android.R.drawable.ic_media_play, "2m Micro-Start", contentPendingIntent)
                .addAction(0, "Snooze ${snoozeMins}m", notReadyPendingIntent)
                .addAction(0, appContext.getString(R.string.autonomy_nudge_action_woop), woopReflectPendingIntent)
            val notification = NotificationSoundManager.applyEscalatedAlertStyle(
                builder,
                appContext,
                prefs,
                NotificationCategory.FOCUS,
                assessment
            ).build()

            NotificationManagerCompat.from(appContext).apply {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        appContext, android.Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    notify(notificationId, notification)
                }
            }

            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.retry()
        }
    }
}
