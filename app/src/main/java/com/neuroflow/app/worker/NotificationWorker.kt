package com.neuroflow.app.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.neuroflow.app.MainActivity
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.effectiveReminderTargetMillis
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfPreviousLocalDay
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.scheduler.determineCategory
import com.neuroflow.app.domain.service.ChronotypeProfile
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

const val CHANNEL_TASKS = "tasks"
const val CHANNEL_FOCUS = "focus"
const val CHANNEL_DAILY = "daily_plan"
const val CHANNEL_RECOVERY = "energy_recovery"
const val WORK_DAILY_PLAN = "daily_plan"
const val WORK_STREAK_CHECK = "streak_check"
const val WORK_DEADLINE_ESCALATION = "deadline_escalation"
const val WORK_ENERGY_RECOVERY = "energy_recovery_check"

internal data class NotificationWorkerPlan(
    val dailyPlanEnabled: Boolean,
    val dailyPlanDelayMs: Long,
    val streakEnabled: Boolean,
    val streakDelayMs: Long,
    val escalationEnabled: Boolean,
    val energyRecoveryEnabled: Boolean = false,
    val proactiveWellnessNudgesEnabled: Boolean = false
)

internal fun delayUntilHour(hour: Int, nowMillis: Long = System.currentTimeMillis()): Long {
    val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val target = Calendar.getInstance().apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    if (target.before(now)) target.add(Calendar.DAY_OF_YEAR, 1)
    return target.timeInMillis - now.timeInMillis
}

internal fun buildNotificationWorkerPlan(
    prefs: UserPreferences,
    nowMillis: Long = System.currentTimeMillis()
): NotificationWorkerPlan {
    return NotificationWorkerPlan(
        dailyPlanEnabled = prefs.dailyPlanNotificationsEnabled,
        dailyPlanDelayMs = delayUntilHour(prefs.dailyPlanNotificationHour, nowMillis),
        streakEnabled = prefs.streakNotificationsEnabled,
        streakDelayMs = delayUntilHour(prefs.streakCheckNotificationHour, nowMillis),
        escalationEnabled = prefs.deadlineEscalationNotificationsEnabled,
        energyRecoveryEnabled = prefs.energyRecoveryAlertsEnabled,
        proactiveWellnessNudgesEnabled = prefs.wellnessNudgesEnabled
    )
}

private const val WORKER_SCHEDULE_PREFS = "neuroflow_worker_schedule_sig"
private const val KEY_DAILY_SIG = "sig_daily"
private const val KEY_STREAK_SIG = "sig_streak"
private const val KEY_ESCALATION_SIG = "sig_escalation"

fun scheduleNotificationWorkers(context: Context, prefs: UserPreferences) {
    val workManager = WorkManager.getInstance(context)
    val plan = buildNotificationWorkerPlan(prefs)
    val sigStore = runCatching {
        context.getSharedPreferences(WORKER_SCHEDULE_PREFS, Context.MODE_PRIVATE)
    }.getOrNull()

    // Zero-Nag Purge: actively cancel legacy fixed-time & periodic routine nag workers so the brain
    // never habituates to 7 AM / 9 PM or unprompted periodic wellness/recovery/autonomy pings.
    workManager.cancelUniqueWork(WORK_DAILY_PLAN)
    workManager.cancelUniqueWork(WORK_STREAK_CHECK)
    workManager.cancelUniqueWork(WORK_ENERGY_RECOVERY)
    EnergyRecoveryNotificationWorker.cancelRecoveryNotification(context)
    ProactiveWellnessNotificationService.cancelAllWork(context)
    com.neuroflow.app.domain.engine.AutonomyNudgeEngine.cancelAll(workManager)
    sigStore?.edit()
        ?.putString(KEY_DAILY_SIG, "false:${prefs.dailyPlanNotificationHour}")
        ?.putString(KEY_STREAK_SIG, "false:${prefs.streakCheckNotificationHour}")
        ?.apply()

    // Keep explicit hard deadline escalation active when enabled
    val escalationSig = "${plan.escalationEnabled}"
    val prevEscalationSig = sigStore?.getString(KEY_ESCALATION_SIG, null)
    if (plan.escalationEnabled) {
        val escalationRequest = PeriodicWorkRequestBuilder<DeadlineEscalationWorker>(4, TimeUnit.HOURS).build()
        val policy = if (prevEscalationSig == escalationSig) {
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
        }
        workManager.enqueueUniquePeriodicWork(WORK_DEADLINE_ESCALATION, policy, escalationRequest)
    } else {
        workManager.cancelUniqueWork(WORK_DEADLINE_ESCALATION)
    }
    sigStore?.edit()?.putString(KEY_ESCALATION_SIG, escalationSig)?.apply()

    // Arm or cancel the UsageStatsManager-driven Zero-Nag Distraction Guard watchdog
    if (prefs.distractionGuardEnabled) {
        DistractionGuardWorker.schedulePeriodic(context)
    } else {
        DistractionGuardWorker.cancelAll(context)
    }
}

fun createNotificationChannels(
    context: Context,
    prefs: UserPreferences = UserPreferences()
) {
    NotificationSoundManager.syncChannels(context, prefs)
}

@HiltWorker
class DailyPlanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val taskSchedulerService: com.neuroflow.app.domain.service.TaskSchedulerService,
    private val circadianEnergyService: com.neuroflow.app.domain.service.CircadianEnergyService,
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val prefs = preferencesDataStore.preferencesFlow.first()
        if (!prefs.dailyPlanNotificationsEnabled) Result.success()
        else {
            val tasks = taskRepository.getActiveTasks()
            val nowMillis = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val dayStart = startOfLocalDay(nowMillis)
            val dayEnd = com.neuroflow.app.data.local.entity.startOfNextLocalDay(dayStart) - 1
            val allKnownTasks = runCatching { taskRepository.getAllTasks() }.getOrDefault(emptyList())
            val completedIds = allKnownTasks.filter { it.status == TaskStatus.COMPLETED }.map { it.id }.toSet()
            val activeTaskIds = tasks.map { it.id }.toSet()
            val candidateTasks = tasks.filter { task ->
                val sDate = task.effectiveScheduledDateMillis()
                val dDate = task.resolveDeadlineEpochMillis()
                val scheduledStart = task.resolveScheduledEpochMillis()
                val isScheduledInFuture = scheduledStart != null && scheduledStart > dayEnd
                val isNotFuture = !isScheduledInFuture && (
                    (sDate != null && sDate <= dayEnd) ||
                    (sDate == null && (dDate == null || dDate <= dayEnd))
                )
                val parentMet = task.parentTaskId == null || task.parentTaskId in completedIds
                val dependenciesMet = parentMet && (task.dependsOnTaskIds.isBlank() ||
                    task.dependsOnTaskIds.split(",").map { it.trim() }.filter { it.isNotBlank() }.all { it in completedIds })
                val partNumMatch = Regex("""[#_]part(\d+)""").find(task.id)
                val partNum = partNumMatch?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("""\(Part (\d+)/""").find(task.title)?.groupValues?.get(1)?.toIntOrNull()
                val isContinuation = (partNum != null && partNum >= 2) ||
                    task.id.contains(Regex("""[#_]part\d+""")) ||
                    task.parentTaskId != null
                val isPartBlocked = if (!isContinuation) {
                    false
                } else {
                    val parentSlug = task.parentTaskId ?: task.id.replace(Regex("""[#_]part\d+.*$"""), "")
                    val isParentActive = (task.parentTaskId != null && task.parentTaskId in activeTaskIds) ||
                        (parentSlug != task.id && parentSlug in activeTaskIds)
                    val isPart1Active = task.id.replace(Regex("""([#_]part)\d+"""), "$1" + "1") in activeTaskIds
                    val isPrecedingPartActive = partNum != null && (1 until partNum).any { prevPart ->
                        task.id.replace(Regex("""([#_]part)\d+"""), "$1$prevPart") in activeTaskIds
                    }
                    isParentActive || isPart1Active || isPrecedingPartActive
                }
                task.status == TaskStatus.ACTIVE &&
                    task.quadrant != com.neuroflow.app.domain.model.Quadrant.ELIMINATE &&
                    !isPartBlocked &&
                    task.waitingFor.isBlank() &&
                    isNotFuture &&
                    dependenciesMet
            }
            val baseWakeMillis = ScheduleAutoTasksWorker.calculateWakeTimeMillis(nowMillis, prefs.wakeUpHour, zoneId)
            val sleepSignal = sleepTelemetryRepository?.getLatestNormalizedSleep(
                baseWakeMillis = baseWakeMillis,
                baseSleepMinutes = 480.0
            )
            val wakeTimeMillis = sleepSignal?.normalizedWakeTimeMillis ?: baseWakeMillis
            val sleepMinutes = sleepSignal?.blendedDurationMinutes?.roundToInt()?.coerceIn(60, 960) ?: 480
            val naps = sleepSignal?.daytimeNaps ?: emptyList()
            val chronotype = ChronotypeProfile.fromString(prefs.quizChronotype ?: prefs.manualChronotype)

            val snapshot = circadianEnergyService.evaluateSnapshot(
                timestampMillis = nowMillis,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepMinutes,
                continuousActiveFocusMinutes = 0,
                zoneId = zoneId,
                naps = naps,
                chronotype = chronotype
            )

            val priorityWeights = com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.toPriorityWeights(prefs)
            val schedulableMap = candidateTasks.associate { task ->
                task.id to com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.toSchedulableTask(
                    task = task,
                    allContextTasks = candidateTasks,
                    dayStartMillis = dayStart,
                    usePlannedBlockForScoring = true
                )
            }
            val dependentCounts = com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.computeDependentCounts(
                schedulableMap.values.toList()
            )
            val topTasks = candidateTasks.map { task ->
                val schedulable = schedulableMap[task.id]!!
                val depCount = dependentCounts[task.id] ?: 0
                val score = if (priorityWeights == com.neuroflow.app.domain.service.PriorityWeightProfile.DEFAULT && depCount == 0) {
                    taskSchedulerService.evaluateTaskScore(schedulable, snapshot).totalScore
                } else {
                    taskSchedulerService.evaluateTaskScoreWithFatigue(
                        task = schedulable,
                        snapshot = snapshot,
                        dependentCount = depCount,
                        weights = priorityWeights,
                        referenceNowMillis = nowMillis
                    ).totalScore
                }
                task to score
            }.sortedByDescending { it.second }.take(3).map { it.first }

            if (topTasks.isNotEmpty()) {
                val taskNames = topTasks.joinToString(", ") { it.title }
                val countText = if (topTasks.size == 1) "top task" else "top ${topTasks.size} tasks"
                showNotification(
                    "Your top tasks today",
                    "Your $countText: $taskNames. Tap to confirm.",
                    prefs,
                    topTaskId = topTasks.first().id
                )
            } else {
                val presetName = com.neuroflow.app.domain.flow.FlowPresetEngine
                    .resolvePresetById(emptyList(), prefs.activePresetId).name
                val peakLabel = "${formatHourShort(prefs.peakEnergyStart)}–${formatHourShort(prefs.peakEnergyEnd)}"
                showNotification(
                    "Morning Wave Brief · $presetName",
                    "Predicted peak window: $peakLabel (energy ${snapshot.usableEnergy}%). Tap to launch a 2m Quick Flow or plan your wave.",
                    prefs,
                    launchAction = "com.procus.ACTION_START_QUICK_FLOW"
                )
            }
            Result.success()
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.e("NotificationWorker", "DailyPlanWorker failed", e)
        Result.failure()
    }

    private fun showNotification(
        title: String,
        message: String,
        prefs: UserPreferences,
        launchAction: String = "com.procus.ACTION_OPEN_SCHEDULE",
        topTaskId: String? = null
    ) {
        try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = NotificationSoundManager.ensureChannelForCategory(
                applicationContext,
                prefs,
                NotificationCategory.CHECK_INS
            )
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                action = launchAction
                putExtra("notificationId", NOTIFICATION_ID_DAILY_PLAN)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                NOTIFICATION_ID_DAILY_PLAN,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
            if (!topTaskId.isNullOrBlank()) {
                val startTopIntent = Intent(applicationContext, MainActivity::class.java).apply {
                    action = "com.procus.ACTION_OPEN_FOCUS"
                    putExtra("taskId", topTaskId)
                    putExtra("notificationId", NOTIFICATION_ID_DAILY_PLAN)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val startTopPi = PendingIntent.getActivity(
                    applicationContext,
                    NOTIFICATION_ID_DAILY_PLAN + 1,
                    startTopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_media_play, "Start Top Task", startTopPi)
            }
            val notification = NotificationSoundManager.applyAlertStyle(
                builder,
                applicationContext,
                prefs,
                NotificationCategory.CHECK_INS
            ).build()
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    applicationContext, android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                manager.notify(NOTIFICATION_ID_DAILY_PLAN, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("NotificationWorker", "Failed to dispatch daily plan notification", e)
        }
    }

    private fun formatHourShort(hour: Int): String {
        val h = ((hour % 24) + 24) % 24
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    companion object {
        private const val NOTIFICATION_ID_DAILY_PLAN = 10_000
    }
}

@HiltWorker
class StreakCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        var prefs = preferencesDataStore.preferencesFlow.first()
        val today = startOfLocalDay(System.currentTimeMillis())
        val yesterday = startOfPreviousLocalDay(today)

        val completedTasks = taskRepository.getCompletedTasks()
        val completedToday = completedTasks.any { task ->
            task.completedAt != null && task.completedAt >= today
        }

        val completedYesterday = completedTasks.any { task ->
            val comp = task.completedAt ?: return@any false
            comp in yesterday until today
        }

        val activeRecently = prefs.lastActiveDate >= yesterday

        if (!completedToday && !completedYesterday && !activeRecently && prefs.dailyStreak > 0) {
            preferencesDataStore.updatePreferences { it.copy(dailyStreak = 0) }
            prefs = prefs.copy(dailyStreak = 0)
        }

        val activeTasks = taskRepository.getActiveTasks()
        val nowMs = System.currentTimeMillis()
        val activeFocus = com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession.value
        val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
            com.neuroflow.app.presentation.v2.focus.service.FocusService.isFlowChainTransitionActive.value

        if (prefs.streakNotificationsEnabled && !completedToday) {
            if (prefs.dailyStreak > 0 && activeTasks.isNotEmpty()) {
                val quickTask = activeTasks.minByOrNull { it.estimatedDurationMinutes } ?: activeTasks.first()
                val streakItemId = "streak_${com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(nowMs)}"
                val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                    prefs = prefs,
                    category = com.neuroflow.app.domain.assistant.PopupCategory.STREAK_RISK,
                    itemId = streakItemId,
                    nowMillis = nowMs,
                    streakDaysAtRisk = prefs.dailyStreak
                )
                val title = "Streak at risk! 🔥 (${prefs.dailyStreak}d)"
                val message = "Your ${prefs.dailyStreak}-day streak ends tonight. Knock out \"${quickTask.title}\" now to save it."
                if (isFocusRunning) {
                    preferencesDataStore.enqueueDeferredPopupAlert(
                        com.neuroflow.app.domain.assistant.DeferredPopupAlert(
                            category = com.neuroflow.app.domain.assistant.PopupCategory.STREAK_RISK,
                            itemId = streakItemId,
                            title = title,
                            message = message,
                            urgencyScore = assessment.score,
                            retryCount = assessment.retryCount,
                            primaryActionLabel = "Save Streak Now",
                            actionPayload = quickTask.id
                        ),
                        nowMillis = nowMs
                    )
                } else {
                    showNotification(
                        title = title,
                        message = message,
                        prefs = prefs,
                        launchAction = "com.procus.ACTION_OPEN_FOCUS",
                        targetTaskId = quickTask.id,
                        assessment = assessment,
                        streakItemId = streakItemId
                    )
                }
            } else if (prefs.dailyStreak == 0 && !isFocusRunning) {
                val cooldownStore = runCatching {
                    applicationContext.getSharedPreferences(WORKER_SCHEDULE_PREFS, Context.MODE_PRIVATE)
                }.getOrNull()
                val lastRecoveryMs = cooldownStore?.getLong(KEY_LAST_RECOVERY_KICKOFF_MS, 0L) ?: 0L
                val canPromptRecovery = (nowMs - lastRecoveryMs) >= RECOVERY_KICKOFF_COOLDOWN_MS
                if (canPromptRecovery) {
                    val launchAction = if (activeTasks.isNotEmpty()) {
                        "com.procus.ACTION_OPEN_FOCUS"
                    } else {
                        "com.procus.ACTION_START_QUICK_FLOW"
                    }
                    showNotification(
                        "Fresh wave today",
                        "Start a calm 2-minute kickoff to build fresh momentum—no guilt, just one small win.",
                        prefs,
                        launchAction = launchAction
                    )
                    cooldownStore?.edit()?.putLong(KEY_LAST_RECOVERY_KICKOFF_MS, nowMs)?.apply()
                }
            }
        }

        Result.success()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.e("NotificationWorker", "StreakCheckWorker failed", e)
        Result.failure()
    }

    private fun showNotification(
        title: String,
        message: String,
        prefs: UserPreferences,
        launchAction: String = "com.procus.ACTION_OPEN_FOCUS",
        targetTaskId: String? = null,
        assessment: com.neuroflow.app.domain.assistant.PopupUrgencyAssessment? = null,
        streakItemId: String = "streak_risk"
    ) {
        try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = if (assessment != null) {
                NotificationSoundManager.resolveChannelForAssessment(
                    applicationContext,
                    prefs,
                    NotificationCategory.FOCUS,
                    assessment
                )
            } else {
                NotificationSoundManager.ensureChannelForCategory(
                    applicationContext,
                    prefs,
                    NotificationCategory.FOCUS
                )
            }
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                action = launchAction
                if (!targetTaskId.isNullOrBlank()) putExtra("taskId", targetTaskId)
                putExtra("notificationId", NOTIFICATION_ID_STREAK)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                NOTIFICATION_ID_STREAK,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
            if (assessment != null) {
                val snoozeMins = assessment.suggestedSnoozeMinutes
                val snoozeIntent = Intent(
                    applicationContext,
                    com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
                ).apply {
                    action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_SNOOZE_STREAK_15M
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID_STREAK)
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_ITEM_ID, streakItemId)
                    putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_SNOOZE_MINUTES, snoozeMins)
                }
                val snoozePi = PendingIntent.getBroadcast(
                    applicationContext,
                    NOTIFICATION_ID_STREAK + 2,
                    snoozeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_media_play, "Save Streak", pendingIntent)
                builder.addAction(android.R.drawable.ic_menu_recent_history, "Snooze ${snoozeMins}m", snoozePi)
                if (assessment.stickyNotification) {
                    val ackIntent = Intent(
                        applicationContext,
                        com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
                    ).apply {
                        action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_ACKNOWLEDGE_STICKY
                        putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID_STREAK)
                        putExtra(
                            com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_POPUP_CATEGORY,
                            com.neuroflow.app.domain.assistant.PopupCategory.STREAK_RISK.key
                        )
                        putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_ITEM_ID, streakItemId)
                    }
                    val ackPi = PendingIntent.getBroadcast(
                        applicationContext,
                        NOTIFICATION_ID_STREAK + 3,
                        ackIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", ackPi)
                }
                NotificationSoundManager.applyEscalatedAlertStyle(
                    builder,
                    applicationContext,
                    prefs,
                    NotificationCategory.FOCUS,
                    assessment
                )
            } else {
                NotificationSoundManager.applyAlertStyle(
                    builder,
                    applicationContext,
                    prefs,
                    NotificationCategory.FOCUS
                )
            }
            val notification = builder.build()
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    applicationContext, android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                manager.notify(NOTIFICATION_ID_STREAK, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("NotificationWorker", "Failed to dispatch streak notification", e)
        }
    }

    companion object {
        private const val NOTIFICATION_ID_STREAK = 10_001
        private const val KEY_LAST_RECOVERY_KICKOFF_MS = "last_streak_recovery_kickoff_ms"
        private const val RECOVERY_KICKOFF_COOLDOWN_MS = 3L * 24 * 60 * 60 * 1000L
    }
}

@HiltWorker
class DeadlineEscalationWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val prefs = preferencesDataStore.preferencesFlow.first()
        if (!prefs.deadlineEscalationNotificationsEnabled) Result.success()
        else {
            val now = System.currentTimeMillis()
            val threshold = 48 * 3_600_000L

            val urgentTasks = taskRepository.getActiveTasks().filter { task ->
                task.quadrant != com.neuroflow.app.domain.model.Quadrant.DO_FIRST &&
                task.quadrant != com.neuroflow.app.domain.model.Quadrant.ELIMINATE &&
                task.recurrence == com.neuroflow.app.domain.model.Recurrence.NONE &&
                let {
                    val deadlineMillis = task.resolveDeadlineEpochMillis()
                    deadlineMillis != null && (deadlineMillis - now) <= threshold && deadlineMillis >= now - 14 * 86_400_000L
                }
            }

            if (urgentTasks.isNotEmpty()) {
                // BUG-256 Fix: Escalate matching approaching tasks from Schedule/Delegate to DO_FIRST
                urgentTasks.forEach { task ->
                    taskRepository.update(
                        task.copy(
                            quadrant = com.neuroflow.app.domain.model.Quadrant.DO_FIRST,
                            updatedAt = now
                        )
                    )
                }

                val topUrgent = urgentTasks.minByOrNull { it.resolveDeadlineEpochMillis() ?: Long.MAX_VALUE }
                    ?: urgentTasks.first()
                val topDeadlineMins = topUrgent.resolveDeadlineEpochMillis()?.let { (it - now) / 60_000L }
                val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                    prefs = prefs,
                    category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                    itemId = topUrgent.id,
                    nowMillis = now,
                    minutesUntilDeadline = topDeadlineMins,
                    isFrog = topUrgent.isFrog,
                    priority = topUrgent.priority,
                    taskPostponeCount = topUrgent.postponeCount,
                    alertAgeMinutes = topDeadlineMins?.takeIf { it < 0L }?.let { -it }
                )
                if (!assessment.isStaleExpired) {
                    val names = urgentTasks.take(3).joinToString(", ") { it.title }
                    val more = if (urgentTasks.size > 3) " +${urgentTasks.size - 3} more" else ""
                    val isDuolingoUrgent = prefs.duolingoMaxUrgentEnabled &&
                        com.neuroflow.app.domain.assistant.DistractionGuardEngine.isUrgentAndImportant(topUrgent, now)
                    val title = if (isDuolingoUrgent) {
                        "🚨 Do-First Alert: '${topUrgent.title}' needs you now"
                    } else {
                        "⚠️ ${urgentTasks.size} task${if (urgentTasks.size > 1) "s" else ""} due soon"
                    }
                    val message = if (isDuolingoUrgent) {
                        "Urgent & Important deadline approaching ($names$more). Tap 2m Micro-Start before future-you pays for this."
                    } else {
                        "$names$more — escalated to Do First."
                    }

                    val activeFocus = com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession.value
                    val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
                        com.neuroflow.app.presentation.v2.focus.service.FocusService.isFlowChainTransitionActive.value

                    if (isFocusRunning) {
                        preferencesDataStore.enqueueDeferredPopupAlert(
                            com.neuroflow.app.domain.assistant.DeferredPopupAlert(
                                category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                                itemId = topUrgent.id,
                                title = title,
                                message = message,
                                urgencyScore = assessment.score,
                                retryCount = assessment.retryCount,
                                primaryActionLabel = "Focus Top Task",
                                actionPayload = topUrgent.id
                            ),
                            nowMillis = now
                        )
                    } else {
                        showNotification(title, message, prefs, topUrgent.id, assessment)
                    }
                }
            }

            Result.success()
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        android.util.Log.e("NotificationWorker", "DeadlineEscalationWorker failed", e)
        Result.failure()
    }

    private fun showNotification(
        title: String,
        message: String,
        prefs: UserPreferences,
        topTaskId: String,
        assessment: com.neuroflow.app.domain.assistant.PopupUrgencyAssessment
    ) {
        try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = NotificationSoundManager.resolveChannelForAssessment(
                applicationContext,
                prefs,
                NotificationCategory.DEADLINES,
                assessment
            )
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_OPEN_SCHEDULE"
                putExtra("notificationId", NOTIFICATION_ID_ESCALATION)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                NOTIFICATION_ID_ESCALATION,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val focusTopIntent = Intent(applicationContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_OPEN_FOCUS"
                putExtra("taskId", topTaskId)
                putExtra("notificationId", NOTIFICATION_ID_ESCALATION)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val focusTopPi = PendingIntent.getActivity(
                applicationContext,
                NOTIFICATION_ID_ESCALATION + 1,
                focusTopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val rescheduleIntent = Intent(
                applicationContext,
                com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
            ).apply {
                action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_RESCHEDULE_TASK_1H
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_TASK_ID, topTaskId)
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID_ESCALATION)
            }
            val reschedulePi = PendingIntent.getBroadcast(
                applicationContext,
                NOTIFICATION_ID_ESCALATION + 2,
                rescheduleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_media_play, "Start Focus", focusTopPi)
                .addAction(android.R.drawable.ic_menu_recent_history, "Shift +1h", reschedulePi)
            val notification = NotificationSoundManager.applyEscalatedAlertStyle(
                builder,
                applicationContext,
                prefs,
                NotificationCategory.DEADLINES,
                assessment
            ).build()
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    applicationContext, android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                manager.notify(NOTIFICATION_ID_ESCALATION, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("NotificationWorker", "Failed to dispatch escalation notification", e)
        }
    }

    companion object {
        private const val NOTIFICATION_ID_ESCALATION = 10_002
    }
}

@HiltWorker
class TaskReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val prefs = preferencesDataStore.preferencesFlow.first()
            if (!prefs.deadlineReminderNotificationsEnabled) return Result.success()

            val taskId = inputData.getString("taskId") ?: return Result.failure()
            val task = taskRepository.getById(taskId) ?: return Result.success()
            if (task.status != TaskStatus.ACTIVE) return Result.success()
            val taskTitle = task.title.ifBlank { inputData.getString("taskTitle").orEmpty() }
            val minutesBefore = inputData.getLong("minutesBefore", 0L)
            val expectedTargetMs = inputData.getLong("targetMs", -1L)

            val actualTargetMs = task.effectiveReminderTargetMillis() ?: return Result.success()

            if (expectedTargetMs > 0 && kotlin.math.abs(actualTargetMs - expectedTargetMs) > 5 * 60_000L) {
                return Result.success()
            }

            val retryCount = inputData.getInt("retryCount", 0).coerceAtLeast(0)
            val now = System.currentTimeMillis()
            if (retryCount == 0 && actualTargetMs < now - 10 * 60_000L) return Result.success()

            val timeLabel = when (minutesBefore) {
                15L   -> "15 minutes"
                30L   -> "30 minutes"
                60L   -> "1 hour"
                1440L -> "1 day"
                else  -> "$minutesBefore minutes"
            }

            val isScheduledStart = task.deadlineTime == null && task.scheduledTime != null
            val baseTitle = resolveNotificationTitle(actualTargetMs, now, timeLabel, isScheduledStart)
            val minsUntilTarget = (actualTargetMs - now) / 60_000L
            val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                itemId = task.id,
                nowMillis = now,
                minutesUntilDeadline = minsUntilTarget,
                isFrog = task.isFrog,
                priority = task.priority,
                explicitRetryCount = retryCount,
                taskPostponeCount = task.postponeCount,
                alertAgeMinutes = minsUntilTarget.takeIf { it < 0L }?.let { -it }
            )
            if (assessment.isStaleExpired) {
                return Result.success()
            }
            val notificationTitle = if (assessment.retryCount > 0 && !assessment.isStaleDecayed) {
                "$baseTitle · Escalated (${assessment.retryCount + 1}×)"
            } else {
                baseTitle
            }

            val activeFocus = com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession.value
            val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
                com.neuroflow.app.presentation.v2.focus.service.FocusService.isFlowChainTransitionActive.value

            if (isFocusRunning) {
                preferencesDataStore.enqueueDeferredPopupAlert(
                    com.neuroflow.app.domain.assistant.DeferredPopupAlert(
                        category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                        itemId = task.id,
                        title = notificationTitle,
                        message = taskTitle,
                        urgencyScore = assessment.score,
                        retryCount = assessment.retryCount,
                        primaryActionLabel = "Start Focus",
                        actionPayload = task.id
                    ),
                    nowMillis = now
                )
            } else {
                showNotification(
                    title = notificationTitle,
                    message = taskTitle,
                    prefs = prefs,
                    assessment = assessment
                )
            }

            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            android.util.Log.e("NotificationWorker", "TaskReminderWorker failed", e)
            Result.failure()
        }
    }

    private fun showNotification(
        title: String,
        message: String,
        prefs: UserPreferences,
        assessment: com.neuroflow.app.domain.assistant.PopupUrgencyAssessment
    ) {
        try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = NotificationSoundManager.resolveChannelForAssessment(
                applicationContext,
                prefs,
                NotificationCategory.DEADLINES,
                assessment
            )
            val taskId = inputData.getString("taskId") ?: ""
            val notifId = taskId.hashCode()
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_OPEN_FOCUS"
                putExtra("taskId", taskId)
                putExtra("notificationId", notifId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val snoozeMins = assessment.suggestedSnoozeMinutes
            val snoozeIntent = Intent(
                applicationContext,
                com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
            ).apply {
                action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_ESCALATED_SNOOZE_TASK
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
                putExtra(
                    com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_POPUP_CATEGORY,
                    com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE.key
                )
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_SNOOZE_MINUTES, snoozeMins)
            }
            val snoozePi = PendingIntent.getBroadcast(
                applicationContext,
                notifId + 1,
                snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val rescheduleIntent = Intent(
                applicationContext,
                com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java
            ).apply {
                action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_RESCHEDULE_TASK_1H
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_TASK_ID, taskId)
                putExtra(com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notifId)
            }
            val reschedulePi = PendingIntent.getBroadcast(
                applicationContext,
                notifId + 2,
                rescheduleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(android.R.drawable.ic_media_play, "Start Focus", pendingIntent)
                .addAction(android.R.drawable.ic_menu_recent_history, "Snooze ${snoozeMins}m", snoozePi)
                .addAction(android.R.drawable.ic_menu_my_calendar, "Shift +1h", reschedulePi)
            val notification = NotificationSoundManager.applyEscalatedAlertStyle(
                builder,
                applicationContext,
                prefs,
                NotificationCategory.DEADLINES,
                assessment
            ).build()
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    applicationContext, android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                manager.notify(notifId, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("NotificationWorker", "Failed to dispatch task reminder notification", e)
        }
    }

    companion object {
        internal fun resolveNotificationTitle(
            actualTargetMs: Long,
            now: Long,
            timeLabel: String,
            isScheduledStart: Boolean
        ): String {
            return if (actualTargetMs <= now) {
                if (isScheduledStart) "⏰ Task starts now" else "⏰ Task is due now"
            } else {
                if (isScheduledStart) "⏰ Task starts in $timeLabel" else "⏰ Task due in $timeLabel"
            }
        }

        fun scheduleReminder(
            context: Context,
            task: TaskEntity,
            minutesBefore: Long = 15L
        ) {
            scheduleReminder(WorkManager.getInstance(context), task, minutesBefore)
        }

        fun scheduleReminder(
            workManager: WorkManager,
            task: TaskEntity,
            minutesBefore: Long = 15L
        ) {
            val targetMs = task.effectiveReminderTargetMillis()
            if (targetMs == null) {
                cancelReminder(workManager, task.id)
                return
            }
            val triggerMs = targetMs - (minutesBefore * 60_000L)
            val now = System.currentTimeMillis()
            val (effectiveTriggerMs, effectiveMinutesBefore) = if (triggerMs <= now) {
                if (targetMs > now) {
                    targetMs to 0L
                } else {
                    cancelReminder(workManager, task.id)
                    return
                }
            } else {
                triggerMs to minutesBefore
            }
            if (effectiveMinutesBefore == 0L) {
                workManager.cancelUniqueWork("task_reminder_${task.id}_15")
            }
            val uniqueWorkName = "task_reminder_${task.id}_$effectiveMinutesBefore"
            val exactArmed = ExactReminderAlarmScheduler.scheduleTaskReminder(
                uniqueWorkName = uniqueWorkName,
                triggerAtMillis = effectiveTriggerMs,
                taskId = task.id,
                taskTitle = task.title,
                minutesBefore = effectiveMinutesBefore,
                targetMs = targetMs
            )
            if (exactArmed) {
                workManager.cancelUniqueWork(uniqueWorkName)
                return
            }

            val initialDelayMs = maxOf(0L, effectiveTriggerMs - now)

            val workRequest = OneTimeWorkRequestBuilder<TaskReminderWorker>()
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .addTag("task_reminder_${task.id}")
                .addTag("task_reminder_all")
                .setInputData(
                    workDataOf(
                        "taskId" to task.id,
                        "taskTitle" to task.title,
                        "minutesBefore" to effectiveMinutesBefore,
                        "targetMs" to targetMs
                    )
                )
                .build()

            workManager.enqueueUniqueWork(
                uniqueWorkName,
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
        }

        fun cancelReminder(context: Context, taskId: String) {
            ExactReminderAlarmScheduler.cancelTaskReminder(taskId, contextOverride = context)
            cancelReminder(WorkManager.getInstance(context), taskId)
        }

        fun cancelReminder(workManager: WorkManager, taskId: String) {
            ExactReminderAlarmScheduler.cancelTaskReminder(taskId)
            workManager.cancelUniqueWork("task_reminder_${taskId}_15")
            workManager.cancelAllWorkByTag("task_reminder_$taskId")
        }
    }
}
