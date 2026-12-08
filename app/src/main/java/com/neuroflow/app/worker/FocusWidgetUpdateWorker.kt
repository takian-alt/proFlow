package com.neuroflow.app.worker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.neuroflow.app.MainActivity
import com.neuroflow.app.R
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.scheduler.determineCategory
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.EnergyDemand
import com.neuroflow.app.domain.service.SchedulableTask
import com.neuroflow.app.domain.service.TaskCategory
import com.neuroflow.app.domain.service.TaskSchedulerService
import com.neuroflow.app.domain.flow.FlowPresetEngine
import com.neuroflow.app.domain.flow.FlowPresetRepository
import com.neuroflow.app.domain.flow.UnifiedNextActionSelector
import com.neuroflow.app.presentation.widget.CompleteTaskReceiver
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import kotlin.math.roundToInt

internal data class WidgetThemeResources(
    val backgroundDrawable: Int,
    val buttonDrawable: Int,
    val pillDrawable: Int,
    val scoreTextColor: Int,
    val energyTextColor: Int,
    val doneTextColor: Int,
    val buttonTextColor: Int = 0xFFFFFFFF.toInt(),
    val secondaryTextColor: Int = 0xFF9AA2AE.toInt(),
)

internal object WidgetThemeSpec {
    fun forScheme(scheme: AppColorScheme): WidgetThemeResources = when (scheme) {
        AppColorScheme.NORDIC_INK -> WidgetThemeResources(
            backgroundDrawable = R.drawable.widget_background_nordic,
            buttonDrawable = R.drawable.widget_button_bg_nordic,
            pillDrawable = R.drawable.widget_pill_bg_nordic,
            scoreTextColor = 0xFF6B98F8.toInt(),
            energyTextColor = 0xFF6B98F8.toInt(),
            doneTextColor = 0xFF42A37C.toInt(),
            secondaryTextColor = 0xFF9AA2AE.toInt(),
        )
        AppColorScheme.EUCALYPTUS_STONE -> WidgetThemeResources(
            backgroundDrawable = R.drawable.widget_background_eucalyptus,
            buttonDrawable = R.drawable.widget_button_bg_eucalyptus,
            pillDrawable = R.drawable.widget_pill_bg_eucalyptus,
            scoreTextColor = 0xFF54A886.toInt(),
            energyTextColor = 0xFF54A886.toInt(),
            doneTextColor = 0xFF70B86E.toInt(),
            secondaryTextColor = 0xFF9BA8A1.toInt(),
        )
        AppColorScheme.CLASSIC -> WidgetThemeResources(
            backgroundDrawable = R.drawable.widget_background_classic,
            buttonDrawable = R.drawable.widget_button_bg_classic,
            pillDrawable = R.drawable.widget_pill_bg_classic,
            scoreTextColor = 0xFF818CF8.toInt(),
            energyTextColor = 0xFF818CF8.toInt(),
            doneTextColor = 0xFF10B981.toInt(),
            secondaryTextColor = 0xFF94A3B8.toInt(),
        )
    }

    fun applyToFocusWidget(views: RemoteViews, theme: WidgetThemeResources) {
        views.setInt(R.id.widget_focus_container, "setBackgroundResource", theme.backgroundDrawable)
        views.setTextColor(R.id.widget_task_score, theme.scoreTextColor)
        views.setInt(R.id.widget_start_button, "setBackgroundResource", theme.buttonDrawable)
        views.setTextColor(R.id.widget_start_button, theme.buttonTextColor)
    }

    fun applyToNextActionWidget(views: RemoteViews, theme: WidgetThemeResources) {
        views.setInt(R.id.widget_next_action_container, "setBackgroundResource", theme.backgroundDrawable)
        views.setInt(R.id.widget_energy_pill, "setBackgroundResource", theme.pillDrawable)
        views.setTextColor(R.id.widget_energy_pill, theme.energyTextColor)
        views.setTextColor(R.id.widget_next_task_meta, theme.secondaryTextColor)
        views.setInt(R.id.widget_next_start_button, "setBackgroundResource", theme.buttonDrawable)
        views.setInt(R.id.widget_complete_button, "setBackgroundResource", theme.pillDrawable)
        views.setTextColor(R.id.widget_complete_label, theme.doneTextColor)
    }

    fun applyToQuickCaptureWidget(views: RemoteViews, theme: WidgetThemeResources) {
        views.setInt(R.id.widget_quick_capture_button, "setBackgroundResource", theme.backgroundDrawable)
    }
}

@HiltWorker
class FocusWidgetUpdateWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val taskSchedulerService: TaskSchedulerService,
    private val circadianEnergyService: CircadianEnergyService,
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val unifiedNextActionSelector: UnifiedNextActionSelector = UnifiedNextActionSelector(),
    private val flowPresetRepository: FlowPresetRepository? = null
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        try {
            val tasks = taskRepository.getActiveTasks()
            val preferences = preferencesDataStore.preferencesFlow.first()
            val nowMillis = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val baseWakeMillis = ScheduleAutoTasksWorker.calculateWakeTimeMillis(nowMillis, preferences.wakeUpHour, zoneId)
            val sleepSignal = sleepTelemetryRepository?.getLatestNormalizedSleep(
                baseWakeMillis = baseWakeMillis,
                baseSleepMinutes = 480.0
            )
            val wakeTimeMillis = sleepSignal?.normalizedWakeTimeMillis ?: baseWakeMillis
            val sleepMinutes = sleepSignal?.blendedDurationMinutes?.roundToInt()?.coerceIn(60, 960) ?: 480
            val naps = sleepSignal?.daytimeNaps ?: emptyList()
            val chronotype = ChronotypeProfile.fromString(preferences.quizChronotype ?: preferences.manualChronotype)

            val snapshot = circadianEnergyService.evaluateSnapshot(
                timestampMillis = nowMillis,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepMinutes,
                continuousActiveFocusMinutes = 0,
                zoneId = zoneId,
                naps = naps,
                chronotype = chronotype
            )

            val selection = unifiedNextActionSelector.selectNextActions(
                allActiveTasks = tasks,
                prefs = preferences,
                snapshot = snapshot,
                nowMillis = nowMillis,
                zoneId = zoneId
            )
            val topRanked = selection.recommendedAction
            val topTask = topRanked?.task
            val topScore = topRanked?.score?.roundToInt() ?: 0
            val activePresetName = runCatching { flowPresetRepository?.getActivePreset()?.name }.getOrNull()
                ?: FlowPresetEngine.resolvePresetById(emptyList(), preferences.activePresetId).name

            val appWidgetManager = AppWidgetManager.getInstance(appContext)
            val themeSpec = WidgetThemeSpec.forScheme(preferences.colorScheme)

            val quickFlowIntent = Intent(appContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_START_QUICK_FLOW"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val quickFlowPendingIntent = PendingIntent.getActivity(
                appContext, 1009, quickFlowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // 1. Update FocusWidgetProvider (widget_focus)
            val focusViews = RemoteViews(appContext.packageName, R.layout.widget_focus)
            WidgetThemeSpec.applyToFocusWidget(focusViews, themeSpec)
            val focusContainerIntent = Intent(appContext, MainActivity::class.java).apply {
                if (topTask != null) {
                    action = "com.procus.ACTION_OPEN_FOCUS"
                    putExtra("taskId", topTask.id)
                } else {
                    action = "com.procus.ACTION_START_QUICK_FLOW"
                }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val focusContainerPendingIntent = PendingIntent.getActivity(
                appContext, 1002, focusContainerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            focusViews.setOnClickPendingIntent(R.id.widget_focus_container, focusContainerPendingIntent)

            if (topTask != null) {
                focusViews.setViewVisibility(R.id.widget_start_button, android.view.View.VISIBLE)
                focusViews.setTextViewText(R.id.widget_start_button, "▶ Start Focus")
                focusViews.setTextViewText(R.id.widget_task_title, topTask.title)
                focusViews.setTextViewText(
                    R.id.widget_task_score,
                    "Score $topScore · $activePresetName"
                )

                val startIntent = Intent(appContext, MainActivity::class.java).apply {
                    action = "com.procus.ACTION_OPEN_FOCUS"
                    putExtra("taskId", topTask.id)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val startPendingIntent = PendingIntent.getActivity(
                    appContext, 1001, startIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                focusViews.setOnClickPendingIntent(R.id.widget_start_button, startPendingIntent)
            } else {
                val fatigueLabel = FatigueZone.fromUsableEnergy(snapshot.usableEnergy).label
                focusViews.setViewVisibility(R.id.widget_start_button, android.view.View.VISIBLE)
                focusViews.setTextViewText(R.id.widget_task_title, "$activePresetName · Free Flow")
                focusViews.setTextViewText(
                    R.id.widget_task_score,
                    "⚡ ${snapshot.usableEnergy}% $fatigueLabel · Peak ${formatHourShort(preferences.peakEnergyStart)}–${formatHourShort(preferences.peakEnergyEnd)}"
                )
                focusViews.setTextViewText(R.id.widget_start_button, "⚡ Quick Flow (2m)")
                focusViews.setOnClickPendingIntent(R.id.widget_start_button, quickFlowPendingIntent)
            }

            val focusComponentName = ComponentName(
                appContext,
                "com.neuroflow.app.presentation.widget.FocusWidgetProvider"
            )
            appWidgetManager.updateAppWidget(focusComponentName, focusViews)

            // 2. Update NextActionWidgetProvider (widget_next_action)
            val nextActionViews = RemoteViews(appContext.packageName, R.layout.widget_next_action)
            WidgetThemeSpec.applyToNextActionWidget(nextActionViews, themeSpec)
            val energyText = "⚡ ${snapshot.usableEnergy}% · ${FatigueZone.fromUsableEnergy(snapshot.usableEnergy).label}"
            nextActionViews.setTextViewText(R.id.widget_energy_pill, energyText)

            if (topTask != null) {
                nextActionViews.setTextViewText(R.id.widget_next_task_title, topTask.title)
                val plannedMins = TaskBlockPlan.plannedMinutes(topTask)
                val durationText = if (plannedMins > 0) "${plannedMins}m" else "Quick"
                val quadrantText = topTask.quadrant.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
                nextActionViews.setTextViewText(R.id.widget_next_task_meta, "$quadrantText · $durationText")
                nextActionViews.setViewVisibility(R.id.widget_button_row, android.view.View.VISIBLE)
                nextActionViews.setViewVisibility(R.id.widget_complete_button, android.view.View.VISIBLE)

                val focusIntent = Intent(appContext, MainActivity::class.java).apply {
                    action = "com.procus.ACTION_OPEN_FOCUS"
                    putExtra("taskId", topTask.id)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val focusPendingIntent = PendingIntent.getActivity(
                    appContext, 2001, focusIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                nextActionViews.setOnClickPendingIntent(R.id.widget_next_start_button, focusPendingIntent)

                val completeIntent = Intent(appContext, CompleteTaskReceiver::class.java).apply {
                    action = CompleteTaskReceiver.ACTION_COMPLETE_TASK
                    putExtra(CompleteTaskReceiver.EXTRA_TASK_ID, topTask.id)
                }
                val completePendingIntent = PendingIntent.getBroadcast(
                    appContext, topTask.id.hashCode(), completeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                nextActionViews.setOnClickPendingIntent(R.id.widget_complete_button, completePendingIntent)
            } else {
                val contextHint = if (selection.filteredOutByContextCount > 0) {
                    "${selection.filteredOutByContextCount} hidden by context · Tap for 2m Quick Flow"
                } else {
                    "Peak ${formatHourShort(preferences.peakEnergyStart)}–${formatHourShort(preferences.peakEnergyEnd)} · Tap for 2m Quick Flow"
                }
                nextActionViews.setTextViewText(R.id.widget_next_task_title, "$activePresetName")
                nextActionViews.setTextViewText(R.id.widget_next_task_meta, contextHint)
                nextActionViews.setViewVisibility(R.id.widget_button_row, android.view.View.VISIBLE)
                nextActionViews.setViewVisibility(R.id.widget_complete_button, android.view.View.GONE)
                nextActionViews.setOnClickPendingIntent(R.id.widget_next_start_button, quickFlowPendingIntent)
            }

            val containerIntent = Intent(appContext, MainActivity::class.java).apply {
                if (topTask != null) {
                    action = "com.procus.ACTION_OPEN_FOCUS"
                    putExtra("taskId", topTask.id)
                } else {
                    action = "com.procus.ACTION_START_QUICK_FLOW"
                }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val containerPendingIntent = PendingIntent.getActivity(
                appContext, 2002, containerIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            nextActionViews.setOnClickPendingIntent(R.id.widget_next_action_container, containerPendingIntent)

            val nextActionComponentName = ComponentName(
                appContext,
                "com.neuroflow.app.presentation.widget.NextActionWidgetProvider"
            )
            appWidgetManager.updateAppWidget(nextActionComponentName, nextActionViews)

            // 3. Update QuickCaptureWidgetProvider (widget_quick_capture)
            val quickCaptureViews = RemoteViews(appContext.packageName, R.layout.widget_quick_capture)
            WidgetThemeSpec.applyToQuickCaptureWidget(quickCaptureViews, themeSpec)
            val quickCaptureIntent = Intent(appContext, MainActivity::class.java).apply {
                action = "com.procus.ACTION_OPEN_NEW_TASK"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val quickCapturePendingIntent = PendingIntent.getActivity(
                appContext,
                3001,
                quickCaptureIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            quickCaptureViews.setOnClickPendingIntent(
                R.id.widget_quick_capture_button,
                quickCapturePendingIntent
            )
            val quickCaptureComponentName = ComponentName(
                appContext,
                "com.neuroflow.app.presentation.widget.QuickCaptureWidgetProvider"
            )
            appWidgetManager.updateAppWidget(quickCaptureComponentName, quickCaptureViews)

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // Stale widget preferred over crash
        }

        return Result.success()
    }

    companion object {
        internal fun filterCandidateTasks(tasks: List<TaskEntity>, dayEnd: Long): List<TaskEntity> {
            val activeTaskIds = tasks.map { it.id }.toSet()
            return tasks.filter { task ->
                val sDate = task.effectiveScheduledDateMillis()
                val dDate = task.resolveDeadlineEpochMillis()
                val scheduledStart = task.resolveScheduledEpochMillis()
                val isScheduledInFuture = scheduledStart != null && scheduledStart > dayEnd
                val isNotFuture = !isScheduledInFuture && (
                    (sDate != null && sDate <= dayEnd) ||
                    (sDate == null && dDate != null && dDate <= dayEnd) ||
                    (sDate == null && dDate == null)
                )

                // Continuation parts (Part 2, 3, etc.) blocked if parent or preceding part is still active
                val partNumMatch = Regex("""[#_]part(\d+)""").find(task.id)
                val partNum = partNumMatch?.groupValues?.get(1)?.toIntOrNull()
                    ?: Regex("""\(Part (\d+)/""").find(task.title)?.groupValues?.get(1)?.toIntOrNull()
                val isContinuation = (partNum != null && partNum >= 2) ||
                    task.id.contains(Regex("""[#_]part\d+""")) ||
                    task.parentTaskId != null
                val isContinuationBlocked = if (!isContinuation) {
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

                // Prerequisites check: blocked if any prerequisite is still active
                val isBlockedByPrereq = task.dependsOnTaskIds.isNotBlank() &&
                    task.dependsOnTaskIds.split(',')
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .any { it in activeTaskIds }

                task.status == TaskStatus.ACTIVE &&
                    task.isSchedulableUserTask() &&
                    task.quadrant != com.neuroflow.app.domain.model.Quadrant.ELIMINATE &&
                    !isContinuationBlocked &&
                    !isBlockedByPrereq &&
                    task.waitingFor.isBlank() &&
                    isNotFuture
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

        fun enqueueImmediateUpdate(context: Context) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<FocusWidgetUpdateWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "FocusWidgetUpdateWorker_immediate",
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
        }
    }
}
