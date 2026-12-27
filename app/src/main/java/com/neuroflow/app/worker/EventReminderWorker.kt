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
import com.neuroflow.app.data.local.entity.ReminderAlertSpec
import com.neuroflow.app.data.local.entity.parsedAlertSpecs
import com.neuroflow.app.data.local.entity.resolveEventEpochMillis
import com.neuroflow.app.data.local.entity.resolveTriggerMillis
import com.neuroflow.app.data.local.entity.storageKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

@HiltWorker
class EventReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val eventReminderDao: EventReminderDao,
    private val preferencesDataStore: com.neuroflow.app.data.local.UserPreferencesDataStore
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val reminderId = inputData.getString(KEY_REMINDER_ID) ?: return Result.failure()
            val reminder = eventReminderDao.getById(reminderId) ?: return Result.success()
            if (reminder.isCompleted) return Result.success()

            val alertKey = inputData.getString(KEY_ALERT_KEY)
            val isExactTime = inputData.getBoolean(KEY_IS_EXACT_TIME, false)
            val offsetMinutes = inputData.getLong(KEY_OFFSET_MINUTES, 0L)
            val expectedTargetMs = inputData.getLong(KEY_TARGET_MILLIS, -1L)
            val actualTargetMs = reminder.resolveEventEpochMillis()
            if (!isExactTime && expectedTargetMs > 0L && kotlin.math.abs(actualTargetMs - expectedTargetMs) > 5 * 60_000L) {
                return Result.success()
            }

            val now = System.currentTimeMillis()
            val minsUntil = (actualTargetMs - now) / 60_000L
            val prefs = runCatching {
                preferencesDataStore.preferencesFlow.first()
            }.getOrDefault(com.neuroflow.app.data.local.UserPreferences())

            val title = if (isExactTime) {
                val remainingMinutes = minsUntil.coerceAtLeast(0L)
                if (remainingMinutes >= 15L) {
                    "${reminder.category.displayName} in ${formatLeadTimeLabel(remainingMinutes)}"
                } else {
                    "${reminder.category.displayName} Reminder: ${reminder.title}"
                }
            } else {
                val leadText = formatLeadTimeLabel(offsetMinutes)
                if (offsetMinutes <= 0L) {
                    "${reminder.category.displayName}: ${reminder.title}"
                } else {
                    "${reminder.category.displayName} in $leadText"
                }
            }
            val body = if (reminder.notes.isNotBlank()) {
                "${reminder.title} — ${reminder.notes}"
            } else {
                reminder.title
            }

            val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.EVENT_REMINDER,
                itemId = reminder.id,
                nowMillis = now,
                minutesUntilDeadline = minsUntil
            )

            val activeFocus = com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession.value
            val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
                com.neuroflow.app.presentation.v2.focus.service.FocusService.isFlowChainTransitionActive.value

            if (isFocusRunning) {
                preferencesDataStore.enqueueDeferredPopupAlert(
                    com.neuroflow.app.domain.assistant.DeferredPopupAlert(
                        category = com.neuroflow.app.domain.assistant.PopupCategory.EVENT_REMINDER,
                        itemId = reminder.id,
                        title = title,
                        message = body,
                        urgencyScore = assessment.score,
                        retryCount = assessment.retryCount,
                        primaryActionLabel = "Open Event",
                        actionPayload = reminder.id
                    ),
                    nowMillis = now
                )
            } else {
                showNotification(
                    reminderId = reminder.id,
                    alertKey = alertKey ?: "before_$offsetMinutes",
                    title = title,
                    body = body,
                    prefs = prefs,
                    assessment = assessment
                )
            }
            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.e("EventReminderWorker", "Failed to dispatch event reminder", e)
            Result.failure()
        }
    }

    private fun showNotification(
        reminderId: String,
        alertKey: String,
        title: String,
        body: String,
        prefs: com.neuroflow.app.data.local.UserPreferences,
        assessment: com.neuroflow.app.domain.assistant.PopupUrgencyAssessment
    ) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notificationId = "${reminderId}_$alertKey".hashCode()
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("eventReminderId", reminderId)
            putExtra("notificationId", notificationId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val snoozeMins = assessment.suggestedSnoozeMinutes.coerceAtMost(15)
        val snoozeIntent = Intent(
            applicationContext,
            com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
        ).apply {
            action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_SNOOZE_EVENT_10M
            putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_REMINDER_ID, reminderId)
            putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_SNOOZE_MINUTES, snoozeMins)
        }
        val snoozePi = PendingIntent.getBroadcast(
            applicationContext,
            notificationId + 1,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val channelId = NotificationSoundManager.resolveChannelForAssessment(
            applicationContext,
            prefs,
            NotificationCategory.DEADLINES,
            assessment
        )
        val builder = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .addAction(android.R.drawable.ic_menu_recent_history, "Snooze ${snoozeMins}m", snoozePi)

        if (assessment.stickyNotification) {
            val ackIntent = Intent(
                applicationContext,
                com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
            ).apply {
                action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_ACKNOWLEDGE_STICKY
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(
                    com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_POPUP_CATEGORY,
                    com.neuroflow.app.domain.assistant.PopupCategory.EVENT_REMINDER.key
                )
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_ITEM_ID, reminderId)
            }
            val ackPi = PendingIntent.getBroadcast(
                applicationContext,
                notificationId + 2,
                ackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Acknowledge", ackPi)
        }

        val notification = NotificationSoundManager.applyEscalatedAlertStyle(
            builder,
            applicationContext,
            prefs,
            NotificationCategory.DEADLINES,
            assessment
        ).build()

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
        private const val KEY_ALERT_KEY = "alertKey"
        private const val KEY_IS_EXACT_TIME = "isExactTime"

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
            offsetMinutes > 60L -> "${offsetMinutes / 60L}h ${offsetMinutes % 60L}m"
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
            val specs = reminder.parsedAlertSpecs()
            specs.forEach { spec ->
                val triggerMs = spec.resolveTriggerMillis(targetMs)
                if (triggerMs > nowMillis) {
                    val delayMs = (triggerMs - nowMillis).coerceAtLeast(0L)
                    val alertKey = spec.storageKey()
                    val isExact = spec is ReminderAlertSpec.ExactTime
                    val offsetMin = (spec as? ReminderAlertSpec.BeforeMinutes)?.minutes ?: 0L
                    val uniqueWorkName = "event_reminder_${reminder.id}_$alertKey"
                    val exactArmed = ExactReminderAlarmScheduler.scheduleEventReminder(
                        uniqueWorkName = uniqueWorkName,
                        triggerAtMillis = triggerMs,
                        reminderId = reminder.id,
                        offsetMinutes = offsetMin,
                        targetMillis = targetMs,
                        alertKey = alertKey,
                        isExactTime = isExact
                    )
                    if (exactArmed) {
                        workManager.cancelUniqueWork(uniqueWorkName)
                        return@forEach
                    }

                    val request = OneTimeWorkRequestBuilder<EventReminderWorker>()
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .addTag(tagFor(reminder.id))
                        .addTag("event_reminder_all")
                        .setInputData(
                            workDataOf(
                                KEY_REMINDER_ID to reminder.id,
                                KEY_OFFSET_MINUTES to offsetMin,
                                KEY_TARGET_MILLIS to targetMs,
                                KEY_ALERT_KEY to alertKey,
                                KEY_IS_EXACT_TIME to isExact
                            )
                        )
                        .build()
                    workManager.enqueueUniqueWork(
                        uniqueWorkName,
                        ExistingWorkPolicy.REPLACE,
                        request
                    )
                }
            }
        }

        fun cancelAlerts(workManager: WorkManager, reminderId: String) {
            ExactReminderAlarmScheduler.cancelEventAlertsForReminder(reminderId)
            workManager.cancelAllWorkByTag(tagFor(reminderId))
        }

        private fun tagFor(reminderId: String): String = "event_reminder_$reminderId"
    }
}
