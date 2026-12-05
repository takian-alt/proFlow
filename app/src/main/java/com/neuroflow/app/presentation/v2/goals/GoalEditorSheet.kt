package com.neuroflow.app.presentation.v2.goals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.data.local.entity.combineLocalDateAndTime
import com.neuroflow.app.data.local.entity.localStartOfDayToUtcDateMillis
import com.neuroflow.app.data.local.entity.localTimeOfDayOffset
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.utcDateMillisToLocalStartOfDay
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.domain.scheduler.TagPreferredWindow
import com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
import com.neuroflow.app.presentation.v2.composer.SMART_TAG_PRESETS
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GoalEditorSheet(
    existingGoal: GoalEntity? = null,
    allGoals: List<GoalEntity> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        description: String,
        targetDate: Long?,
        priority: Priority,
        tagsCsv: String,
        syncTagsToSteps: Boolean,
        dependsOnGoalIds: List<String>
    ) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val isEditing = existingGoal != null
    var title by remember(existingGoal?.id) { mutableStateOf(existingGoal?.title.orEmpty()) }
    var description by remember(existingGoal?.id) { mutableStateOf(existingGoal?.description.orEmpty()) }
    var priority by remember(existingGoal?.id) { mutableStateOf(existingGoal?.priority ?: Priority.MEDIUM) }
    var selectedDateStartMillis by remember(existingGoal?.id) {
        mutableStateOf(existingGoal?.targetDate?.let { startOfLocalDay(it) })
    }
    var selectedTimeHourMinute by remember(existingGoal?.id) {
        val initial = existingGoal?.targetDate?.let { millis ->
            val offset = localTimeOfDayOffset(millis)
            if (offset > 0L) {
                val totalMinutes = (offset / 60_000L).toInt().coerceIn(0, 23 * 60 + 59)
                (totalMinutes / 60) to (totalMinutes % 60)
            } else {
                null
            }
        }
        mutableStateOf(initial)
    }
    val combinedTargetDateMillis: Long? = remember(selectedDateStartMillis, selectedTimeHourMinute) {
        val dayStart = selectedDateStartMillis
        val hm = selectedTimeHourMinute
        if (dayStart != null && hm != null) {
            combineLocalDateAndTime(dayStart, hm.first, hm.second)
        } else {
            null
        }
    }
    var showDeadlineDatePicker by remember { mutableStateOf(false) }
    var showDeadlineTimePicker by remember { mutableStateOf(false) }
    var selectedTags by remember(existingGoal?.id) {
        mutableStateOf(
            existingGoal?.tags
                .orEmpty()
                .split(',')
                .map { it.trim().trimStart('#', '@') }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
        )
    }
    var selectedPrereqGoalIds by remember(existingGoal?.id) {
        mutableStateOf(DependencyGraphResolver.parseIdCsv(existingGoal?.dependsOnGoalIds.orEmpty()).toSet())
    }
    var customTagInput by remember { mutableStateOf("") }
    var syncTagsToExistingSteps by remember(existingGoal?.id) { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )

    fun addCustomTag() {
        val cleaned = customTagInput.trim().trimStart('#', '@')
        if (cleaned.isNotBlank() && selectedTags.none { it.equals(cleaned, ignoreCase = true) }) {
            selectedTags = selectedTags + cleaned
        }
        customTagInput = ""
    }

    val tagsCsv = selectedTags.joinToString(",")
    val autoScheduleHint = remember(tagsCsv, priority) {
        buildGoalAutoScheduleHint(priority = priority, tagsCsv = tagsCsv)
    }

    val otherGoals = remember(allGoals, existingGoal?.id) {
        allGoals.filter { it.id != existingGoal?.id }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowThemeV2Colors.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Flag,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (isEditing) "Edit Goal" else "New Goal",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Close goal editor",
                        tint = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Goal title") },
                placeholder = { Text("e.g. Launch Portfolio, Exam Prep, Marathon") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("goal_editor_title_input")
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Why / notes (optional)") },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            // Priority selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Goal Priority",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Triple(Priority.HIGH, "High", NeuroFlowThemeV2Colors.RoseCoral),
                        Triple(Priority.MEDIUM, "Medium", NeuroFlowThemeV2Colors.WarmAmber),
                        Triple(Priority.LOW, "Low", NeuroFlowPaletteV2.ReboundCyan)
                    ).forEach { (prio, label, color) ->
                        val selected = priority == prio
                        FilterChip(
                            selected = selected,
                            onClick = { priority = prio },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = color.copy(alpha = 0.2f),
                                selectedLabelColor = color
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("goal_editor_priority_${prio.name.lowercase()}")
                        )
                    }
                }
            }

            // Mandatory Goal Deadline (Date + Time — inherited by all steps)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Goal Deadline (Required · inherited by steps)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    if (combinedTargetDateMillis != null) {
                        Text(
                            text = formatGoalDeadlineLabel(combinedTargetDateMillis),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.WarmAmber
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Date selector surface
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(
                            1.dp,
                            if (selectedDateStartMillis != null) {
                                NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.55f)
                            } else {
                                NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.55f)
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .clickable { showDeadlineDatePicker = true }
                            .testTag("goal_deadline_picker_btn")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CalendarMonth,
                                contentDescription = "Pick goal deadline date",
                                tint = if (selectedDateStartMillis != null) {
                                    NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                } else {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "DATE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextTertiary
                                )
                                Text(
                                    text = selectedDateStartMillis?.let { formatGoalDateOnly(it) } ?: "Pick date",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selectedDateStartMillis != null) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selectedDateStartMillis != null) {
                                        NeuroFlowThemeV2Colors.TextPrimary
                                    } else {
                                        NeuroFlowThemeV2Colors.WarmAmber
                                    }
                                )
                            }
                        }
                    }

                    // Time selector surface
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(
                            1.dp,
                            if (selectedTimeHourMinute != null) {
                                NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.55f)
                            } else {
                                NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.55f)
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .clickable { showDeadlineTimePicker = true }
                            .testTag("goal_deadline_time_picker_btn")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = "Pick goal deadline time",
                                tint = if (selectedTimeHourMinute != null) {
                                    NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                } else {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "TIME",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextTertiary
                                )
                                Text(
                                    text = selectedTimeHourMinute?.let { (h, m) -> formatGoalTimeLabel(h, m) } ?: "Pick time",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = if (selectedTimeHourMinute != null) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selectedTimeHourMinute != null) {
                                        NeuroFlowThemeV2Colors.TextPrimary
                                    } else {
                                        NeuroFlowThemeV2Colors.WarmAmber
                                    }
                                )
                            }
                        }
                    }
                }

                // Quick Date presets
                val todayStart = remember { startOfLocalDay(System.currentTimeMillis()) }
                val datePresets = listOf(
                    "Today" to 0L,
                    "+3d" to (3L * ONE_DAY_MILLIS),
                    "+1w" to (7L * ONE_DAY_MILLIS),
                    "+2w" to (14L * ONE_DAY_MILLIS),
                    "+1m" to (30L * ONE_DAY_MILLIS)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    datePresets.forEach { (label, offset) ->
                        val presetMillis = todayStart + offset
                        val isSelected = selectedDateStartMillis != null &&
                            kotlin.math.abs(selectedDateStartMillis!! - presetMillis) < ONE_DAY_MILLIS
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedDateStartMillis = presetMillis },
                            label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 40.dp)
                        )
                    }
                }

                // Quick Time presets
                val timePresets = listOf(
                    "9:00 AM" to (9 to 0),
                    "12:00 PM" to (12 to 0),
                    "5:00 PM" to (17 to 0),
                    "9:00 PM" to (21 to 0)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    timePresets.forEach { (label, hm) ->
                        val isSelected = selectedTimeHourMinute == hm
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedTimeHourMinute = hm },
                            label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 40.dp)
                        )
                    }
                }

                if (combinedTargetDateMillis == null) {
                    val missingText = when {
                        selectedDateStartMillis == null && selectedTimeHourMinute == null ->
                            "Select both a deadline date and time so steps inherit exact urgency."
                        selectedDateStartMillis == null ->
                            "Pick a deadline date to complete this goal's schedule."
                        else ->
                            "Pick a deadline time to complete this goal's schedule."
                    }
                    Text(
                        text = missingText,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.testTag("goal_deadline_validation_hint")
                    )
                }
            }

            // Tags section (quick scheduling presets + custom tag entry)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Goal Tags (flow to steps & guide Auto-Schedule)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )

                if (selectedTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        selectedTags.forEach { tag ->
                            InputChip(
                                selected = true,
                                onClick = { selectedTags = selectedTags.filterNot { it.equals(tag, ignoreCase = true) } },
                                label = { Text("#$tag", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove $tag tag",
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                modifier = Modifier.heightIn(min = 36.dp)
                            )
                        }
                    }
                }

                // Quick-pick smart scheduling tags
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SMART_TAG_PRESETS.forEach { preset ->
                        val isSelected = selectedTags.any { it.equals(preset.tag, ignoreCase = true) }
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedTags = if (isSelected) {
                                    selectedTags.filterNot { it.equals(preset.tag, ignoreCase = true) }
                                } else {
                                    selectedTags + preset.tag
                                }
                            },
                            label = {
                                Text(
                                    "${preset.emoji} ${preset.tag}",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("goal_tag_preset_${preset.tag}")
                        )
                    }
                }

                // Custom tag input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customTagInput,
                        onValueChange = { customTagInput = it },
                        placeholder = { Text("Add custom tag (e.g. thesis, fitness)...", fontSize = 13.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addCustomTag() }),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("goal_custom_tag_input")
                    )
                    FilledTonalIconButton(
                        onClick = { addCustomTag() },
                        enabled = customTagInput.isNotBlank(),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("goal_custom_tag_add_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add custom tag")
                    }
                }

                if (isEditing) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sync deadline, priority & tags to active steps",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = syncTagsToExistingSteps,
                            onCheckedChange = { syncTagsToExistingSteps = it }
                        )
                    }
                }
            }

            // Prerequisite Goals selector (Goal-level dependencies)
            if (otherGoals.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Prerequisite Goals (finish before starting this goal)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        otherGoals.forEach { candidate ->
                            val isSelected = candidate.id in selectedPrereqGoalIds
                            val wouldCycle = existingGoal?.let {
                                DependencyGraphResolver.wouldCreateGoalCycle(it.id, candidate.id, allGoals)
                            } ?: false
                            FilterChip(
                                selected = isSelected,
                                enabled = !wouldCycle || isSelected,
                                onClick = {
                                    selectedPrereqGoalIds = if (isSelected) {
                                        selectedPrereqGoalIds - candidate.id
                                    } else {
                                        selectedPrereqGoalIds + candidate.id
                                    }
                                },
                                label = {
                                    Text(
                                        text = if (wouldCycle && !isSelected) "${candidate.title} (cycle)" else candidate.title,
                                        fontSize = 12.sp
                                    )
                                },
                                modifier = Modifier.heightIn(min = 40.dp)
                            )
                        }
                    }
                }
            }

            // Live Auto-Schedule behavior preview
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp)
                    )
                    Text(
                        text = autoScheduleHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        lineHeight = 17.sp
                    )
                }
            }

            // Save & Delete buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isEditing && onDelete != null) {
                    if (confirmDelete) {
                        OutlinedButton(
                            onClick = { onDelete() },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.RoseCoral),
                            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Confirm Delete", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    } else {
                        IconButton(
                            onClick = { confirmDelete = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "Delete goal",
                                tint = NeuroFlowThemeV2Colors.RoseCoral
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        val validDeadline = combinedTargetDateMillis
                        if (title.isNotBlank() && validDeadline != null) {
                            onSave(
                                title.trim(),
                                description.trim(),
                                validDeadline,
                                priority,
                                tagsCsv,
                                isEditing && syncTagsToExistingSteps,
                                selectedPrereqGoalIds.toList()
                            )
                        }
                    },
                    enabled = title.isNotBlank() && combinedTargetDateMillis != null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("goal_editor_save_btn")
                ) {
                    Text(
                        text = if (isEditing) "Save Goal" else "Create Goal",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    if (showDeadlineDatePicker) {
        val initialUtc = selectedDateStartMillis?.let { localStartOfDayToUtcDateMillis(it) }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtc)
        DatePickerDialog(
            onDismissRequest = { showDeadlineDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { utcMillis ->
                        selectedDateStartMillis = utcDateMillisToLocalStartOfDay(utcMillis)
                    }
                    showDeadlineDatePicker = false
                }) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeadlineDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showDeadlineTimePicker) {
        val initialHour = selectedTimeHourMinute?.first ?: 17
        val initialMinute = selectedTimeHourMinute?.second ?: 0
        val timePickerState = rememberTimePickerState(
            initialHour = initialHour,
            initialMinute = initialMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showDeadlineTimePicker = false },
            containerColor = NeuroFlowPaletteV2.SurfaceCard,
            title = {
                Text(
                    text = "Goal Deadline Time",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(state = timePickerState)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        selectedTimeHourMinute = timePickerState.hour to timePickerState.minute
                        showDeadlineTimePicker = false
                    },
                    modifier = Modifier.testTag("goal_deadline_time_confirm_btn")
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeadlineTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun formatGoalDateOnly(dayStartMillis: Long): String {
    val today = startOfLocalDay(System.currentTimeMillis())
    val day = startOfLocalDay(dayStartMillis)
    return when {
        day == today -> "Today"
        day == today + ONE_DAY_MILLIS -> "Tomorrow"
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(dayStartMillis))
    }
}

private fun formatGoalTimeLabel(hour: Int, minute: Int): String {
    val h = hour.coerceIn(0, 23)
    val m = minute.coerceIn(0, 59)
    val amPm = if (h < 12) "AM" else "PM"
    val h12 = when {
        h == 0 -> 12
        h > 12 -> h - 12
        else -> h
    }
    return String.format(Locale.US, "%d:%02d %s", h12, m, amPm)
}

internal fun buildGoalAutoScheduleHint(priority: Priority, tagsCsv: String): String {
    val profiles = TaskTagSchedulingProfile.profilesFor(tagsCsv)
    val windowLabel = when (profiles.firstOrNull()?.preferredWindow) {
        TagPreferredWindow.MORNING -> "Peak Morning focus blocks"
        TagPreferredWindow.MIDDAY -> "Midday plateau windows"
        TagPreferredWindow.EVENING -> "Afternoon / Evening rebound windows"
        else -> "best open energy-matched slots"
    }
    val boostLabel = when (priority) {
        Priority.HIGH -> "High-priority boost (+6 strategic score)"
        Priority.MEDIUM -> "Standard goal alignment boost"
        Priority.LOW -> "Flexible background progress"
    }
    return "Auto-Schedule: $boostLabel · routes steps into $windowLabel."
}
