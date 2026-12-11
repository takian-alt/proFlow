package com.neuroflow.app.receiver

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.assistant.PopupCategory
import com.neuroflow.app.domain.assistant.PopupHabitTracker
import com.neuroflow.app.domain.assistant.PopupIntelligenceEngine
import com.neuroflow.app.domain.assistant.PopupInteractionOutcome
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.worker.AutonomyNudgeWorker
import com.neuroflow.app.worker.EventReminderWorker
import com.neuroflow.app.worker.FocusWidgetUpdateWorker
import com.neuroflow.app.worker.StreakCheckWorker
import com.neuroflow.app.worker.TaskReminderWorker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Handles 1-tap background action chaining directly from escalated & sticky system notifications:
 * - Reschedule task +1h (updates scheduled/deadline slot, re-schedules alerts, logs RESCHEDULED)
 * - Complete task 1-tap (completes & recurs task, cancels reminders/nudges, logs ACTED)
 * - Escalated snooze (increments retry count, compresses snooze interval, re-enqueues worker)
 * - Snooze event reminder +10m (fast follow-up for imminent events)
 * - Acknowledge sticky alert (cleanly cancels ongoing alert and records interaction)
 */
@AndroidEntryPoint
class PopupNotificationActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var taskRepository: TaskRepository

    @Inject
    lateinit var preferencesDataStore: UserPreferencesDataStore

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, Int.MIN_VALUE)
        if (notificationId != Int.MIN_VALUE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(notificationId)
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                when (action) {
                    ACTION_RESCHEDULE_TASK_1H -> {
                        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@launch
                        val task = taskRepository.getById(taskId) ?: return@launch
                        if (task.status == TaskStatus.ACTIVE) {
                            val newStart = maxOf(now + 60 * 60_000L, (task.scheduledTime ?: now) + 60 * 60_000L)
                            val newDate = startOfLocalDay(newStart)
                            val updated = task.copy(
                                scheduledDate = newDate,
                                scheduledTime = newStart,
                                postponeCount = task.postponeCount + 1,
                                updatedAt = now
                            )
                            taskRepository.update(updated)
                            TaskReminderWorker.scheduleReminder(context, updated, minutesBefore = 15L)
                            FocusWidgetUpdateWorker.enqueueImmediateUpdate(context)
                        }
                        preferencesDataStore.recordPopupInteraction(
                            category = PopupCategory.TASK_DEADLINE,
                            itemId = taskId,
                            outcome = PopupInteractionOutcome.RESCHEDULED,
                            nowMillis = now
                        )
                        preferencesDataStore.recordDistractionFocusReset(taskId = taskId, nowMillis = now)
                        com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
                        com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
                    }

                    ACTION_COMPLETE_TASK -> {
                        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@launch
                        val task = taskRepository.getById(taskId)
                        if (task != null && task.status == TaskStatus.ACTIVE) {
                            taskRepository.completeAndRecur(task, now)
                            TaskReminderWorker.cancelReminder(context, taskId)
                            AutonomyNudgeEngine.cancelNudge(context, taskId)
                            FocusWidgetUpdateWorker.enqueueImmediateUpdate(context)
                        }
                        preferencesDataStore.recordPopupInteraction(
                            category = PopupCategory.TASK_DEADLINE,
                            itemId = taskId,
                            outcome = PopupInteractionOutcome.ACTED,
                            nowMillis = now
                        )
                        preferencesDataStore.recordDistractionFocusReset(taskId = taskId, nowMillis = now)
                        com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
                        com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
                    }

                    ACTION_ESCALATED_SNOOZE_TASK -> {
                        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@launch
                        val category = PopupCategory.fromKey(intent.getStringExtra(EXTRA_POPUP_CATEGORY))
                            ?: PopupCategory.TASK_DEADLINE
                        val prefs = preferencesDataStore.preferencesFlow.first()
                        val prevRetries = PopupHabitTracker.getRetryCount(
                            json = prefs.popupHabitTelemetryJson,
                            category = category,
                            itemId = taskId,
                            nowMillis = now
                        )
                        val nextRetries = prevRetries + 1
                        val assessment = PopupIntelligenceEngine.assessUrgency(
                            prefs = prefs,
                            category = category,
                            itemId = taskId,
                            nowMillis = now,
                            explicitRetryCount = nextRetries
                        )
                        val snoozeMins = intent.getIntExtra(
                            EXTRA_SNOOZE_MINUTES,
                            assessment.suggestedSnoozeMinutes
                        ).coerceIn(5, 60)

                        preferencesDataStore.recordPopupInteraction(
                            category = category,
                            itemId = taskId,
                            outcome = PopupInteractionOutcome.SNOOZED,
                            nowMillis = now,
                            snoozeUntilMillis = now + snoozeMins * 60_000L
                        )

                        if (category == PopupCategory.AUTONOMY_AVOIDANCE) {
                            val req = OneTimeWorkRequestBuilder<AutonomyNudgeWorker>()
                                .setInitialDelay(snoozeMins.toLong(), TimeUnit.MINUTES)
                                .setInputData(workDataOf("taskId" to taskId, "retryCount" to nextRetries))
                                .addTag(AutonomyNudgeEngine.workTag(taskId))
                                .addTag(AutonomyNudgeEngine.globalTag())
                                .build()
                            WorkManager.getInstance(context).enqueueUniqueWork(
                                AutonomyNudgeEngine.uniqueWorkName(taskId),
                                ExistingWorkPolicy.REPLACE,
                                req
                            )
                        } else {
                            val task = taskRepository.getById(taskId)
                            val req = OneTimeWorkRequestBuilder<TaskReminderWorker>()
                                .setInitialDelay(snoozeMins.toLong(), TimeUnit.MINUTES)
                                .setInputData(
                                    workDataOf(
                                        "taskId" to taskId,
                                        "taskTitle" to (task?.title ?: ""),
                                        "minutesBefore" to 0L,
                                        "targetMs" to -1L,
                                        "retryCount" to nextRetries
                                    )
                                )
                                .addTag("task_reminder_$taskId")
                                .addTag("task_reminder_all")
                                .build()
                            WorkManager.getInstance(context).enqueueUniqueWork(
                                "task_reminder_snooze_$taskId",
                                ExistingWorkPolicy.REPLACE,
                                req
                            )
                        }
                    }

                    ACTION_SNOOZE_STREAK_15M -> {
                        val snoozeMins = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, 15).coerceIn(5, 45)
                        val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: "streak_risk"
                        preferencesDataStore.recordPopupInteraction(
                            category = PopupCategory.STREAK_RISK,
                            itemId = itemId,
                            outcome = PopupInteractionOutcome.SNOOZED,
                            nowMillis = now,
                            snoozeUntilMillis = now + snoozeMins * 60_000L
                        )
                        val req = OneTimeWorkRequestBuilder<StreakCheckWorker>()
                            .setInitialDelay(snoozeMins.toLong(), TimeUnit.MINUTES)
                            .build()
                        WorkManager.getInstance(context).enqueueUniqueWork(
                            "streak_check_escalated_followup",
                            ExistingWorkPolicy.REPLACE,
                            req
                        )
                    }

                    ACTION_SNOOZE_EVENT_10M -> {
                        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID) ?: return@launch
                        val snoozeMins = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, 10).coerceIn(5, 30)
                        preferencesDataStore.recordPopupInteraction(
                            category = PopupCategory.EVENT_REMINDER,
                            itemId = reminderId,
                            outcome = PopupInteractionOutcome.SNOOZED,
                            nowMillis = now,
                            snoozeUntilMillis = now + snoozeMins * 60_000L
                        )
                        val req = OneTimeWorkRequestBuilder<EventReminderWorker>()
                            .setInitialDelay(snoozeMins.toLong(), TimeUnit.MINUTES)
                            .setInputData(
                                workDataOf(
                                    "eventReminderId" to reminderId,
                                    "offsetMinutes" to 0L,
                                    "targetMillis" to -1L,
                                    "alertKey" to "snooze_${now}",
                                    "isExactTime" to true
                                )
                            )
                            .addTag("event_reminder_$reminderId")
                            .build()
                        WorkManager.getInstance(context).enqueueUniqueWork(
                            "event_reminder_snooze_$reminderId",
                            ExistingWorkPolicy.REPLACE,
                            req
                        )
                    }

                    ACTION_ACKNOWLEDGE_STICKY -> {
                        val category = PopupCategory.fromKey(intent.getStringExtra(EXTRA_POPUP_CATEGORY))
                            ?: PopupCategory.TASK_DEADLINE
                        val itemId = intent.getStringExtra(EXTRA_ITEM_ID) ?: category.key
                        preferencesDataStore.recordPopupInteraction(
                            category = category,
                            itemId = itemId,
                            outcome = PopupInteractionOutcome.DISMISSED,
                            nowMillis = now
                        )
                    }

                    ACTION_DISTRACTION_DISMISS, ACTION_DISTRACTION_SWIPED_AWAY -> {
                        val isDuolingo = intent.getBooleanExtra(EXTRA_IS_DUOLINGO_TRACK, false)
                        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                        val appliedMins = preferencesDataStore.recordDistractionDismissOrSwipe(
                            isDuolingoTrack = isDuolingo,
                            taskId = taskId,
                            nowMillis = now
                        )
                        com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
                        if (isDuolingo) {
                            // Track 2: schedule compressed Duolingo comeback once short breather expires
                            com.neuroflow.app.worker.DistractionGuardWorker.scheduleEpisodeFollowUp(
                                context = context,
                                delayMinutes = appliedMins.coerceIn(10, 30)
                            )
                        } else {
                            // Track 1 (Anti-Anger): cancel any pending Strike 2 follow-up immediately
                            com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
                        }
                    }

                    ACTION_DISTRACTION_OFF_DUTY_2H -> {
                        preferencesDataStore.setDistractionOffDutyHours(hours = 2, nowMillis = now)
                        com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
                        com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
                    }

                    ACTION_MUTE_URGENT_TASK_TODAY -> {
                        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@launch
                        preferencesDataStore.muteUrgentTaskToday(taskId = taskId, nowMillis = now)
                        com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
                        com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("PopupActionReceiver", "Failed handling notification action $action", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RESCHEDULE_TASK_1H = "com.neuroflow.app.action.POPUP_RESCHEDULE_TASK_1H"
        const val ACTION_COMPLETE_TASK = "com.neuroflow.app.action.POPUP_COMPLETE_TASK"
        const val ACTION_ESCALATED_SNOOZE_TASK = "com.neuroflow.app.action.POPUP_ESCALATED_SNOOZE_TASK"
        const val ACTION_SNOOZE_STREAK_15M = "com.neuroflow.app.action.POPUP_SNOOZE_STREAK_15M"
        const val ACTION_SNOOZE_EVENT_10M = "com.neuroflow.app.action.POPUP_SNOOZE_EVENT_10M"
        const val ACTION_ACKNOWLEDGE_STICKY = "com.neuroflow.app.action.POPUP_ACKNOWLEDGE_STICKY"
        const val ACTION_DISTRACTION_DISMISS = "com.neuroflow.app.action.DISTRACTION_DISMISS"
        const val ACTION_DISTRACTION_SWIPED_AWAY = "com.neuroflow.app.action.DISTRACTION_SWIPED_AWAY"
        const val ACTION_DISTRACTION_OFF_DUTY_2H = "com.neuroflow.app.action.DISTRACTION_OFF_DUTY_2H"
        const val ACTION_MUTE_URGENT_TASK_TODAY = "com.neuroflow.app.action.MUTE_URGENT_TASK_TODAY"

        const val EXTRA_NOTIFICATION_ID = "notificationId"
        const val EXTRA_TASK_ID = "taskId"
        const val EXTRA_REMINDER_ID = "reminderId"
        const val EXTRA_POPUP_CATEGORY = "popupCategory"
        const val EXTRA_ITEM_ID = "itemId"
        const val EXTRA_SNOOZE_MINUTES = "snoozeMinutes"
        const val EXTRA_IS_DUOLINGO_TRACK = "isDuolingoTrack"
    }
}
