package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.timelineStartMinuteOfDay
import com.neuroflow.app.domain.ml.MlTaskEvaluation
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.presentation.common.ManualTimeLogSheet
import com.neuroflow.app.domain.model.StepByStepPlanCodec
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.FatigueWarningLevel
import com.neuroflow.app.domain.service.TaskFatigueScoreUi
import com.neuroflow.app.presentation.v2.common.FatigueBurnoutWarningBanner
import com.neuroflow.app.presentation.v2.common.FatigueScoreDetailCard

@Composable
fun EnergyTimelineStream(
    scheduledTasks: List<TaskEntity>,
    onTaskClick: (TaskEntity) -> Unit,
    onCompleteTask: (TaskEntity) -> Unit,
    onDeferTask: (TaskEntity) -> Unit = {},
    onBreakDownTask: (TaskEntity) -> Unit = {},
    onEditTask: (TaskEntity) -> Unit = {},
    onShiftToPeak: ((TaskEntity) -> Unit)? = null,
    timeline: List<CircadianSnapshot> = emptyList(),
    fatigueScores: Map<String, TaskFatigueScoreUi> = emptyMap(),
    nowMillis: Long = System.currentTimeMillis(),
    groupingMode: FlowGroupingMode = FlowGroupingMode.PRIORITY_SCORE,
    priorityScoresByTaskId: Map<String, Int> = emptyMap(),
    currentEnergyLevel: EnergyLevel = EnergyLevel.MEDIUM,
    showHeader: Boolean = true,
    hasSpotlightTask: Boolean = false,
    onInspectScore: ((TaskEntity) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: FlowViewModelV2 = hiltViewModel()
) {
    var taskToLogTime by remember { mutableStateOf<TaskEntity?>(null) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (groupingMode == FlowGroupingMode.PRIORITY_SCORE) "Ranked by Priority Score" else "Grouped by Energy Demand",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = "${scheduledTasks.size} tasks",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        if (scheduledTasks.isEmpty()) {
            if (hasSpotlightTask) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.7f),
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "Your top task is ready above. Tap + whenever you want to queue more.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurface,
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.14f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SelfImprovement,
                                contentDescription = null,
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier
                                    .padding(9.dp)
                                    .size(20.dp)
                            )
                        }
                        Text(
                            text = "Quiet Waters",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "No tasks queued for today. Tap '+' to add your next focus block.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            data class StreamSection(
                val title: String,
                val accent: Color,
                val isBestMatchNow: Boolean,
                val tasks: List<TaskEntity>
            )

            fun fallbackPriorityScore(task: TaskEntity): Int {
                return priorityScoresByTaskId[task.id] ?: when {
                    task.isFrog -> 88
                    task.priority == com.neuroflow.app.domain.model.Priority.HIGH -> 74
                    task.priority == com.neuroflow.app.domain.model.Priority.MEDIUM -> 52
                    else -> 32
                }
            }

            val sections: List<StreamSection> = if (groupingMode == FlowGroupingMode.PRIORITY_SCORE) {
                val sorted = if (priorityScoresByTaskId.isNotEmpty()) {
                    scheduledTasks
                } else {
                    scheduledTasks.sortedWith(
                        compareByDescending<TaskEntity> { fallbackPriorityScore(it) }
                            .thenByDescending { it.isFrog }
                            .thenBy { it.resolveScheduledEpochMillis() ?: Long.MAX_VALUE }
                    )
                }
                listOf(
                    StreamSection(
                        title = "CRITICAL FOCUS",
                        accent = NeuroFlowPaletteV2.RecoveryRose,
                        isBestMatchNow = false,
                        tasks = sorted.filter { fallbackPriorityScore(it) >= 80 }
                    ),
                    StreamSection(
                        title = "HIGH LEVERAGE",
                        accent = NeuroFlowPaletteV2.PeakAmber,
                        isBestMatchNow = false,
                        tasks = sorted.filter { fallbackPriorityScore(it) in 55..79 }
                    ),
                    StreamSection(
                        title = "STEADY QUEUE",
                        accent = NeuroFlowPaletteV2.ReboundCyan,
                        isBestMatchNow = false,
                        tasks = sorted.filter { fallbackPriorityScore(it) < 55 }
                    )
                ).filter { it.tasks.isNotEmpty() }
            } else {
                val sorted = scheduledTasks.sortedByDescending { fallbackPriorityScore(it) }
                listOf(
                    StreamSection(
                        title = "HIGH FOCUS",
                        accent = NeuroFlowThemeV2Colors.WarmAmber,
                        isBestMatchNow = currentEnergyLevel == EnergyLevel.HIGH,
                        tasks = sorted.filter { it.energyLevel == EnergyLevel.HIGH }
                    ),
                    StreamSection(
                        title = "MODERATE ENERGY",
                        accent = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        isBestMatchNow = currentEnergyLevel == EnergyLevel.MEDIUM,
                        tasks = sorted.filter { it.energyLevel == EnergyLevel.MEDIUM }
                    ),
                    StreamSection(
                        title = "LOW ENERGY",
                        accent = NeuroFlowThemeV2Colors.SageGreen,
                        isBestMatchNow = currentEnergyLevel == EnergyLevel.LOW,
                        tasks = sorted.filter { it.energyLevel == EnergyLevel.LOW }
                    )
                ).filter { it.tasks.isNotEmpty() }
            }

            sections.forEachIndexed { sectionIndex, section ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (sectionIndex == 0) 2.dp else 8.dp, bottom = 2.dp, start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(section.accent, CircleShape)
                        )
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                        if (section.isBestMatchNow) {
                            Text(
                                text = "· Best Now",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = section.accent
                            )
                        }
                    }
                    Text(
                        text = "${section.tasks.size}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }

                section.tasks.forEachIndexed { index, task ->
                    val scoreValue = fallbackPriorityScore(task)
                    key(task.id) {
                        val currentTask by rememberUpdatedState(task)
                        TimelineTaskCard(
                            task = task,
                            onTaskClick = { onTaskClick(currentTask) },
                            onComplete = { onCompleteTask(currentTask) },
                            onDefer = { onDeferTask(currentTask) },
                            onBreakDown = { onBreakDownTask(currentTask) },
                            onEdit = { onEditTask(currentTask) },
                            onShiftToPeak = onShiftToPeak?.let { shift -> { shift(currentTask) } },
                            onLogPastTime = { taskToLogTime = currentTask },
                            onInspectScore = onInspectScore?.let { inspect -> { inspect(currentTask) } },
                            timeline = timeline,
                            fatigueScore = fatigueScores[task.id],
                            priorityScore = scoreValue,
                            groupingMode = groupingMode,
                            tierAccent = section.accent
                        )
                    }

                    if (shouldShowUltradianBufferAfter(section.tasks, index)) {
                        UltradianRecoveryDivider()
                    }
                }
            }
        }
    }

    taskToLogTime?.let { task ->
        ManualTimeLogSheet(
            taskTitle = task.title,
            prefillMinutes = task.estimatedDurationMinutes,
            onConfirm = { minutes ->
                viewModel.logPastTime(task, minutes)
                taskToLogTime = null
            },
            onSkip = { taskToLogTime = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TimelineTaskCard(
    task: TaskEntity,
    onTaskClick: () -> Unit,
    onComplete: () -> Unit,
    onDefer: () -> Unit,
    onBreakDown: () -> Unit = {},
    onEdit: () -> Unit = {},
    onShiftToPeak: (() -> Unit)? = null,
    onLogPastTime: () -> Unit = {},
    onInspectScore: (() -> Unit)? = null,
    timeline: List<CircadianSnapshot> = emptyList(),
    fatigueScore: TaskFatigueScoreUi? = null,
    priorityScore: Int? = null,
    groupingMode: FlowGroupingMode = FlowGroupingMode.PRIORITY_SCORE,
    tierAccent: Color? = null
) {
    val energyBadgeColor = when (task.energyLevel) {
        EnergyLevel.HIGH -> NeuroFlowThemeV2Colors.WarmAmber
        EnergyLevel.MEDIUM -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
        EnergyLevel.LOW -> NeuroFlowThemeV2Colors.SageGreen
    }
    val energyLabel = when (task.energyLevel) {
        EnergyLevel.HIGH -> "High"
        EnergyLevel.MEDIUM -> "Mod"
        EnergyLevel.LOW -> "Low"
    }

    val microSteps = StepByStepPlanCodec.parse(task.ifThenPlan)
    val hasMicroSteps = microSteps.isNotEmpty()
    val splitProgress = parseSplitProgress(task)
    var showDetailSheet by remember { mutableStateOf(false) }

    val haptic = LocalHapticFeedback.current
    val currentOnComplete by rememberUpdatedState(onComplete)
    val currentOnDefer by rememberUpdatedState(onDefer)
    var cardWidthPx by remember { mutableFloatStateOf(0f) }
    val dismissStateHolder = remember { arrayOfNulls<SwipeToDismissBoxState>(1) }
    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { it * 0.60f },
        confirmValueChange = { value ->
            // Guard against accidental fast diagonal/vertical scroll flicks triggering velocity-based dismiss
            val offsetPx = runCatching {
                kotlin.math.abs(dismissStateHolder[0]?.requireOffset() ?: 0f)
            }.getOrDefault(0f)
            val passedDistanceGuard = cardWidthPx > 0f && offsetPx >= cardWidthPx * 0.40f
            if (!passedDistanceGuard) return@rememberSwipeToDismissBoxState false

            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnComplete()
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnDefer()
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )
    dismissStateHolder[0] = dismissState

    val scheduledMillis = if (task.scheduledTime != null) {
        task.resolveScheduledEpochMillis() ?: task.effectiveScheduledDateMillis()
    } else null

    val alignedSlotMillis = remember(scheduledMillis, timeline, task.scheduledTime) {
        if (scheduledMillis != null && timeline.isNotEmpty()) {
            val timelineStart = timeline.firstOrNull()?.timestampMillis?.let { com.neuroflow.app.data.local.entity.startOfLocalDay(it) }
                ?: com.neuroflow.app.data.local.entity.startOfLocalDay(System.currentTimeMillis())
            timelineStart + task.timelineStartMinuteOfDay() * 60_000L
        } else null
    }
    val hasEnergyMismatch = remember(alignedSlotMillis, timeline, task.energyLevel) {
        if (alignedSlotMillis == null || timeline.isEmpty()) false
        else {
            val snap = timeline.minByOrNull { kotlin.math.abs(it.timestampMillis - alignedSlotMillis) }
            task.energyLevel == EnergyLevel.HIGH && (snap?.usableEnergy ?: 100) < 52
        }
    }
    val hasHighBurnoutRisk = fatigueScore?.warningLevel == FatigueWarningLevel.HIGH_BURNOUT_RISK
    val hasExtraDetailHint = hasHighBurnoutRisk || hasEnergyMismatch || hasMicroSteps || splitProgress != null

    val cardShape = RoundedCornerShape(14.dp)
    val borderColor = if (hasHighBurnoutRisk) {
        NeuroFlowPaletteV2.RecoveryRose.copy(alpha = 0.45f)
    } else {
        NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.42f)
    }

    SwipeToDismissBox(
        state = dismissState,
        modifier = Modifier.onSizeChanged { cardWidthPx = it.width.toFloat() },
        backgroundContent = {
            val color = when (dismissState.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.25f)
                SwipeToDismissBoxValue.EndToStart -> NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.25f)
                SwipeToDismissBoxValue.Settled -> Color.Transparent
            }
            val alignment = when (dismissState.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                SwipeToDismissBoxValue.Settled -> Alignment.Center
            }
            val icon = when (dismissState.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> Icons.Default.CheckCircle
                SwipeToDismissBoxValue.EndToStart -> Icons.Default.MoreTime
                SwipeToDismissBoxValue.Settled -> null
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(color, cardShape)
                    .padding(horizontal = 20.dp),
                contentAlignment = alignment
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
            }
        },
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = true
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("timeline_task_card_${task.id}")
                .border(0.75.dp, borderColor, cardShape)
                .clickable(onClick = { showDetailSheet = true }),
            shape = cardShape,
            color = NeuroFlowThemeV2Colors.SlateSurface,
            tonalElevation = 1.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Leading Complete Button (48dp touch target)
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onComplete()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircleOutline,
                        contentDescription = "Complete task",
                        tint = tierAccent?.copy(alpha = 0.85f) ?: NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                // Minimal Center Content: Title + Quiet Time/Duration + 1 Key Tag
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (task.isFrog) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = "Daily Frog",
                                tint = NeuroFlowThemeV2Colors.SageGreen,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val durationText = formatDurationChip(TaskBlockPlan.plannedMinutes(task))
                        val timeText = if (scheduledMillis != null) {
                            "$durationText · ${formatTimeRange(scheduledMillis, TaskBlockPlan.plannedMinutes(task))}"
                        } else {
                            durationText
                        }
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        // Single key tag matching current grouping mode
                        if (groupingMode == FlowGroupingMode.PRIORITY_SCORE && priorityScore != null) {
                            val scoreColor = when {
                                priorityScore >= 80 -> NeuroFlowPaletteV2.RecoveryRose
                                priorityScore >= 55 -> NeuroFlowPaletteV2.PeakAmber
                                else -> NeuroFlowPaletteV2.ReboundCyan
                            }
                            if (onInspectScore != null) {
                                Surface(
                                    onClick = onInspectScore,
                                    shape = RoundedCornerShape(6.dp),
                                    color = scoreColor.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("task_score_badge_${task.id}")
                                ) {
                                    Text(
                                        text = "P $priorityScore",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = scoreColor,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = scoreColor.copy(alpha = 0.14f),
                                    modifier = Modifier.testTag("task_score_badge_${task.id}")
                                ) {
                                    Text(
                                        text = "P $priorityScore",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = scoreColor,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = energyBadgeColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = energyLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = energyBadgeColor,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (hasExtraDetailHint) {
                            val dotColor = when {
                                hasHighBurnoutRisk -> NeuroFlowPaletteV2.RecoveryRose
                                hasEnergyMismatch -> NeuroFlowPaletteV2.PeakAmber
                                else -> NeuroFlowPaletteV2.ReboundCyan
                            }
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(dotColor, CircleShape)
                            )
                        }
                    }
                }

                // Trailing Quick Focus Start Button (48dp touch target)
                IconButton(
                    onClick = onTaskClick,
                    modifier = Modifier
                        .size(48.dp)
                        .background(NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Start Focus",
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    if (showDetailSheet) {
        val detailSheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden }
        )
        ModalBottomSheet(
            onDismissRequest = { showDetailSheet = false },
            sheetState = detailSheetState,
            containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .padding(bottom = 24.dp)
                    .testTag("task_detail_bottom_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (task.isFrog) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = "Daily Frog",
                                tint = NeuroFlowThemeV2Colors.SageGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                showDetailSheet = false
                                onEdit()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit task", tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow)
                        }
                        IconButton(
                            onClick = { showDetailSheet = false },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("task_detail_close_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close task details", tint = NeuroFlowThemeV2Colors.TextSecondary)
                        }
                    }
                }

                // Full metadata chips moved cleanly out of list rows into the detail sheet
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = formatDurationChip(TaskBlockPlan.plannedMinutes(task)),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (scheduledMillis != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurface,
                            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder)
                        ) {
                            Text(
                                text = formatTimeRange(scheduledMillis, TaskBlockPlan.plannedMinutes(task)),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = NeuroFlowThemeV2Colors.TextSecondary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (priorityScore != null) {
                        val scoreColor = when {
                            priorityScore >= 80 -> NeuroFlowPaletteV2.RecoveryRose
                            priorityScore >= 55 -> NeuroFlowPaletteV2.PeakAmber
                            else -> NeuroFlowPaletteV2.ReboundCyan
                        }
                        if (onInspectScore != null) {
                            Surface(
                                onClick = {
                                    showDetailSheet = false
                                    onInspectScore()
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = scoreColor.copy(alpha = 0.15f),
                                border = BorderStroke(0.75.dp, scoreColor.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("detail_score_badge_${task.id}")
                            ) {
                                Text(
                                    text = "Priority $priorityScore · Why?",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = scoreColor,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = scoreColor.copy(alpha = 0.15f),
                                border = BorderStroke(0.75.dp, scoreColor.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "Priority $priorityScore",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = scoreColor,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = energyBadgeColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "Energy: $energyLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = energyBadgeColor,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    if (splitProgress != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Part ${splitProgress.partNumber}/${splitProgress.totalParts}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    fontWeight = FontWeight.SemiBold
                                )
                                LinearProgressIndicator(
                                    progress = { splitProgress.progress },
                                    modifier = Modifier
                                        .width(36.dp)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    trackColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.3f)
                                )
                            }
                        }
                    }

                    if (task.impactScore >= 70) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = null,
                                    tint = NeuroFlowThemeV2Colors.WarmAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "High Leverage",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.WarmAmber,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (task.postponeCount >= 3) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "Dopamine Warm-Up",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.WarmAmber,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (alignedSlotMillis != null && timeline.isNotEmpty()) {
                    TaskSlotEnergyFitBadge(
                        taskScheduledMillis = alignedSlotMillis,
                        taskEnergyDemand = task.energyLevel,
                        timeline = timeline,
                        onShiftToPeakClick = onShiftToPeak?.let { shift ->
                            {
                                showDetailSheet = false
                                shift()
                            }
                        }
                    )
                }

                if (fatigueScore != null) {
                    FatigueBurnoutWarningBanner(score = fatigueScore)
                    FatigueScoreDetailCard(score = fatigueScore)
                }

                if (task.description.isNotBlank()) {
                    Text(
                        text = task.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }

                if (hasMicroSteps) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Checklist,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Micro-steps (${microSteps.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        microSteps.forEachIndexed { index, step ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = step.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            showDetailSheet = false
                            onEdit()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit Task")
                    }

                    OutlinedButton(
                        onClick = {
                            showDetailSheet = false
                            onBreakDown()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("AI Breakdown")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            showDetailSheet = false
                            onDefer()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    ) {
                        Icon(Icons.Default.MoreTime, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Defer +2h")
                    }

                    OutlinedButton(
                        onClick = {
                            showDetailSheet = false
                            onLogPastTime()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Log Time")
                    }
                }

                Button(
                    onClick = {
                        showDetailSheet = false
                        onTaskClick()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    )
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start Focus", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

internal fun shouldShowUltradianBufferAfter(tasks: List<TaskEntity>, index: Int): Boolean {
    if (index >= tasks.size - 1) return false
    val current = tasks[index]
    val next = tasks[index + 1]

    // Untimed tasks must not trigger timeline ultradian recovery dividers
    if (current.scheduledTime == null || next.scheduledTime == null) return false

    // Always show buffer between split parts (e.g. Part 1/2 and Part 2/2, Part 2/3 and Part 3/3)
    val curPart = Regex("""[#_]part(\d+)""").find(current.id)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("""\(Part (\d+)/""").find(current.title)?.groupValues?.get(1)?.toIntOrNull()
    val nextPart = Regex("""[#_]part(\d+)""").find(next.id)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("""\(Part (\d+)/""").find(next.title)?.groupValues?.get(1)?.toIntOrNull()
    val isBetweenConsecutiveSplitParts = (curPart != null && nextPart != null && nextPart == curPart + 1) ||
        ((current.id.contains("#part1") || current.id.contains("_part1") || current.title.contains("(Part 1/2)")) &&
            (next.id.contains("#part2") || next.id.contains("_part2") || next.title.contains("(Part 2/2)")))
    if (isBetweenConsecutiveSplitParts) return true

    var lastTimedEndMinute: Int? = null
    var runSum = 0
    for (i in 0..index) {
        val t = tasks[i]
        if (t.scheduledTime == null) continue
        val curStart = t.timelineStartMinuteOfDay()
        if (lastTimedEndMinute != null && curStart - lastTimedEndMinute >= 15) {
            runSum = 0
        }
        runSum += TaskBlockPlan.plannedMinutes(t)
        lastTimedEndMinute = curStart + TaskBlockPlan.plannedMinutes(t)
        if (i == index) {
            return runSum >= 90
        }
        if (runSum >= 90) {
            runSum = 0
        }
    }
    return false
}

@Composable
fun SnoozedTasksSection(
    snoozedTasks: List<TaskEntity>,
    mlEvaluationsByTaskId: Map<String, MlTaskEvaluation>,
    onBringBackTask: (TaskEntity) -> Unit,
    onTaskClick: (TaskEntity) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (snoozedTasks.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("snoozed_section_container")
    ) {
        Surface(
            onClick = { expanded = !expanded },
            shape = RoundedCornerShape(14.dp),
            color = NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.85f),
            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("snoozed_section_header")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    tint = NeuroFlowPaletteV2.PeakAmber,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Snoozed · ${snoozedTasks.size}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (expanded) "Hide" else "Show",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse snoozed tasks" else "Expand snoozed tasks",
                    tint = NeuroFlowThemeV2Colors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                snoozedTasks.forEach { task ->
                    key(task.id) {
                        SnoozedTaskRow(
                            task = task,
                            evaluation = mlEvaluationsByTaskId[task.id],
                            onBringBack = { onBringBackTask(task) },
                            onTaskClick = { onTaskClick(task) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnoozedTaskRow(
    task: TaskEntity,
    evaluation: MlTaskEvaluation?,
    onBringBack: () -> Unit,
    onTaskClick: () -> Unit
) {
    val canBringBack = evaluation?.isHiddenByCooldown == true || evaluation?.cooldownReason != null
    val hiddenReason = evaluation?.hiddenReason
    val badgeTint = if (canBringBack) {
        NeuroFlowPaletteV2.PeakAmber
    } else {
        NeuroFlowPaletteV2.ReboundCyan
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snoozed_task_row_${task.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onTaskClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!hiddenReason.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = badgeTint.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, badgeTint.copy(alpha = 0.35f)),
                        modifier = Modifier.testTag("snoozed_reason_badge_${task.id}")
                    ) {
                        Text(
                            text = hiddenReason,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (canBringBack) {
                OutlinedButton(
                    onClick = onBringBack,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.9.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("snoozed_bring_back_${task.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Bring back",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}


