package com.neuroflow.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.neuroflow.app.worker.EventReminderWorker
import com.neuroflow.app.worker.ExactReminderAlarmScheduler
import com.neuroflow.app.worker.TaskReminderWorker
import com.neuroflow.app.worker.TimeBasedHyperFocusExpiryWorker

/**
 * Fires immediate WorkManager execution when an exact Doze-bypassing alarm triggers.
 * Ensures task reminders, event reminders, and timed HyperFocus expiry execute on time.
 */
class ExactReminderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ExactReminderAlarmScheduler.ACTION_EXACT_REMINDER) return
        val kind = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_KIND) ?: return
        val uniqueWorkName = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_UNIQUE_WORK_NAME)
            ?: return
        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return

        when (kind) {
            ExactReminderAlarmScheduler.KIND_TASK_REMINDER -> {
                val taskId = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_TASK_ID) ?: return
                val taskTitle = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_TASK_TITLE).orEmpty()
                val minutesBefore = intent.getLongExtra(ExactReminderAlarmScheduler.EXTRA_MINUTES_BEFORE, 0L)
                val targetMs = intent.getLongExtra(ExactReminderAlarmScheduler.EXTRA_TARGET_MS, 0L)

                val request = OneTimeWorkRequestBuilder<TaskReminderWorker>()
                    .apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        }
                    }
                    .addTag("task_reminder_$taskId")
                    .addTag("task_reminder_all")
                    .setInputData(
                        workDataOf(
                            "taskId" to taskId,
                            "taskTitle" to taskTitle,
                            "minutesBefore" to minutesBefore,
                            "targetMs" to targetMs
                        )
                    )
                    .build()

                workManager.enqueueUniqueWork(uniqueWorkName, ExistingWorkPolicy.REPLACE, request)
            }

            ExactReminderAlarmScheduler.KIND_EVENT_REMINDER -> {
                val reminderId = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_EVENT_REMINDER_ID) ?: return
                val offsetMinutes = intent.getLongExtra(ExactReminderAlarmScheduler.EXTRA_EVENT_OFFSET_MINUTES, 0L)
                val targetMillis = intent.getLongExtra(ExactReminderAlarmScheduler.EXTRA_EVENT_TARGET_MILLIS, 0L)
                val alertKey = intent.getStringExtra(ExactReminderAlarmScheduler.EXTRA_EVENT_ALERT_KEY).orEmpty()
                val isExactTime = intent.getBooleanExtra(ExactReminderAlarmScheduler.EXTRA_EVENT_IS_EXACT_TIME, false)

                val request = OneTimeWorkRequestBuilder<EventReminderWorker>()
                    .apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        }
                    }
                    .addTag("event_reminder_$reminderId")
                    .addTag("event_reminder_all")
                    .setInputData(
                        workDataOf(
                            "eventReminderId" to reminderId,
                            "offsetMinutes" to offsetMinutes,
                            "targetMillis" to targetMillis,
                            "alertKey" to alertKey,
                            "isExactTime" to isExactTime
                        )
                    )
                    .build()

                workManager.enqueueUniqueWork(uniqueWorkName, ExistingWorkPolicy.REPLACE, request)
            }

            ExactReminderAlarmScheduler.KIND_TIMED_HF_EXPIRY -> {
                val request = OneTimeWorkRequestBuilder<TimeBasedHyperFocusExpiryWorker>()
                    .apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        }
                    }
                    .build()

                workManager.enqueueUniqueWork(uniqueWorkName, ExistingWorkPolicy.REPLACE, request)
            }
        }
    }
}
