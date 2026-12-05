package com.neuroflow.app.presentation.v2.goals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.dependencyIds
import com.neuroflow.app.domain.assistant.GoalBreakdownMilestone
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoalTaskDependencyPickerSheet(
    task: TaskEntity,
    previousSiblingTask: TaskEntity?,
    sameGoalTasks: List<TaskEntity>,
    otherActiveTasks: List<TaskEntity>,
    allTasks: List<TaskEntity>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedIds by remember(task.id) {
        mutableStateOf(task.dependencyIds().toSet())
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )

    val candidateGoalTasks = remember(sameGoalTasks, task.id) {
        sameGoalTasks.filter { it.id != task.id && it.status != TaskStatus.COMPLETED }
    }
    val candidateExternalTasks = remember(otherActiveTasks, task.id) {
        otherActiveTasks
            .filter { it.id != task.id && it.status != TaskStatus.COMPLETED }
            .take(15)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("goal_task_dependency_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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
                    Icon(
                        imageVector = Icons.Default.Link,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Task Dependencies",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowPaletteV2.TextPrimary
                        )
                        Text(
                            text = "Must finish before '${task.title}'",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close dependency picker",
                        tint = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
            }

            if (previousSiblingTask != null && previousSiblingTask.status != TaskStatus.COMPLETED) {
                val prevWouldCycle = DependencyGraphResolver.wouldCreateTaskCycle(
                    taskId = task.id,
                    candidatePrereqId = previousSiblingTask.id,
                    allTasks = allTasks
                )
                val alreadyLinked = previousSiblingTask.id in selectedIds
                if (!prevWouldCycle) {
                    FilledTonalButton(
                        onClick = {
                            selectedIds = if (alreadyLinked) {
                                selectedIds - previousSiblingTask.id
                            } else {
                                selectedIds + previousSiblingTask.id
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.2f),
                            contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("goal_dep_quick_previous_btn")
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (alreadyLinked) {
                                "Unlink step above: ${previousSiblingTask.title}"
                            } else {
                                "Depends on step above: ${previousSiblingTask.title}"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (candidateGoalTasks.isNotEmpty()) {
                Text(
                    text = "Steps in this goal",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                candidateGoalTasks.forEach { candidate ->
                    val isChecked = candidate.id in selectedIds
                    val wouldCycle = DependencyGraphResolver.wouldCreateTaskCycle(task.id, candidate.id, allTasks)
                    DependencyTaskToggleRow(
                        title = candidate.title,
                        subtitle = if (wouldCycle && !isChecked) "Would create a circular loop" else null,
                        checked = isChecked,
                        enabled = !wouldCycle || isChecked,
                        onToggle = {
                            selectedIds = if (isChecked) selectedIds - candidate.id else selectedIds + candidate.id
                        }
                    )
                }
            }

            if (candidateExternalTasks.isNotEmpty()) {
                Text(
                    text = "Other active tasks",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                candidateExternalTasks.forEach { candidate ->
                    val isChecked = candidate.id in selectedIds
                    val wouldCycle = DependencyGraphResolver.wouldCreateTaskCycle(task.id, candidate.id, allTasks)
                    DependencyTaskToggleRow(
                        title = candidate.title,
                        subtitle = if (wouldCycle && !isChecked) "Would create a circular loop" else null,
                        checked = isChecked,
                        enabled = !wouldCycle || isChecked,
                        onToggle = {
                            selectedIds = if (isChecked) selectedIds - candidate.id else selectedIds + candidate.id
                        }
                    )
                }
            }

            if (candidateGoalTasks.isEmpty() && candidateExternalTasks.isEmpty()) {
                Text(
                    text = "Add another active task first to create a dependency.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { selectedIds = emptySet() },
                    enabled = selectedIds.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Clear")
                }
                Button(
                    onClick = { onSave(selectedIds) },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .weight(1.5f)
                        .heightIn(min = 48.dp)
                        .testTag("goal_dep_save_btn")
                ) {
                    Text("Save Links", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DependencyTaskToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = { if (enabled) onToggle() },
        shape = RoundedCornerShape(12.dp),
        color = if (checked) {
            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
        } else {
            NeuroFlowPaletteV2.SurfaceElevated
        },
        border = BorderStroke(
            1.dp,
            if (checked) NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.55f)
            else NeuroFlowPaletteV2.BorderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = checked,
                enabled = enabled,
                onCheckedChange = { if (enabled) onToggle() }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
                    color = if (enabled) NeuroFlowPaletteV2.TextPrimary else NeuroFlowThemeV2Colors.TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.RoseCoral
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoalDependencyPickerSheet(
    goal: GoalEntity,
    allGoals: List<GoalEntity>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedIds by remember(goal.id) {
        mutableStateOf(DependencyGraphResolver.parseIdCsv(goal.dependsOnGoalIds).toSet())
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )
    val candidates = remember(allGoals, goal.id) {
        allGoals.filter { it.id != goal.id }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("goal_dependency_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Prerequisite Goals",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowPaletteV2.TextPrimary
                    )
                    Text(
                        text = "Tasks in '${goal.title}' wait until selected goals are accomplished",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close prerequisite goals",
                        tint = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
            }

            if (candidates.isEmpty()) {
                Text(
                    text = "Create another goal first to set a prerequisite.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            } else {
                candidates.forEach { candidate ->
                    val isChecked = candidate.id in selectedIds
                    val wouldCycle = DependencyGraphResolver.wouldCreateGoalCycle(
                        goalId = goal.id,
                        candidatePrereqGoalId = candidate.id,
                        allGoals = allGoals
                    )
                    val subtitle = when {
                        wouldCycle && !isChecked -> "Would create a circular goal loop"
                        !candidate.isActive -> "Accomplished"
                        else -> "Active goal"
                    }
                    DependencyTaskToggleRow(
                        title = candidate.title,
                        subtitle = subtitle,
                        checked = isChecked,
                        enabled = !wouldCycle || isChecked,
                        onToggle = {
                            selectedIds = if (isChecked) selectedIds - candidate.id else selectedIds + candidate.id
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { selectedIds = emptySet() },
                    enabled = selectedIds.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Clear")
                }
                Button(
                    onClick = { onSave(selectedIds) },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .weight(1.5f)
                        .heightIn(min = 48.dp)
                        .testTag("goal_prereq_save_btn")
                ) {
                    Text("Save Goal Links", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
internal fun AccomplishedGoalsArchiveCard(
    accomplished: List<GoalSummaryUi>,
    onOpenGoal: (String) -> Unit,
    onReopenGoal: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("accomplished_goals_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = { expanded = !expanded },
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("accomplished_goals_toggle")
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
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Accomplished Goals (${accomplished.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "Collapse accomplished goals" else "Expand accomplished goals",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            if (expanded) {
                accomplished.forEach { summary ->
                    Surface(
                        onClick = { onOpenGoal(summary.goal.id) },
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = summary.goal.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val doneDate = summary.goal.completedAt?.let { formatGoalDeadlineLabel(it) }
                                Text(
                                    text = buildString {
                                        append("${summary.completedTasks}/${summary.totalTasks} · 100%")
                                        if (doneDate != null) append(" · $doneDate")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.OptimalEmerald
                                )
                            }
                            TextButton(
                                onClick = { onReopenGoal(summary.goal.id) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("reopen_goal_btn_${summary.goal.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reopen", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartBreakdownPreviewSheet(
    milestones: List<GoalBreakdownMilestone>,
    onApply: (List<GoalBreakdownMilestone>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedIndices by remember(milestones) {
        mutableStateOf(milestones.indices.toSet())
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("smart_breakdown_preview_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Smart Goal Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowPaletteV2.TextPrimary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close breakdown preview",
                        tint = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
            }
            Text(
                text = "Choose which milestones and action steps to add to your Outline:",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowPaletteV2.TextSecondary
            )

            milestones.forEachIndexed { index, milestone ->
                val isChecked = index in selectedIndices
                Surface(
                    onClick = {
                        selectedIndices = if (isChecked) selectedIndices - index else selectedIndices + index
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (isChecked) NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.6f)
                        else NeuroFlowPaletteV2.BorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { checked ->
                                selectedIndices = if (checked) selectedIndices + index else selectedIndices - index
                            }
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = milestone.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowPaletteV2.TextPrimary
                            )
                            milestone.subtasks.forEach { sub ->
                                Text(
                                    text = "• $sub",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeuroFlowPaletteV2.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val chosen = milestones.filterIndexed { i, _ -> i in selectedIndices }
                        onApply(chosen)
                    },
                    enabled = selectedIndices.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .testTag("apply_smart_breakdown_button")
                ) {
                    Text("Add Selected", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
