package com.neuroflow.app.worker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.neuroflow.app.receiver.ExactReminderAlarmReceiver

/**
 * Upgrades task reminders, event reminders, and timed HyperFocus expiry to Doze-safe
 * `AlarmManager.setExactAndAllowWhileIdle` alarms when exact alarm permission is granted.
 * Seamlessly returns `false` when unavailable so callers fall back to WorkManager.
 */
object ExactReminderAlarmScheduler {
    private const val TAG = "ExactReminderAlarm"

    const val ACTION_EXACT_REMINDER = "com.neuroflow.app.action.EXACT_REMINDER_ALARM"
    const val EXTRA_KIND = "alarm_kind"
    const val EXTRA_UNIQUE_WORK_NAME = "unique_work_name"

    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_TASK_TITLE = "taskTitle"
    const val EXTRA_MINUTES_BEFORE = "minutesBefore"
    const val EXTRA_TARGET_MS = "targetMs"

    const val EXTRA_EVENT_REMINDER_ID = "eventReminderId"
    const val EXTRA_EVENT_OFFSET_MINUTES = "offsetMinutes"
    const val EXTRA_EVENT_TARGET_MILLIS = "targetMillis"
    const val EXTRA_EVENT_ALERT_KEY = "alertKey"
    const val EXTRA_EVENT_IS_EXACT_TIME = "isExactTime"

    const val KIND_TASK_REMINDER = "task_reminder"
    const val KIND_EVENT_REMINDER = "event_reminder"
    const val KIND_TIMED_HF_EXPIRY = "timed_hf_expiry"

    @Volatile
    private var appContext: Context? = null

    fun bindApplicationContext(context: Context) {
        appContext = context.applicationContext
    }

    internal fun boundContext(): Context? = appContext

    fun scheduleTaskReminder(
        uniqueWorkName: String,
        triggerAtMillis: Long,
        taskId: String,
        taskTitle: String,
        minutesBefore: Long,
        targetMs: Long,
        contextOverride: Context? = null
    ): Boolean {
        val ctx = (contextOverride ?: appContext) ?: return false
        val intent = Intent(ctx, ExactReminderAlarmReceiver::class.java).apply {
            action = ACTION_EXACT_REMINDER
            putExtra(EXTRA_KIND, KIND_TASK_REMINDER)
            putExtra(EXTRA_UNIQUE_WORK_NAME, uniqueWorkName)
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_TASK_TITLE, taskTitle)
            putExtra(EXTRA_MINUTES_BEFORE, minutesBefore)
            putExtra(EXTRA_TARGET_MS, targetMs)
        }
        return setExactAlarm(ctx, requestCodeFor(KIND_TASK_REMINDER, uniqueWorkName), triggerAtMillis, intent)
    }

    fun cancelTaskReminder(
        taskId: String,
        contextOverride: Context? = null
    ) {
        val ctx = (contextOverride ?: appContext) ?: return
        listOf(0L, 15L, 30L, 60L, 1440L).forEach { lead ->
            cancelAlarm(ctx, KIND_TASK_REMINDER, "task_reminder_${taskId}_$lead")
        }
    }

    private const val PREFS_NAME = "exact_reminder_alarm_keys"

    fun scheduleEventReminder(
        uniqueWorkName: String,
        triggerAtMillis: Long,
        reminderId: String,
        offsetMinutes: Long,
        targetMillis: Long,
        alertKey: String,
        isExactTime: Boolean,
        contextOverride: Context? = null
    ): Boolean {
        val ctx = (contextOverride ?: appContext) ?: return false
        val intent = Intent(ctx, ExactReminderAlarmReceiver::class.java).apply {
            action = ACTION_EXACT_REMINDER
            putExtra(EXTRA_KIND, KIND_EVENT_REMINDER)
            putExtra(EXTRA_UNIQUE_WORK_NAME, uniqueWorkName)
            putExtra(EXTRA_EVENT_REMINDER_ID, reminderId)
            putExtra(EXTRA_EVENT_OFFSET_MINUTES, offsetMinutes)
            putExtra(EXTRA_EVENT_TARGET_MILLIS, targetMillis)
            putExtra(EXTRA_EVENT_ALERT_KEY, alertKey)
            putExtra(EXTRA_EVENT_IS_EXACT_TIME, isExactTime)
        }
        val armed = setExactAlarm(ctx, requestCodeFor(KIND_EVENT_REMINDER, uniqueWorkName), triggerAtMillis, intent)
        if (armed) {
            recordEventAlarmKey(ctx, reminderId, uniqueWorkName)
        }
        return armed
    }

    fun cancelEventReminder(
        uniqueWorkName: String,
        contextOverride: Context? = null
    ) {
        val ctx = (contextOverride ?: appContext) ?: return
        cancelAlarm(ctx, KIND_EVENT_REMINDER, uniqueWorkName)
    }

    fun cancelEventAlertsForReminder(
        reminderId: String,
        contextOverride: Context? = null
    ) {
        val ctx = (contextOverride ?: appContext) ?: return
        runCatching {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = "event_keys_$reminderId"
            val names = prefs.getStringSet(key, emptySet())?.toSet().orEmpty()
            names.forEach { uniqueWorkName ->
                cancelAlarm(ctx, KIND_EVENT_REMINDER, uniqueWorkName)
            }
            prefs.edit().remove(key).apply()
        }
    }

    private fun recordEventAlarmKey(context: Context, reminderId: String, uniqueWorkName: String) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = "event_keys_$reminderId"
            val next = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
            next.add(uniqueWorkName)
            prefs.edit().putStringSet(key, next).apply()
        }
    }

    fun scheduleTimedHyperFocusExpiry(
        triggerAtMillis: Long,
        contextOverride: Context? = null
    ): Boolean {
        val ctx = (contextOverride ?: appContext) ?: return false
        val uniqueWorkName = TimeBasedHyperFocusExpiryWorker.WORK_NAME
        val intent = Intent(ctx, ExactReminderAlarmReceiver::class.java).apply {
            action = ACTION_EXACT_REMINDER
            putExtra(EXTRA_KIND, KIND_TIMED_HF_EXPIRY)
            putExtra(EXTRA_UNIQUE_WORK_NAME, uniqueWorkName)
        }
        return setExactAlarm(ctx, requestCodeFor(KIND_TIMED_HF_EXPIRY, uniqueWorkName), triggerAtMillis, intent)
    }

    fun cancelTimedHyperFocusExpiry(contextOverride: Context? = null) {
        val ctx = (contextOverride ?: appContext) ?: return
        cancelAlarm(ctx, KIND_TIMED_HF_EXPIRY, TimeBasedHyperFocusExpiryWorker.WORK_NAME)
    }

    internal fun requestCodeFor(kind: String, uniqueWorkName: String): Int =
        ("$kind|$uniqueWorkName".hashCode() and 0x7FFFFFFF)

    private fun setExactAlarm(
        context: Context,
        requestCode: Int,
        triggerAtMillis: Long,
        intent: Intent
    ): Boolean {
        if (triggerAtMillis <= System.currentTimeMillis()) return false
        if (!EcosystemReliabilityHelper.canScheduleExactAlarms(context)) return false
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
            true
        }.onFailure { error ->
            Log.w(TAG, "Exact alarm denied or failed; falling back to WorkManager", error)
        }.getOrDefault(false)
    }

    private fun cancelAlarm(context: Context, kind: String, uniqueWorkName: String) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, ExactReminderAlarmReceiver::class.java).apply {
                action = ACTION_EXACT_REMINDER
            }
            val existing = PendingIntent.getBroadcast(
                context,
                requestCodeFor(kind, uniqueWorkName),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(existing)
            existing.cancel()
        }
    }
}
