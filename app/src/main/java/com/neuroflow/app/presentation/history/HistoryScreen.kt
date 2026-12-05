package com.neuroflow.app.presentation.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.presentation.common.TagChip
import com.neuroflow.app.presentation.common.formatDurationFloat
import com.neuroflow.app.presentation.v2.theme.LocalNeuroFlowColors
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    hideTopBar: Boolean = false,
    onNavigateToLogTime: () -> Unit = {},
    viewModel: HistoryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTaskId by remember { mutableStateOf<String?>(null) }
    var selectedSessions by remember { mutableStateOf<List<TimeSessionEntity>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val selectedTask = selectedTaskId?.let { id -> uiState.completedTasks.find { it.id == id } }

    Scaffold(
        topBar = {
            if (!hideTopBar) {
                TopAppBar(
                    title = { Text("History") },
                    actions = {
                        IconButton(onClick = onNavigateToLogTime) {
                            Icon(Icons.Default.Add, contentDescription = "Log Time Manually")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        titleContentColor = MaterialTheme.colorScheme.onPrimary,
                        actionIconContentColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        when {
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize().padding(innerPadding), Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            !uiState.hasAnyCompletedTasks -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "No completed tasks yet.\nStart completing tasks to see them here!",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onNavigateToLogTime) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Log Past Focus Time")
                    }
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    HistoryDateRangeFilters(
                        selected = uiState.selectedDateRange,
                        onSelected = viewModel::updateDateRange
                    )

                    if (uiState.availableTags.isNotEmpty()) {
                        HistoryTagFilters(
                            tags = uiState.availableTags,
                            selectedTag = uiState.selectedTag,
                            onSelected = viewModel::updateTagFilter
                        )
                    }

                    if (uiState.completedTasks.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No completed tasks in this date range.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            items(uiState.completedTasks, key = { it.id }) { task ->
                                HistoryTaskRow(
                                    task = task,
                                    onClick = {
                                        scope.launch {
                                            selectedSessions = viewModel.getSessionsForTask(task.id)
                                            selectedTaskId = task.id
                                        }
                                    },
                                    onDelete = {
                                        viewModel.deleteTask(task)
                                        scope.launch {
                                            val result = snackbarHostState.showSnackbar(
                                                message = "Task deleted",
                                                actionLabel = "Undo",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                viewModel.undoDeleteTask(task)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selectedTask?.let { task ->
        HistoryDetailSheet(
            task = task,
            sessions = selectedSessions,
            onRestore = {
                viewModel.restoreTask(task)
                selectedTaskId = null
                scope.launch {
                    snackbarHostState.showSnackbar(
                        message = "Task reopened and moved to active",
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onDismiss = { selectedTaskId = null }
        )
    }
}

@Composable
private fun HistoryTagFilters(
    tags: List<String>,
    selectedTag: String?,
    onSelected: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedTag == null,
            onClick = { onSelected(null) },
            label = { Text("All tags") }
        )
        tags.forEach { tag ->
            FilterChip(
                selected = selectedTag == tag,
                onClick = { onSelected(tag) },
                label = { Text(tag) }
            )
        }
    }
}

@Composable
private fun HistoryDateRangeFilters(
    selected: HistoryDateRange,
    onSelected: (HistoryDateRange) -> Unit
) {
    val options = listOf(
        HistoryDateRange.ALL to "All",
        HistoryDateRange.TODAY to "Today",
        HistoryDateRange.LAST_7_DAYS to "7 Days",
        HistoryDateRange.LAST_30_DAYS to "30 Days"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (range, label) ->
            FilterChip(
                selected = selected == range,
                onClick = { onSelected(range) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
private fun HistoryTaskRow(task: TaskEntity, onClick: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                Icons.Filled.CheckCircle,
                "Completed",
                tint = NeuroFlowThemeV2Colors.BioMint,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.Medium,
                        textDecoration = TextDecoration.LineThrough
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))

                if (task.estimationErrorMape != null || task.totalTimeTrackedMinutes > 0) {
                    // MAPE
                    task.estimationErrorMape?.let { mape ->
                        val color = when {
                            mape < 20f -> NeuroFlowThemeV2Colors.BioMint
                            mape < 50f -> LocalNeuroFlowColors.current.energyRecovery
                            else -> NeuroFlowThemeV2Colors.SolarAmber
                        }
                        Text(
                            text = "MAPE: ${String.format("%.1f", mape)}%",
                            fontSize = 12.sp,
                            color = color,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Text(
                        text = "⏱ Time Tracking: ${formatDurationFloat(task.totalTimeTrackedMinutes)} spent",
                        fontSize = 12.sp,
                        color = LocalNeuroFlowColors.current.energyRecovery
                    )
                    Text(
                        text = "📊 Sessions: ${task.sessionCount} session${if (task.sessionCount != 1) "s" else ""}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "No time tracking",
                        fontSize = 12.sp,
                        color = NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.75f)
                    )
                }

                if (task.tags.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        task.tags.split(",").filter { it.isNotBlank() }.take(3).forEach { tag ->
                            TagChip(tag.trim())
                        }
                    }
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp).align(Alignment.CenterVertically)) {
                Icon(Icons.Filled.Delete, "Delete", tint = NeuroFlowThemeV2Colors.RoseCoral, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryDetailSheet(
    task: TaskEntity,
    sessions: List<TimeSessionEntity>,
    onRestore: () -> Unit,
    onDismiss: () -> Unit
) {
    val sdf = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
    val dateOnlySdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    task.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close sheet")
                }
            }
            if (task.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(task.description, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))

            // ── Classification ────────────────────────────────────────────────
            DetailSection("Classification") {
                DetailRow("Quadrant", when (task.quadrant.name) {
                    "DO_FIRST"  -> "Q1: Do First"
                    "SCHEDULE"  -> "Q2: Schedule"
                    "DELEGATE"  -> "Q3: Delegate"
                    "ELIMINATE" -> "Q4: On Hold"
                    else        -> task.quadrant.name
                })
                DetailRow("Priority", task.priority.name)
                DetailRow("Task Type", when (task.taskType) {
                    TaskType.ANALYTICAL  -> "🧠 Analytical"
                    TaskType.CREATIVE    -> "🎨 Creative"
                    TaskType.ADMIN       -> "📋 Admin"
                    TaskType.PHYSICAL    -> "💪 Physical"
                    TaskType.GENERAL     -> "📌 General"
                    TaskType.MINDFULNESS -> "🧘 Mindfulness"
                })
                DetailRow("Energy Level", when (task.energyLevel) {
                    EnergyLevel.HIGH   -> "🔴 High"
                    EnergyLevel.MEDIUM -> "🟡 Medium"
                    EnergyLevel.LOW    -> "🟢 Low"
                })
                if (task.contextTag.isNotBlank()) DetailRow("Context", task.contextTag)
                if (task.tags.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text("Tags", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        task.tags.split(",").filter { it.isNotBlank() }.forEach { TagChip(it.trim()) }
                    }
                }
            }

            // ── Scoring ───────────────────────────────────────────────────────
            DetailSection("Scoring") {
                DetailRow("Impact", "${task.impactScore}/100")
                DetailRow("Value", "${task.valueScore}/100")
                DetailRow("Effort", "${task.effortScore}/100")
                DetailRow("Enjoyment", "${task.enjoymentScore}/100")
            }

            // ── Timing ────────────────────────────────────────────────────────
            DetailSection("Timing") {
                val resolvedDeadline = task.resolveDeadlineEpochMillis()
                if (resolvedDeadline != null) {
                    val formatted = if (task.deadlineTime != null) sdf.format(Date(resolvedDeadline)) else dateOnlySdf.format(Date(resolvedDeadline))
                    DetailRow("Deadline", formatted)
                }
                val resolvedScheduled = task.resolveScheduledEpochMillis()
                if (resolvedScheduled != null) {
                    val formatted = if (task.scheduledTime != null) sdf.format(Date(resolvedScheduled)) else dateOnlySdf.format(Date(resolvedScheduled))
                    DetailRow("Scheduled", formatted)
                }
                if (task.estimatedDurationMinutes > 0)
                    DetailRow("Estimated", "${task.estimatedDurationMinutes} min")
                if (task.recurrence.name != "NONE") {
                    val recLabel = when (task.recurrence.name) {
                        "DAILY"   -> "Daily"
                        "WEEKLY"  -> "Weekly"
                        "MONTHLY" -> "Monthly"
                        "CUSTOM"  -> "Every ${task.recurrenceIntervalDays} day(s)"
                        else      -> task.recurrence.name
                    }
                    DetailRow("Recurrence", recLabel)
                }
                if (task.isScheduleLocked) DetailRow("Schedule", "🔒 Locked")
            }

            // ── Neuro Boost ───────────────────────────────────────────────────
            DetailSection("Neuro Boost") {
                if (task.isFrog) DetailRow("Frog", "🐸 Yes — hardest task first")
                if (task.isPublicCommitment) DetailRow("Public Commitment", "📢 Yes")
                if (task.isAnxietyTask) DetailRow("Anxiety Task", "😰 Yes")
                if (task.goalRiskLevel > 0) DetailRow("Goal Risk", when (task.goalRiskLevel) {
                    1 -> "⚠ At Risk"
                    2 -> "🚨 Critical"
                    else -> "None"
                })
                if (task.ifThenPlan.isNotBlank()) DetailRow("Step-by-step Plan", task.ifThenPlan)
                if (task.waitingFor.isNotBlank()) DetailRow("Waiting For", task.waitingFor)
                if (task.dependsOnTaskIds.isNotBlank()) DetailRow("Depends On", task.dependsOnTaskIds)
            }

            // ── Time Tracking ─────────────────────────────────────────────────
            DetailSection("Time Tracking") {
                DetailRow("Total Time", formatDurationFloat(task.totalTimeTrackedMinutes))
                DetailRow("Sessions", "${sessions.size}")
                if (sessions.isNotEmpty()) {
                    val avg = task.totalTimeTrackedMinutes / sessions.size
                    DetailRow("Avg Session", formatDurationFloat(avg))
                }
                task.actualDurationMinutes?.let { DetailRow("Actual Duration", formatDurationFloat(it)) }
                task.estimationErrorMape?.let {
                    val color = when {
                        it < 20f -> NeuroFlowThemeV2Colors.BioMint
                        it < 50f -> LocalNeuroFlowColors.current.energyRecovery
                        else     -> NeuroFlowThemeV2Colors.SolarAmber
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Text("MAPE", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${String.format("%.1f", it)}%", fontSize = 13.sp, color = color, fontWeight = FontWeight.Medium)
                    }
                }
                if (task.habitStreak > 0) DetailRow("Habit Streak", "🔥 ${task.habitStreak}")
                if (task.postponeCount > 0) DetailRow("Deferred", "${task.postponeCount}×")
                task.completedAt?.let { DetailRow("Completed", sdf.format(Date(it))) }
            }

            // ── Session Details ───────────────────────────────────────────────
            if (sessions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Session Details", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(8.dp))
                sessions.forEachIndexed { index, session ->
                    val dateFormatted = remember(session.startedAt) {
                        sdf.format(Date(session.startedAt))
                    }
                    com.neuroflow.app.presentation.v2.common.UpgradedHistorySessionRow(
                        taskTitle = "Session ${index + 1} • ${task.title}",
                        dateAndTimeText = dateFormatted,
                        durationMinutes = session.durationMinutes,
                        estimatedMinutes = task.estimatedDurationMinutes,
                        interruptionCount = session.interruptionBurstCount + session.appSwitchCount,
                        affectiveForecastError = task.affectiveForecastError,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRestore,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Reopen Task")
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    )
                ) { Text("Close") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DetailSection(title: String, content: @Composable () -> Unit) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    Spacer(Modifier.height(6.dp))
    content()
    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1.5f))
    }
}
