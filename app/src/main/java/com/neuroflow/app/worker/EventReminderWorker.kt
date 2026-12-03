package com.neuroflow.app.worker

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.neuroflow.app.MainActivity
import com.neuroflow.app.data.local.dao.EventReminderDao
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.parsedAlertOffsets
import com.neuroflow.app.data.local.entity.resolveEventEpochMillis
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

@HiltWorker
class EventReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val eventReminderDao: EventReminderDao
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val reminderId = inputData.getString(KEY_REMINDER_ID) ?: return Result.failure()
            val reminder = eventReminderDao.getById(reminderId) ?: return Result.success()
            if (reminder.isCompleted) return Result.success()

            val offsetMinutes = inputData.getLong(KEY_OFFSET_MINUTES, 0L)
            val expectedTargetMs = inputData.getLong(KEY_TARGET_MILLIS, -1L)
            val actualTargetMs = reminder.resolveEventEpochMillis()
            if (expectedTargetMs > 0L && kotlin.math.abs(actualTargetMs - expectedTargetMs) > 5 * 60_000L) {
                return Result.success()
            }

            val leadText = formatLeadTimeLabel(offsetMinutes)
            val title = if (offsetMinutes <= 0L) {
                "${reminder.category.displayName}: ${reminder.title}"
            } else {
                "${reminder.category.displayName} in $leadText"
            }
            val body = if (reminder.notes.isNotBlank()) {
                "${reminder.title} — ${reminder.notes}"
            } else {
                reminder.title
            }

            showNotification(reminderId = reminder.id, offsetMinutes = offsetMinutes, title = title, body = body)
            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.e("EventReminderWorker", "Failed to dispatch event reminder", e)
            Result.failure()
        }
    }

    private fun showNotification(
        reminderId: String,
        offsetMinutes: Long,
        title: String,
        body: String
    ) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notificationId = "${reminderId}_$offsetMinutes".hashCode()
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("eventReminderId", reminderId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_TASKS)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                applicationContext,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            manager.notify(notificationId, notification)
        }
    }

    companion object {
        private const val KEY_REMINDER_ID = "eventReminderId"
        private const val KEY_OFFSET_MINUTES = "offsetMinutes"
        private const val KEY_TARGET_MILLIS = "targetMillis"

        fun formatLeadTimeLabel(offsetMinutes: Long): String = when {
            offsetMinutes <= 0L -> "now"
            offsetMinutes % 10080L == 0L -> {
                val weeks = offsetMinutes / 10080L
                if (weeks == 1L) "1 week" else "$weeks weeks"
            }
            offsetMinutes % 1440L == 0L -> {
                val days = offsetMinutes / 1440L
                if (days == 1L) "1 day" else "$days days"
            }
            offsetMinutes % 60L == 0L -> {
                val hours = offsetMinutes / 60L
                if (hours == 1L) "1 hour" else "$hours hours"
            }
            else -> "$offsetMinutes min"
        }

        fun scheduleAlerts(
            workManager: WorkManager,
            reminder: EventReminderEntity,
            nowMillis: Long = System.currentTimeMillis()
        ) {
            cancelAlerts(workManager, reminder.id)
            if (reminder.isCompleted) return

            val targetMs = reminder.resolveEventEpochMillis()
            if (targetMs <= nowMillis) return

            val offsets = reminder.parsedAlertOffsets().ifEmpty { listOf(0L) }
            offsets.forEach { offsetMin ->
                val triggerMs = targetMs - offsetMin * 60_000L
                if (triggerMs > nowMillis) {
                    val delayMs = (triggerMs - nowMillis).coerceAtLeast(0L)
                    val request = OneTimeWorkRequestBuilder<EventReminderWorker>()
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .addTag(tagFor(reminder.id))
                        .addTag("event_reminder_all")
                        .setInputData(
                            workDataOf(
                                KEY_REMINDER_ID to reminder.id,
                                KEY_OFFSET_MINUTES to offsetMin,
                                KEY_TARGET_MILLIS to targetMs
                            )
                        )
                        .build()
                    workManager.enqueueUniqueWork(
                        "event_reminder_${reminder.id}_$offsetMin",
                        ExistingWorkPolicy.REPLACE,
                        request
                    )
                }
            }
        }

        fun cancelAlerts(workManager: WorkManager, reminderId: String) {
            workManager.cancelAllWorkByTag(tagFor(reminderId))
        }

        private fun tagFor(reminderId: String): String = "event_reminder_$reminderId"
    }
}
