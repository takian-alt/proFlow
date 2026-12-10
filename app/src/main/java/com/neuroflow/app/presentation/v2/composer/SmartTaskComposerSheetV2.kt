package com.neuroflow.app.presentation.v2.composer

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.data.local.entity.ReminderAlertSpec
import com.neuroflow.app.data.local.entity.ReminderCategory
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.localStartOfDayToUtcDateMillis
import com.neuroflow.app.data.local.entity.localTimeOfDayOffset
import com.neuroflow.app.data.local.entity.parsedAlertSpecs
import com.neuroflow.app.data.local.entity.serializeAlertSpecs
import com.neuroflow.app.data.local.entity.splitGoalDeadlineToTaskFields
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.utcDateMillisToLocalStartOfDay
import com.neuroflow.app.domain.assistant.TaskSlotRecommender
import com.neuroflow.app.domain.inference.TaskInferenceEngine
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.Recurrence
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.model.TaskWorkContext
import com.neuroflow.app.domain.ml.TaskContextResolver
import com.neuroflow.app.domain.ml.TaskTimeWindowResolver
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.DailyCircadianSummary
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface SheetMode {
    data object Create : SheetMode
    data class Edit(val task: TaskEntity) : SheetMode
}

data class ComposerQuadrantOption(
    val quadrant: Quadrant,
    val title: String,
    val subtitle: String,
    val accentColor: Color
)

data class ComposerTagPreset(
    val tag: String,
    val emoji: String,
    val shortBoost: String,
    val category: String,
    val energyDemand: String,
    val biologicalWindow: String,
    val boostDescription: String,
    val fragmentationTolerance: String
)

val SMART_TAG_PRESETS: List<ComposerTagPreset> = listOf(
    ComposerTagPreset("deepwork", "⚡", "+8.5pt Batching", "Analytical", "High (80)", "Peak Morning", "+8.5pt Attentional Batching, places in 90m peak focus window", "Low (0.20) — Protected from splits"),
    ComposerTagPreset("coding", "💻", "+8.5pt Batching", "Analytical", "High (80)", "Peak Morning", "+8.5pt Same-Context Batching, shields deep focus state", "Low (0.25) — Protected from splits"),
    ComposerTagPreset("study", "📚", "+8.5pt Batching", "Hard Work", "Medium (50)", "Morning Focus", "+8.5pt Batching, optimal memory encoding", "Moderate (0.35)"),
    ComposerTagPreset("creative", "🎨", "+15pt Rebound", "Creative", "Medium (50)", "Evening Rebound Phase", "+15pt Divergent Thinking Rebound Bonus when inhibition lowers", "Moderate (0.40)"),
    ComposerTagPreset("writing", "✍️", "+6pt Batching", "Creative", "Medium (50)", "Morning / Rebound", "+6.0pt Context Affinity, continuous narrative flow", "Moderate (0.40)"),
    ComposerTagPreset("admin", "📋", "Protects Peak", "Routine", "Low (25)", "Afternoon Post-Lunch Dip", "Zero Peak Drain — slot-filled during low biological dip", "High (0.95) — Safe to interrupt"),
    ComposerTagPreset("meetings", "🤝", "Midday Coalesce", "Routine", "Medium (50)", "Midday Plateau", "Coalesces meetings with 5m buffers, protects morning blocks", "High (0.80)"),
    ComposerTagPreset("exercise", "🏃", "+12pt Endorphin", "Physical", "High (Exertion)", "Morning / Afternoon", "+10-12pt Alertness & BDNF boost for 45m post-workout", "Flexible (0.50)"),
    ComposerTagPreset("mindfulness", "🧘", "+100pt Reset", "Mindfulness", "Low (Restorative)", "Recovery Needed / Night", "+100pt Affinity during high cognitive exhaustion / depletion", "High (0.85) — Non-split"),
    ComposerTagPreset("chores", "🧹", "Active Rest", "Physical", "Low (25)", "Flexible / Dips", "Active Rest — physical movement during circadian dips", "High (0.90)"),
    ComposerTagPreset("errands", "🛍️", "Out & About", "Physical", "Low (25)", "Daytime / On the Go", "Grouped into Out & About preset for trips, stores & pickups", "High (1.00)"),
    ComposerTagPreset("calls", "📞", "Mobile Ready", "Routine", "Low (25)", "Midday / Transit", "Stays visible in both At Desk and Out & About presets", "High (0.90)"),
    ComposerTagPreset("mobile", "📱", "On the Go", "Routine", "Low (20)", "Flexible / Transit", "Quick phone-friendly tasks visible when Out & About", "High (0.95)"),
    ComposerTagPreset("walking", "🚶", "Outdoor Move", "Exercise", "Low (20)", "Flexible / Daylight", "Outdoor walk sessions surfaced under Out & About", "High (0.95)"),
    ComposerTagPreset("quiet", "🤫", "Low Noise", "Mindfulness", "Low (20)", "Quiet Focus", "Highlighted in Low Noise and deep-reading blocks", "Low (0.40)"),
    ComposerTagPreset("quickwin", "⏱️", "+15pt Momentum", "Low Friction", "Low (25)", "Immediate / Any", "+15pt Momentum Pull, low initiation barrier for ADHD activation", "High (1.00)")
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SmartTaskComposerSheetV2(
    onDismiss: () -> Unit,
    onSave: (TaskEntity) -> Unit,
    modifier: Modifier = Modifier,
    mode: SheetMode = SheetMode.Create,
    circadianSummary: DailyCircadianSummary? = null,
    completedTasks: List<TaskEntity> = emptyList(),
    initialDate: Long? = null,
    initialScheduledTimeOffset: Long? = null,
    activeTasks: List<TaskEntity> = emptyList(),
    availableGoals: List<GoalEntity> = emptyList(),
    energyTimeline: List<CircadianSnapshot> = emptyList(),
    preferences: UserPreferences = UserPreferences(),
    burnoutRiskState: com.neuroflow.app.domain.assistant.BurnoutRiskState? = null,
    onSaveReminder: ((EventReminderEntity) -> Unit)? = null,
    initialEntryKind: ComposerEntryKind = ComposerEntryKind.TASK,
    editingReminder: EventReminderEntity? = null,
    onDelete: ((TaskEntity) -> Unit)? = null
) {
    val existingTask = (mode as? SheetMode.Edit)?.task
    val isEditingReminder = editingReminder != null
    var entryKind by remember(mode, editingReminder, initialEntryKind) {
        mutableStateOf(
            when {
                isEditingReminder -> ComposerEntryKind.REMINDER
                mode is SheetMode.Edit -> ComposerEntryKind.TASK
                else -> initialEntryKind
            }
        )
    }

    // Task state
    var rawInput by remember(existingTask, editingReminder) {
        mutableStateOf(existingTask?.title ?: editingReminder?.title ?: "")
    }
    var userDurationOverride by remember(existingTask) { mutableStateOf<Int?>(null) }
    var userEnergyOverride by remember(existingTask) { mutableStateOf<EnergyLevel?>(null) }
    var userTaskTypeOverride by remember(existingTask) { mutableStateOf<TaskType?>(null) }
    var userFrogOverride by remember(existingTask) { mutableStateOf<Boolean?>(null) }
    var userPriorityOverride by remember(existingTask) { mutableStateOf<Priority?>(null) }
    var userQuadrantOverride by remember(existingTask) { mutableStateOf<Quadrant?>(null) }
    var userRecurrenceOverride by remember(existingTask) { mutableStateOf<Recurrence?>(null) }
    var userRecurrenceIntervalOverride by remember(existingTask) { mutableStateOf<Int?>(null) }

    val initialTags = remember(existingTask) {
        val fromTags = existingTask?.tags?.split(",")?.map { it.trim().removePrefix("#").removePrefix("@") }?.filter { it.isNotBlank() } ?: emptyList()
        val fromContext = existingTask?.contextTag?.trim()?.removePrefix("#")?.removePrefix("@")?.takeIf { it.isNotBlank() }
        (if (fromContext != null) fromTags + fromContext else fromTags).toSet()
    }
    var activeCustomTags by remember(existingTask) { mutableStateOf(initialTags) }
    var excludedTags by remember(existingTask) { mutableStateOf<Set<String>>(emptySet()) }

    var impactScore by remember(existingTask) { mutableFloatStateOf(existingTask?.impactScore?.toFloat() ?: 50f) }
    var effortScore by remember(existingTask) { mutableFloatStateOf(existingTask?.effortScore?.toFloat() ?: 50f) }
    var userScheduledDateOverride by remember(existingTask) { mutableStateOf<Long?>(null) }
    var scheduledDateCleared by remember(existingTask) { mutableStateOf(false) }
    var userScheduledTimeOverride by remember(existingTask) { mutableStateOf<Long?>(null) }
    var scheduledTimeCleared by remember(existingTask) { mutableStateOf(false) }
    var userDeadlineDateOverride by remember(existingTask) { mutableStateOf<Long?>(null) }
    var deadlineDateCleared by remember(existingTask) { mutableStateOf(false) }
    var userDeadlineTimeOverride by remember(existingTask) { mutableStateOf<Long?>(null) }
    var deadlineTimeCleared by remember(existingTask) { mutableStateOf(false) }
    var isScheduleLocked by remember(existingTask) { mutableStateOf(existingTask?.isScheduleLocked ?: false) }
    var userTimeWindowOverride by remember(existingTask) { mutableStateOf<TaskTimeWindow?>(null) }
    var userWorkContextOverride by remember(existingTask) { mutableStateOf<TaskWorkContext?>(null) }
    var description by remember(existingTask) { mutableStateOf(existingTask?.description ?: "") }
    var selectedGoalId by remember(existingTask) { mutableStateOf(existingTask?.goalId) }
    var targetRepetitions by remember(existingTask) { mutableIntStateOf((existingTask?.targetRepetitions ?: 1).coerceAtLeast(1)) }
    var selectedDependencyIds by remember(existingTask) {
        mutableStateOf(DependencyGraphResolver.parseIdCsv(existingTask?.dependsOnTaskIds.orEmpty()).toSet())
    }
    var waitingFor by remember(existingTask) { mutableStateOf(existingTask?.waitingFor.orEmpty()) }
    var ifThenPlan by remember(existingTask) { mutableStateOf(existingTask?.ifThenPlan.orEmpty()) }
    var isAnxietyTask by remember(existingTask) { mutableStateOf(existingTask?.isAnxietyTask ?: false) }
    var isPublicCommitment by remember(existingTask) { mutableStateOf(existingTask?.isPublicCommitment ?: false) }
    var confirmDeleteTask by remember(existingTask) { mutableStateOf(false) }

    // Reminder state
    val todayStart = remember { startOfLocalDay(System.currentTimeMillis()) }
    var reminderCategoryOverride by remember(editingReminder) { mutableStateOf(editingReminder?.category) }
    var reminderDateOverride by remember(editingReminder) { mutableStateOf(editingReminder?.eventDateMillis) }
    var reminderTimeOverride by remember(editingReminder) { mutableStateOf(editingReminder?.eventTimeMillis) }
    var reminderTimeCleared by remember(editingReminder) { mutableStateOf(false) }
    var reminderAlerts by remember(editingReminder) {
        mutableStateOf(
            editingReminder?.parsedAlertSpecs()?.toSet()
                ?: setOf(
                    ReminderAlertSpec.BeforeMinutes(1440L),
                    ReminderAlertSpec.BeforeMinutes(60L)
                )
        )
    }
    var pendingCustomAlertDateMillis by remember { mutableStateOf<Long?>(null) }
    var reminderNotes by remember(editingReminder) { mutableStateOf(editingReminder?.notes ?: "") }

    // UI disclosure state
    var isExpanded by remember { mutableStateOf(existingTask != null) }
    var selectedManualTab by remember { mutableStateOf(ComposerManualTab.SCHEDULE) }
    var showShortcuts by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var datePickerTarget by remember { mutableStateOf("deadline") }
    var timePickerTarget by remember { mutableStateOf("deadline") }
    var isSaving by remember { mutableStateOf(false) }

    // Deterministic inference
    val inferred = remember(rawInput, completedTasks) {
        TaskInferenceEngine.inferFromInput(rawInput, completedTasks)
    }
    val inferredReminder = remember(rawInput) {
        TaskInferenceEngine.inferReminderFromInput(rawInput)
    }

    val effectiveDuration = userDurationOverride
        ?: if (inferred.isDurationExplicit) inferred.durationMinutes else (existingTask?.estimatedDurationMinutes?.takeIf { it > 0 } ?: inferred.durationMinutes)
    val effectiveEnergy = userEnergyOverride
        ?: if (inferred.isEnergyExplicit) inferred.energyDemand else (existingTask?.energyLevel ?: inferred.energyDemand)
    val effectiveTaskType = userTaskTypeOverride ?: (existingTask?.taskType ?: inferred.taskType)
    val effectiveFrog = userFrogOverride
        ?: if (inferred.isFrog) true else (existingTask?.isFrog ?: false)
    val effectivePriority = userPriorityOverride
        ?: if (inferred.isPriorityExplicit || effectiveFrog) inferred.priority else (existingTask?.priority ?: inferred.priority)
    val effectiveQuadrant = userQuadrantOverride
        ?: if (inferred.isQuadrantExplicit) inferred.quadrant else (existingTask?.quadrant ?: inferred.quadrant)
    val effectiveRecurrence = userRecurrenceOverride
        ?: if (inferred.isRecurrenceExplicit) inferred.recurrence else (existingTask?.recurrence ?: Recurrence.NONE)
    val effectiveRecurrenceIntervalDays = userRecurrenceIntervalOverride
        ?: if (inferred.isRecurrenceExplicit && inferred.recurrenceIntervalDays > 0) inferred.recurrenceIntervalDays
        else (existingTask?.recurrenceIntervalDays?.takeIf { it > 0 } ?: 2)

    val effectiveDeadlineDate = when {
        deadlineDateCleared -> null
        userDeadlineDateOverride != null -> userDeadlineDateOverride
        inferred.isDeadlineDateExplicit -> inferred.deadlineDate
        mode is SheetMode.Edit && existingTask?.deadlineDate != null -> existingTask.deadlineDate
        inferred.deadlineDate != null -> inferred.deadlineDate
        else -> existingTask?.deadlineDate
    }
    val effectiveDeadlineTime = when {
        deadlineTimeCleared -> null
        userDeadlineTimeOverride != null -> userDeadlineTimeOverride
        inferred.deadlineTime != null -> inferred.deadlineTime
        else -> existingTask?.deadlineTime
    }
    val effectiveScheduledDate = when {
        scheduledDateCleared -> null
        userScheduledDateOverride != null -> userScheduledDateOverride
        inferred.isScheduledDateExplicit -> inferred.scheduledDate
        mode is SheetMode.Create && initialDate != null -> initialDate
        mode is SheetMode.Edit && existingTask?.scheduledDate != null -> existingTask.scheduledDate
        inferred.scheduledDate != null -> inferred.scheduledDate
        else -> if (mode is SheetMode.Create) initialDate else existingTask?.scheduledDate
    }
    val effectiveScheduledTime = when {
        scheduledTimeCleared -> null
        userScheduledTimeOverride != null -> userScheduledTimeOverride
        inferred.scheduledTime != null -> inferred.scheduledTime
        mode is SheetMode.Create && initialScheduledTimeOffset != null -> initialScheduledTimeOffset
        else -> existingTask?.scheduledTime
    }

    val suggestedAutoTags = remember(inferred.suggestedContextTags, mode) {
        if (mode is SheetMode.Create) inferred.suggestedContextTags.toSet() else emptySet()
    }
    val allActiveTags = remember(activeCustomTags, inferred.contextTags, suggestedAutoTags, excludedTags) {
        (activeCustomTags + inferred.contextTags + suggestedAutoTags)
            .map { it.trim().removePrefix("#").removePrefix("@") }
            .filter { it.isNotBlank() }
            .filterNot { tag -> excludedTags.any { it.equals(tag, ignoreCase = true) } }
            .distinctBy { it.lowercase() }
    }

    val effectiveTimeWindow = userTimeWindowOverride
        ?: existingTask?.timeWindow?.takeIf { it != TaskTimeWindow.ANYTIME }
        ?: TaskTimeWindowResolver.inferWindowFromKeywords(rawInput, description)
        ?: TaskTimeWindow.ANYTIME
    val effectiveWorkContext = userWorkContextOverride
        ?: existingTask?.workContext
        ?: TaskWorkContext.AUTO
    val inferredAutoContext = remember(
        rawInput,
        inferred.sanitizedTitle,
        description,
        allActiveTags,
        effectiveEnergy,
        effectiveTaskType,
        effectiveTimeWindow
    ) {
        val previewTitle = inferred.sanitizedTitle.ifBlank { rawInput.trim() }
        val previewTags = allActiveTags.joinToString(",")
        val previewContextTag = com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
            .profilesFor(previewTags)
            .firstNotNullOfOrNull { it.preferredContext }
            ?.trim()
            ?.removePrefix("@")
            ?: allActiveTags.firstOrNull().orEmpty()
        TaskContextResolver.inferAutoContext(
            TaskEntity(
                title = previewTitle,
                description = description.trim(),
                tags = previewTags,
                contextTag = previewContextTag,
                energyLevel = effectiveEnergy,
                taskType = effectiveTaskType,
                timeWindow = effectiveTimeWindow
            )
        )
    }

    val hasManualOverrides = userDurationOverride != null ||
        userEnergyOverride != null ||
        userPriorityOverride != null ||
        userFrogOverride != null ||
        userQuadrantOverride != null ||
        userRecurrenceOverride != null ||
        userScheduledDateOverride != null ||
        userScheduledTimeOverride != null ||
        userDeadlineDateOverride != null ||
        userDeadlineTimeOverride != null ||
        userTimeWindowOverride != null ||
        userWorkContextOverride != null

    val effectiveReminderCategory = reminderCategoryOverride ?: inferredReminder.category
    val effectiveReminderDate = reminderDateOverride ?: inferredReminder.eventDateMillis ?: (todayStart + ONE_DAY_MILLIS)
    val effectiveReminderTime = when {
        reminderTimeCleared -> null
        reminderTimeOverride != null -> reminderTimeOverride
        else -> inferredReminder.eventTimeMillis
    }

    val focusRequester = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spokenText.isNullOrBlank()) {
                rawInput = spokenText
                userDurationOverride = null
                userEnergyOverride = null
                userTaskTypeOverride = null
                userFrogOverride = null
                userPriorityOverride = null
                userQuadrantOverride = null
                userRecurrenceOverride = null
                userScheduledDateOverride = null
                userScheduledTimeOverride = null
                userDeadlineDateOverride = null
                userDeadlineTimeOverride = null
                scheduledDateCleared = false
                scheduledTimeCleared = false
                deadlineDateCleared = false
                deadlineTimeCleared = false
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(150)
        try { focusRequester.requestFocus() } catch (_: Exception) {}
    }

    fun toggleTag(tagName: String) {
        val cleanTag = tagName.trim().removePrefix("#").removePrefix("@")
        val regex = Regex("""(?i)(?:^|\s)[#@]\Q$cleanTag\E(?=\s|$)""")
        val isExplicitInInput = rawInput.contains(regex)
        val isCurrentlyActive = allActiveTags.any { it.equals(cleanTag, ignoreCase = true) }

        if (isCurrentlyActive || isExplicitInInput) {
            if (isExplicitInInput) {
                rawInput = rawInput.replace(regex, " ").replace(Regex("""\s{2,}"""), " ").trim()
            }
            activeCustomTags = activeCustomTags.filterNot { it.equals(cleanTag, ignoreCase = true) }.toSet()
            excludedTags = excludedTags + cleanTag
        } else {
            excludedTags = excludedTags.filterNot { it.equals(cleanTag, ignoreCase = true) }.toSet()
            activeCustomTags = activeCustomTags + cleanTag
        }
    }

    fun removeTag(tagName: String) {
        val cleanTag = tagName.trim().removePrefix("#").removePrefix("@")
        val regex = Regex("""(?i)(?:^|\s)[#@]\Q$cleanTag\E(?=\s|$)""")
        if (rawInput.contains(regex)) {
            rawInput = rawInput.replace(regex, " ").replace(Regex("""\s{2,}"""), " ").trim()
        }
        activeCustomTags = activeCustomTags.filterNot { it.equals(cleanTag, ignoreCase = true) }.toSet()
        excludedTags = excludedTags + cleanTag
    }

    fun resetManualOverrides() {
        userDurationOverride = null
        userEnergyOverride = null
        userTaskTypeOverride = null
        userFrogOverride = null
        userPriorityOverride = null
        userQuadrantOverride = null
        userRecurrenceOverride = null
        userRecurrenceIntervalOverride = null
        userScheduledDateOverride = null
        userScheduledTimeOverride = null
        userDeadlineDateOverride = null
        userDeadlineTimeOverride = null
        scheduledDateCleared = false
        scheduledTimeCleared = false
        deadlineDateCleared = false
        deadlineTimeCleared = false
        userTimeWindowOverride = null
        userWorkContextOverride = null
        excludedTags = emptySet()
    }

    fun handleSaveTask() {
        if (rawInput.isBlank() || isSaving) return
        val title = inferred.sanitizedTitle.ifBlank { rawInput.trim() }
        if (title.isBlank()) return
        isSaving = true

        val effectiveTags = allActiveTags.joinToString(",")
        val effectiveContextTag = if (allActiveTags.isEmpty()) {
            ""
        } else {
            val existingContext = existingTask?.contextTag?.trim()?.removePrefix("#")?.removePrefix("@")
            if (existingContext != null && allActiveTags.any { it.equals(existingContext, ignoreCase = true) }) {
                existingContext
            } else {
                com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile.profilesFor(effectiveTags).firstNotNullOfOrNull { it.preferredContext }?.trim()?.removePrefix("@")
                    ?: allActiveTags.firstOrNull().orEmpty()
            }
        }

        val normalizedScheduledTime = effectiveScheduledTime?.let { if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it }
        val normalizedDeadlineTime = effectiveDeadlineTime?.let { if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it }
        val finalScheduledDate = if (normalizedScheduledTime != null && effectiveScheduledDate == null && !scheduledDateCleared) {
            effectiveDeadlineDate ?: initialDate ?: startOfLocalDay(System.currentTimeMillis())
        } else {
            effectiveScheduledDate
        }
        val finalDeadlineDate = if (normalizedDeadlineTime != null && effectiveDeadlineDate == null && !deadlineDateCleared) {
            effectiveScheduledDate ?: initialDate ?: startOfLocalDay(System.currentTimeMillis())
        } else {
            effectiveDeadlineDate
        }
        val effectiveHabitDate = if (effectiveRecurrence != Recurrence.NONE) {
            val dateChanged = existingTask != null && (finalScheduledDate != existingTask.scheduledDate || finalDeadlineDate != existingTask.deadlineDate)
            if (dateChanged && (finalScheduledDate != null || finalDeadlineDate != null)) {
                finalScheduledDate ?: finalDeadlineDate
            } else {
                existingTask?.habitDate
                    ?: finalScheduledDate
                    ?: finalDeadlineDate
                    ?: initialDate
                    ?: startOfLocalDay(System.currentTimeMillis())
            }
        } else null

        val finalSavedDeadlineTime = if (finalDeadlineDate == null) null else normalizedDeadlineTime
        val finalSavedScheduledTime = if (finalScheduledDate == null && effectiveRecurrence == Recurrence.NONE) null else normalizedScheduledTime

        val formattedDepsCsv = DependencyGraphResolver.formatIdCsv(selectedDependencyIds)
        val taskToSave = if (existingTask != null) {
            existingTask.copy(
                title = title,
                description = description.trim(),
                tags = effectiveTags,
                contextTag = effectiveContextTag,
                estimatedDurationMinutes = effectiveDuration,
                energyLevel = effectiveEnergy,
                taskType = effectiveTaskType,
                isFrog = effectiveFrog,
                quadrant = effectiveQuadrant,
                priority = effectivePriority,
                impactScore = impactScore.toInt(),
                effortScore = effortScore.toInt(),
                deadlineDate = finalDeadlineDate,
                deadlineTime = finalSavedDeadlineTime,
                scheduledDate = finalScheduledDate,
                scheduledTime = finalSavedScheduledTime,
                isAutoScheduled = when {
                    existingTask.isScheduleLocked && !isScheduleLocked &&
                        finalScheduledDate == existingTask.scheduledDate &&
                        finalSavedScheduledTime == existingTask.scheduledTime -> true
                    finalScheduledDate != existingTask.scheduledDate || finalSavedScheduledTime != existingTask.scheduledTime -> false
                    else -> existingTask.isAutoScheduled
                },
                isScheduleLocked = isScheduleLocked,
                recurrence = effectiveRecurrence,
                recurrenceIntervalDays = if (effectiveRecurrence == Recurrence.CUSTOM) effectiveRecurrenceIntervalDays else 0,
                habitDate = effectiveHabitDate,
                isHabitual = effectiveRecurrence != Recurrence.NONE,
                goalId = selectedGoalId,
                dependsOnTaskIds = formattedDepsCsv,
                waitingFor = waitingFor.trim(),
                ifThenPlan = ifThenPlan.trim(),
                isAnxietyTask = isAnxietyTask,
                isPublicCommitment = isPublicCommitment,
                timeWindow = effectiveTimeWindow,
                workContext = effectiveWorkContext,
                schedulingCategory = if (effectiveTags != existingTask.tags) null else existingTask.schedulingCategory,
                targetRepetitions = targetRepetitions,
                completedRepetitions = existingTask.completedRepetitions.coerceAtMost(targetRepetitions),
                updatedAt = System.currentTimeMillis()
            )
        } else {
            TaskEntity(
                title = title,
                description = description.trim(),
                estimatedDurationMinutes = effectiveDuration,
                energyLevel = effectiveEnergy,
                taskType = effectiveTaskType,
                tags = effectiveTags,
                contextTag = effectiveContextTag,
                isFrog = effectiveFrog,
                quadrant = effectiveQuadrant,
                priority = effectivePriority,
                impactScore = impactScore.toInt(),
                effortScore = effortScore.toInt(),
                deadlineDate = finalDeadlineDate,
                deadlineTime = finalSavedDeadlineTime,
                scheduledDate = finalScheduledDate,
                scheduledTime = finalSavedScheduledTime,
                isScheduleLocked = isScheduleLocked,
                recurrence = effectiveRecurrence,
                recurrenceIntervalDays = if (effectiveRecurrence == Recurrence.CUSTOM) effectiveRecurrenceIntervalDays else 0,
                habitDate = effectiveHabitDate,
                isHabitual = effectiveRecurrence != Recurrence.NONE,
                goalId = selectedGoalId,
                dependsOnTaskIds = formattedDepsCsv,
                waitingFor = waitingFor.trim(),
                ifThenPlan = ifThenPlan.trim(),
                isAnxietyTask = isAnxietyTask,
                isPublicCommitment = isPublicCommitment,
                timeWindow = effectiveTimeWindow,
                workContext = effectiveWorkContext,
                targetRepetitions = targetRepetitions,
                completedRepetitions = 0
            )
        }
        onSave(taskToSave)
        onDismiss()
    }

    fun handleSaveReminder() {
        val callback = onSaveReminder ?: return
        if (rawInput.isBlank() || isSaving) return
        val cleanTitle = inferredReminder.cleanTitle.ifBlank { rawInput.trim() }
        if (cleanTitle.isBlank()) return
        isSaving = true

        val normalizedTime = effectiveReminderTime?.let { if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it }
        val alertsCsv = serializeAlertSpecs(reminderAlerts)
        val entity = if (editingReminder != null) {
            editingReminder.copy(
                title = cleanTitle,
                notes = reminderNotes.trim(),
                category = effectiveReminderCategory,
                eventDateMillis = startOfLocalDay(effectiveReminderDate),
                eventTimeMillis = normalizedTime,
                alertOffsetsMinutes = alertsCsv,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            EventReminderEntity(
                title = cleanTitle,
                notes = reminderNotes.trim(),
                category = effectiveReminderCategory,
                eventDateMillis = startOfLocalDay(effectiveReminderDate),
                eventTimeMillis = normalizedTime,
                alertOffsetsMinutes = alertsCsv
            )
        }
        callback(entity)
        onDismiss()
    }

    val editingTaskId = existingTask?.id
    val resolvedDeadlineMillis = remember(effectiveDeadlineDate, effectiveDeadlineTime) {
        if (effectiveDeadlineDate != null) {
            val timeOffset = effectiveDeadlineTime?.let { if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it }
                ?: (23 * 3_600_000L + 59 * 60_000L)
            startOfLocalDay(effectiveDeadlineDate) + timeOffset
        } else null
    }
    val recommendedSlots = remember(
        effectiveDuration,
        effectiveEnergy,
        effectiveScheduledDate,
        effectiveFrog,
        effectivePriority,
        resolvedDeadlineMillis,
        activeTasks,
        energyTimeline,
        preferences,
        editingTaskId,
        burnoutRiskState
    ) {
        TaskSlotRecommender.recommendSlots(
            durationMinutes = effectiveDuration.coerceAtLeast(10),
            energyLevel = effectiveEnergy,
            targetDateMillis = effectiveScheduledDate,
            deadlineMillis = resolvedDeadlineMillis,
            existingTasks = activeTasks,
            energyTimeline = energyTimeline,
            prefs = preferences,
            nowMillis = System.currentTimeMillis(),
            excludeTaskId = editingTaskId,
            isFrog = effectiveFrog,
            priority = effectivePriority,
            burnoutRiskState = burnoutRiskState
        )
    }

    val nestedScrollInterop = rememberNestedScrollInteropConnection()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowThemeV2Colors.SlateSurface,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 16.dp)
        ) {
            // Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = when {
                            isEditingReminder -> "Edit Reminder"
                            mode is SheetMode.Edit -> "Edit Task"
                            entryKind == ComposerEntryKind.REMINDER -> "New Reminder"
                            else -> "Smart Composer"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (entryKind == ComposerEntryKind.TASK) {
                        Surface(
                            onClick = { showShortcuts = !showShortcuts },
                            shape = RoundedCornerShape(50),
                            color = if (showShortcuts) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(
                                0.75.dp,
                                if (showShortcuts) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.SlateBorder
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("composer_shortcuts_toggle")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lightbulb,
                                    contentDescription = "Toggle syntax shortcuts",
                                    tint = if (showShortcuts) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.WarmAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Shortcuts",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (showShortcuts) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = NeuroFlowThemeV2Colors.TextSecondary)
                }
            }

            // Task | Reminder Mode Switcher (in Create mode when reminders are wired)
            if (mode is SheetMode.Create && !isEditingReminder && onSaveReminder != null) {
                Spacer(modifier = Modifier.height(6.dp))
                ComposerModeSwitcher(
                    selectedKind = entryKind,
                    onSelectKind = { entryKind = it }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Scrollable Body (keeps Pinned Footer always visible!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .nestedScroll(nestedScrollInterop)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (entryKind == ComposerEntryKind.REMINDER && onSaveReminder != null) {
                    ComposerReminderForm(
                        rawInput = rawInput,
                        onRawInputChange = {
                            rawInput = it
                            val parsed = TaskInferenceEngine.inferReminderFromInput(it)
                            if (parsed.eventDateMillis != null) reminderDateOverride = null
                            if (parsed.eventTimeMillis != null) {
                                reminderTimeOverride = null
                                reminderTimeCleared = false
                            }
                        },
                        inferredReminder = inferredReminder,
                        effectiveCategory = effectiveReminderCategory,
                        effectiveDateMillis = effectiveReminderDate,
                        effectiveTimeMillis = effectiveReminderTime,
                        selectedAlerts = reminderAlerts,
                        notes = reminderNotes,
                        onSelectCategory = { reminderCategoryOverride = it },
                        onSelectQuickDate = { reminderDateOverride = startOfLocalDay(it) },
                        onOpenDatePicker = {
                            datePickerTarget = "reminder"
                            showDatePicker = true
                        },
                        onOpenTimePicker = {
                            timePickerTarget = "reminder"
                            showTimePicker = true
                        },
                        onClearTime = {
                            reminderTimeOverride = null
                            reminderTimeCleared = true
                        },
                        onToggleAlert = { spec ->
                            reminderAlerts = if (spec in reminderAlerts) {
                                reminderAlerts - spec
                            } else {
                                reminderAlerts + spec
                            }
                        },
                        onAddAlert = { spec ->
                            reminderAlerts = reminderAlerts + spec
                        },
                        onRemoveAlert = { spec ->
                            reminderAlerts = reminderAlerts - spec
                        },
                        onOpenAddExactAlertPicker = {
                            pendingCustomAlertDateMillis = null
                            datePickerTarget = "custom_reminder_alert"
                            showDatePicker = true
                        },
                        onNotesChange = { reminderNotes = it }
                    )
                } else {
                    // Collapsible interactive 1-tap syntax shortcuts
                    AnimatedVisibility(visible = showShortcuts) {
                        ComposerSyntaxShortcutsStrip(
                            onInsertToken = { token ->
                                val alreadyPresent = rawInput.contains(token, ignoreCase = true)
                                if (!alreadyPresent) {
                                    rawInput = if (rawInput.isBlank()) "$token " else "${rawInput.trimEnd()} $token"
                                }
                            }
                        )
                    }

                    // Plain-English Input Field + Voice Dictation
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = {
                            rawInput = it
                            if (it.isNotBlank()) {
                                val newInferred = TaskInferenceEngine.inferFromInput(it, completedTasks)
                                if (newInferred.isDurationExplicit) userDurationOverride = null
                                if (newInferred.isEnergyExplicit) userEnergyOverride = null
                                if (newInferred.isPriorityExplicit) userPriorityOverride = null
                                if (newInferred.isQuadrantExplicit) userQuadrantOverride = null
                                if (newInferred.isFrog) userFrogOverride = null
                                if (newInferred.isRecurrenceExplicit) {
                                    userRecurrenceOverride = null
                                    userRecurrenceIntervalOverride = null
                                }
                                if (newInferred.isScheduledDateExplicit) {
                                    userScheduledDateOverride = null
                                    scheduledDateCleared = false
                                }
                                if (newInferred.scheduledTime != null) {
                                    userScheduledTimeOverride = null
                                    scheduledTimeCleared = false
                                }
                                if (newInferred.isDeadlineDateExplicit) {
                                    userDeadlineDateOverride = null
                                    deadlineDateCleared = false
                                }
                                if (newInferred.deadlineTime != null) {
                                    userDeadlineTimeOverride = null
                                    deadlineTimeCleared = false
                                }
                            }
                            val explicitTagMatches = Regex("""[@#]([a-zA-Z0-9_\-]+)""").findAll(it).map { m -> m.groupValues[1].lowercase(Locale.ROOT) }.toSet()
                            if (explicitTagMatches.isNotEmpty()) {
                                excludedTags = excludedTags.filterNot { tag -> explicitTagMatches.any { it.equals(tag, ignoreCase = true) } }.toSet()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        placeholder = {
                            Text(
                                "e.g. Debug auth crash 45m tomorrow 2pm urgent",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NeuroFlowThemeV2Colors.TextTertiary
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    try {
                                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak task (e.g. 'Ship quarterly patch 45m #high')")
                                        }
                                        speechLauncher.launch(intent)
                                    } catch (_: Exception) {}
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = "Voice Dictation",
                                    tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                            unfocusedBorderColor = NeuroFlowThemeV2Colors.SlateBorder
                        )
                    )

                    // Live Editable Summary Pills + Auto-Why Provenance
                    ComposerDeterministicSummaryBar(
                        rawInput = rawInput,
                        inferred = inferred,
                        effectiveDuration = effectiveDuration,
                        effectiveEnergy = effectiveEnergy,
                        effectivePriority = effectivePriority,
                        effectiveFrog = effectiveFrog,
                        effectiveScheduledDate = effectiveScheduledDate,
                        effectiveScheduledTime = effectiveScheduledTime,
                        effectiveDeadlineDate = effectiveDeadlineDate,
                        effectiveRecurrence = effectiveRecurrence,
                        effectiveRecurrenceIntervalDays = effectiveRecurrenceIntervalDays,
                        allActiveTags = allActiveTags,
                        suggestedAutoTags = suggestedAutoTags,
                        hasManualOverrides = hasManualOverrides,
                        onCycleDuration = {
                            val cycles = listOf(15, 25, 45, 60, 90, 120)
                            userDurationOverride = cycles.firstOrNull { it > effectiveDuration } ?: cycles.first()
                        },
                        onCycleEnergy = {
                            userEnergyOverride = when (effectiveEnergy) {
                                EnergyLevel.HIGH -> EnergyLevel.MEDIUM
                                EnergyLevel.MEDIUM -> EnergyLevel.LOW
                                EnergyLevel.LOW -> EnergyLevel.HIGH
                            }
                        },
                        onSelectToday = {
                            scheduledDateCleared = false
                            userScheduledDateOverride = initialDate ?: todayStart
                        },
                        onSelectInbox = {
                            userScheduledDateOverride = null
                            scheduledDateCleared = true
                            if (effectiveRecurrence == Recurrence.NONE) {
                                userScheduledTimeOverride = null
                                scheduledTimeCleared = true
                            }
                        },
                        onCyclePriority = {
                            userPriorityOverride = when (effectivePriority) {
                                Priority.HIGH -> Priority.MEDIUM
                                Priority.MEDIUM -> Priority.LOW
                                Priority.LOW -> Priority.HIGH
                            }
                        },
                        onToggleFrog = { userFrogOverride = !effectiveFrog },
                        onRemoveTag = { removeTag(it) },
                        onResetAuto = { resetManualOverrides() },
                        effectiveWorkContext = effectiveWorkContext,
                        inferredAutoContext = inferredAutoContext,
                        onCycleWorkContext = {
                            val entries = TaskWorkContext.entries
                            val nextIdx = (entries.indexOf(effectiveWorkContext) + 1) % entries.size
                            userWorkContextOverride = entries[nextIdx]
                        }
                    )

                    // Prominent Real Deterministic Circadian Slot Card (1-Tap Apply!)
                    ComposerSlotRecommendationCard(
                        recommendedSlots = recommendedSlots,
                        effectiveScheduledDate = effectiveScheduledDate,
                        effectiveScheduledTime = effectiveScheduledTime,
                        onApplySlot = { slot ->
                            userScheduledDateOverride = slot.dayStartMillis
                            scheduledDateCleared = false
                            userScheduledTimeOverride = slot.timeOfDayOffsetMillis
                            scheduledTimeCleared = false
                        },
                        onClearSlot = {
                            userScheduledDateOverride = null
                            scheduledDateCleared = true
                            userScheduledTimeOverride = null
                            scheduledTimeCleared = true
                        }
                    )

                    // Progressive Disclosure: Clean 3-Tab Manual Options
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { isExpanded = !isExpanded }
                            .padding(vertical = 4.dp)
                            .semantics { role = Role.Button }
                            .testTag("composer_more_options_toggle"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isExpanded) "Hide More Options" else "More Options (Schedule, Links, Boosters)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        ComposerManualOptionsSection(
                            selectedTab = selectedManualTab,
                            onSelectTab = { selectedManualTab = it },
                            effectivePriority = effectivePriority,
                            effectiveFrog = effectiveFrog,
                            effectiveQuadrant = effectiveQuadrant,
                            effectiveEnergy = effectiveEnergy,
                            effectiveTaskType = effectiveTaskType,
                            allActiveTags = allActiveTags,
                            effectiveDeadlineDate = effectiveDeadlineDate,
                            effectiveDeadlineTime = effectiveDeadlineTime,
                            effectiveScheduledDate = effectiveScheduledDate,
                            effectiveScheduledTime = effectiveScheduledTime,
                            recurrence = effectiveRecurrence,
                            recurrenceIntervalDays = effectiveRecurrenceIntervalDays,
                            isScheduleLocked = isScheduleLocked,
                            impactScore = impactScore,
                            effortScore = effortScore,
                            description = description,
                            availableGoals = availableGoals,
                            selectedGoalId = selectedGoalId,
                            candidateDependencyTasks = activeTasks,
                            allTasksForCycleCheck = activeTasks,
                            editingTaskId = editingTaskId,
                            selectedDependencyIds = selectedDependencyIds,
                            waitingFor = waitingFor,
                            ifThenPlan = ifThenPlan,
                            isAnxietyTask = isAnxietyTask,
                            isPublicCommitment = isPublicCommitment,
                            onCyclePriority = {
                                userPriorityOverride = when (effectivePriority) {
                                    Priority.HIGH -> Priority.MEDIUM
                                    Priority.MEDIUM -> Priority.LOW
                                    Priority.LOW -> Priority.HIGH
                                }
                            },
                            onToggleFrog = { userFrogOverride = !effectiveFrog },
                            onSelectQuadrant = { userQuadrantOverride = it },
                            onSelectEnergy = { userEnergyOverride = it },
                            onSelectTaskType = { userTaskTypeOverride = it },
                            onToggleTag = { toggleTag(it) },
                            onPickDeadlineDate = {
                                datePickerTarget = "deadline"
                                showDatePicker = true
                            },
                            onClearDeadlineDate = {
                                userDeadlineDateOverride = null
                                deadlineDateCleared = true
                                userDeadlineTimeOverride = null
                                deadlineTimeCleared = true
                            },
                            onPickDeadlineTime = {
                                timePickerTarget = "deadline"
                                showTimePicker = true
                            },
                            onClearDeadlineTime = {
                                userDeadlineTimeOverride = null
                                deadlineTimeCleared = true
                            },
                            onPickScheduledDate = {
                                datePickerTarget = "scheduled"
                                showDatePicker = true
                            },
                            onClearScheduledDate = {
                                userScheduledDateOverride = null
                                scheduledDateCleared = true
                                if (effectiveRecurrence == Recurrence.NONE) {
                                    userScheduledTimeOverride = null
                                    scheduledTimeCleared = true
                                }
                            },
                            onPickScheduledTime = {
                                timePickerTarget = "scheduled"
                                showTimePicker = true
                            },
                            onClearScheduledTime = {
                                userScheduledTimeOverride = null
                                scheduledTimeCleared = true
                            },
                            onSelectRecurrence = { userRecurrenceOverride = it },
                            onChangeRecurrenceInterval = { userRecurrenceIntervalOverride = it },
                            onToggleScheduleLocked = { isScheduleLocked = it },
                            onImpactChange = { impactScore = it },
                            onEffortChange = { effortScore = it },
                            onDescriptionChange = { description = it },
                            onSelectGoal = { goal ->
                                selectedGoalId = goal?.id
                                if (goal != null) {
                                    val goalTags = goal.tags.split(",")
                                        .map { it.trim().removePrefix("#").removePrefix("@") }
                                        .filter { it.isNotBlank() }
                                    if (goalTags.isNotEmpty()) {
                                        activeCustomTags = activeCustomTags + goalTags
                                    }
                                    if (goal.targetDate != null && effectiveDeadlineDate == null && !deadlineDateCleared) {
                                        val (goalDate, goalTime) = splitGoalDeadlineToTaskFields(goal.targetDate)
                                        userDeadlineDateOverride = goalDate
                                        if (goalTime != null && effectiveDeadlineTime == null && !deadlineTimeCleared) {
                                            userDeadlineTimeOverride = goalTime
                                        }
                                    }
                                }
                            },
                            onToggleDependency = { depId ->
                                selectedDependencyIds = if (depId in selectedDependencyIds) {
                                    selectedDependencyIds - depId
                                } else {
                                    selectedDependencyIds + depId
                                }
                            },
                            onWaitingForChange = { waitingFor = it },
                            onIfThenPlanChange = { ifThenPlan = it },
                            onToggleAnxietyTask = { isAnxietyTask = it },
                            onTogglePublicCommitment = { isPublicCommitment = it },
                            effectiveTimeWindow = effectiveTimeWindow,
                            onSelectTimeWindow = { userTimeWindowOverride = it },
                            effectiveWorkContext = effectiveWorkContext,
                            inferredAutoContext = inferredAutoContext,
                            onSelectWorkContext = { userWorkContextOverride = it },
                            targetRepetitions = targetRepetitions,
                            completedRepetitions = existingTask?.completedRepetitions ?: 0,
                            onTargetRepetitionsChange = { targetRepetitions = it.coerceIn(1, 100) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Pinned Contextual Save Footer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("composer_footer_section"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(
                    color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f),
                    thickness = 0.75.dp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (existingTask != null && entryKind == ComposerEntryKind.TASK && onDelete != null) {
                        if (confirmDeleteTask) {
                            OutlinedButton(
                                onClick = {
                                    onDelete(existingTask)
                                    onDismiss()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.RoseCoral),
                                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(52.dp)
                                    .testTag("composer_confirm_delete_btn")
                            ) {
                                Text("Confirm Delete", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        } else {
                            IconButton(
                                onClick = { confirmDeleteTask = true },
                                modifier = Modifier
                                    .size(52.dp)
                                    .testTag("composer_delete_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Delete task",
                                    tint = NeuroFlowThemeV2Colors.RoseCoral
                                )
                            }
                        }
                    }

                    val saveContainerColor = if (entryKind == ComposerEntryKind.REMINDER) {
                        reminderCategoryAccent(effectiveReminderCategory)
                    } else {
                        NeuroFlowThemeV2Colors.ElectricIndigo
                    }
                    Button(
                        onClick = {
                            if (!isSaving) {
                                if (entryKind == ComposerEntryKind.REMINDER && onSaveReminder != null) {
                                    handleSaveReminder()
                                } else {
                                    handleSaveTask()
                                }
                            }
                        },
                        enabled = rawInput.isNotBlank() && !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("composer_save_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = saveContainerColor,
                            contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(saveContainerColor)
                        )
                    ) {
                        val icon = when {
                            entryKind == ComposerEntryKind.REMINDER -> Icons.Default.NotificationsActive
                            mode is SheetMode.Edit -> Icons.Default.Check
                            else -> Icons.Default.Add
                        }
                        Icon(icon, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        val saveLabel = when {
                            entryKind == ComposerEntryKind.REMINDER -> {
                                if (isEditingReminder) "Save Reminder" else "Add ${effectiveReminderCategory.displayName} Reminder"
                            }
                            mode is SheetMode.Edit -> "Save Changes"
                            effectiveScheduledDate != null && effectiveScheduledTime != null -> {
                                val off = if (effectiveScheduledTime >= ONE_DAY_MILLIS) localTimeOfDayOffset(effectiveScheduledTime) else effectiveScheduledTime
                                val h = (off / 3_600_000L).toInt().coerceIn(0, 23)
                                val m = ((off % 3_600_000L) / 60_000L).toInt().coerceIn(0, 59)
                                val dayStr = if (startOfLocalDay(effectiveScheduledDate) == todayStart) "Today"
                                else SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(effectiveScheduledDate))
                                "Add to $dayStr · ${String.format(Locale.US, "%02d:%02d", h, m)}"
                            }
                            effectiveScheduledDate != null -> "Add to Day"
                            else -> "Save to Inbox"
                        }
                        Text(
                            text = saveLabel,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // DatePickerDialog (shared cleanly across Task scheduled/deadline, Reminder date & Custom Reminder Alert date)
        if (showDatePicker) {
            val initialDateMillis = when (datePickerTarget) {
                "deadline" -> effectiveDeadlineDate?.let { localStartOfDayToUtcDateMillis(it) }
                "reminder" -> localStartOfDayToUtcDateMillis(effectiveReminderDate)
                "custom_reminder_alert" -> localStartOfDayToUtcDateMillis(
                    (effectiveReminderDate - ONE_DAY_MILLIS).coerceAtLeast(todayStart)
                )
                else -> effectiveScheduledDate?.let { localStartOfDayToUtcDateMillis(it) }
            }
            key(datePickerTarget, initialDateMillis) {
                val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
                DatePickerDialog(
                    onDismissRequest = { showDatePicker = false },
                    confirmButton = {
                        TextButton(onClick = {
                            val selected = datePickerState.selectedDateMillis
                            if (selected != null) {
                                val localDate = utcDateMillisToLocalStartOfDay(selected)
                                when (datePickerTarget) {
                                    "deadline" -> {
                                        userDeadlineDateOverride = localDate
                                        deadlineDateCleared = false
                                    }
                                    "reminder" -> {
                                        reminderDateOverride = localDate
                                    }
                                    "custom_reminder_alert" -> {
                                        pendingCustomAlertDateMillis = localDate
                                        showDatePicker = false
                                        timePickerTarget = "custom_reminder_alert"
                                        showTimePicker = true
                                        return@TextButton
                                    }
                                    else -> {
                                        userScheduledDateOverride = localDate
                                        scheduledDateCleared = false
                                    }
                                }
                            }
                            showDatePicker = false
                        }) {
                            Text(if (datePickerTarget == "custom_reminder_alert") "Next: Pick Time" else "Confirm")
                        }
                    },
                    dismissButton = {
                        Row {
                            if (datePickerTarget != "reminder" && datePickerTarget != "custom_reminder_alert") {
                                TextButton(onClick = {
                                    if (datePickerTarget == "deadline") {
                                        userDeadlineDateOverride = null
                                        deadlineDateCleared = true
                                        userDeadlineTimeOverride = null
                                        deadlineTimeCleared = true
                                    } else {
                                        userScheduledDateOverride = null
                                        scheduledDateCleared = true
                                        if (effectiveRecurrence == Recurrence.NONE) {
                                            userScheduledTimeOverride = null
                                            scheduledTimeCleared = true
                                        }
                                    }
                                    showDatePicker = false
                                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
                            }
                            TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
                        }
                    }
                ) {
                    DatePicker(state = datePickerState)
                }
            }
        }

        // TimePickerDialog (shared cleanly across Task scheduled/deadline, Reminder time & Custom Reminder Alert time)
        if (showTimePicker) {
            val targetTime = when (timePickerTarget) {
                "deadline" -> effectiveDeadlineTime
                "reminder" -> effectiveReminderTime
                "custom_reminder_alert" -> 9 * 3_600_000L
                else -> effectiveScheduledTime
            }
            val offset = targetTime?.let { if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it }
            key(timePickerTarget, offset, pendingCustomAlertDateMillis) {
                val initialHour = offset?.let { (it / 3_600_000L).toInt().coerceIn(0, 23) } ?: 9
                val initialMinute = offset?.let { ((it % 3_600_000L) / 60_000L).toInt().coerceIn(0, 59) } ?: 0
                val timePickerState = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute)
                AlertDialog(
                    onDismissRequest = {
                        showTimePicker = false
                        pendingCustomAlertDateMillis = null
                    },
                    title = {
                        Text(if (timePickerTarget == "custom_reminder_alert") "Select Reminder Alert Time" else "Select Time")
                    },
                    text = { Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = timePickerState) } },
                    confirmButton = {
                        TextButton(onClick = {
                            val millis = timePickerState.hour * 3_600_000L + timePickerState.minute * 60_000L
                            when (timePickerTarget) {
                                "deadline" -> {
                                    userDeadlineTimeOverride = millis
                                    deadlineTimeCleared = false
                                    deadlineDateCleared = false
                                    if (effectiveDeadlineDate == null) {
                                        userDeadlineDateOverride = effectiveScheduledDate ?: initialDate ?: startOfLocalDay(System.currentTimeMillis())
                                    }
                                }
                                "reminder" -> {
                                    reminderTimeOverride = millis
                                    reminderTimeCleared = false
                                }
                                "custom_reminder_alert" -> {
                                    val alertDateStart = pendingCustomAlertDateMillis ?: todayStart
                                    val exactEpochMillis = alertDateStart + millis
                                    reminderAlerts = reminderAlerts + ReminderAlertSpec.ExactTime(exactEpochMillis)
                                    pendingCustomAlertDateMillis = null
                                }
                                else -> {
                                    userScheduledTimeOverride = millis
                                    scheduledTimeCleared = false
                                    scheduledDateCleared = false
                                    if (effectiveScheduledDate == null) {
                                        userScheduledDateOverride = effectiveDeadlineDate ?: initialDate ?: startOfLocalDay(System.currentTimeMillis())
                                    }
                                }
                            }
                            showTimePicker = false
                        }) {
                            Text(if (timePickerTarget == "custom_reminder_alert") "Add Alert" else "Confirm")
                        }
                    },
                    dismissButton = {
                        Row {
                            if (timePickerTarget != "custom_reminder_alert") {
                                TextButton(onClick = {
                                    when (timePickerTarget) {
                                        "deadline" -> {
                                            userDeadlineTimeOverride = null
                                            deadlineTimeCleared = true
                                        }
                                        "reminder" -> {
                                            reminderTimeOverride = null
                                            reminderTimeCleared = true
                                        }
                                        else -> {
                                            userScheduledTimeOverride = null
                                            scheduledTimeCleared = true
                                        }
                                    }
                                    showTimePicker = false
                                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
                            }
                            TextButton(onClick = {
                                showTimePicker = false
                                pendingCustomAlertDateMillis = null
                            }) { Text("Cancel") }
                        }
                    }
                )
            }
        }
    }
}
