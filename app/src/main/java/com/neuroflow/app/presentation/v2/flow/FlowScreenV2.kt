package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShieldMoon
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.assistant.EveningShutdownPlanner
import com.neuroflow.app.domain.engine.FreshStartEngine
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.ml.WillpowerMood
import com.neuroflow.app.domain.ml.WorkContextPreset
import com.neuroflow.app.domain.scheduler.ProtectedSlotClock
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.presentation.common.FrogConfettiOverlay
import com.neuroflow.app.presentation.v2.composer.ComposerEntryKind
import com.neuroflow.app.presentation.v2.composer.SheetMode
import com.neuroflow.app.presentation.v2.composer.SmartTaskComposerSheetV2
import com.neuroflow.app.presentation.v2.notes.QuickNotesBottomSheet
import com.neuroflow.app.presentation.v2.plan.DailyBlueprintBottomSheet
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors

private val PART_NUM_ID_REGEX = Regex("""[#_]part(\d+)""")
private val PART_NUM_TITLE_REGEX = Regex("""\(Part (\d+)/""")
private val PARENT_SLUG_REGEX = Regex("""[#_]part\d+.*$""")
private val PART_PREFIX_REGEX = Regex("""([#_]part)\d+""")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FlowScreenV2(
    onNavigateToSettings: () -> Unit,
    onStartFocus: (String) -> Unit,
    onNavigateToMEQ: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {},
    onNavigateToNotes: () -> Unit = {},
    onNavigateToPlan: () -> Unit = {},
    onOpenToolsSheet: () -> Unit = {},
    onOpenCalculators: () -> Unit = {},
    onStartDoorwayFocus: ((String) -> Unit)? = null,
    initialOpenComposer: Boolean = false,
    onInitialComposerConsumed: () -> Unit = {},
    activeBreakTimer: com.neuroflow.app.domain.assistant.ActiveBreakTimerState = com.neuroflow.app.domain.assistant.ActiveBreakTimerState(),
    onStartBreakTimer: ((Int) -> Unit)? = null,
    onLogRestBreak: ((Int) -> Unit)? = null,
    viewModel: FlowViewModelV2 = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val recentNotes by viewModel.recentNotes.collectAsState(initial = emptyList())
    val activeReminders by viewModel.activeReminders.collectAsState(initial = emptyList())
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()

    var activeQuickSheet by remember { mutableStateOf(FlowQuickSheet.NONE) }
    var showPresetSwitcher by remember { mutableStateOf(false) }
    var showFiltersExpanded by remember { mutableStateOf(false) }
    var showComposer by remember { mutableStateOf(false) }
    var composerInitialKind by remember { mutableStateOf(ComposerEntryKind.TASK) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var editingReminder by remember { mutableStateOf<EventReminderEntity?>(null) }
    var selectedReminder by remember { mutableStateOf<EventReminderEntity?>(null) }
    var inspectingScoreTask by remember { mutableStateOf<TaskEntity?>(null) }
    var skippingHeroTask by remember { mutableStateOf<TaskEntity?>(null) }
    var showShutdownSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }
    var showFrogConfetti by remember { mutableStateOf(false) }
    var showEasyWinSheet by remember { mutableStateOf(false) }
    var locallyCompletedIds by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(state.activeTasks) {
        val currentActiveIds = state.activeTasks.map { it.id }.toSet()
        locallyCompletedIds = locallyCompletedIds.intersect(currentActiveIds)
    }

    val nowMinute by produceState(System.currentTimeMillis() / 60_000L) {
        while (true) {
            kotlinx.coroutines.delay(60_000L)
            value = System.currentTimeMillis() / 60_000L
        }
    }
    val nowMillis = remember(nowMinute) { nowMinute * 60_000L }

    LaunchedEffect(initialOpenComposer) {
        if (initialOpenComposer) {
            showComposer = true
            onInitialComposerConsumed()
        }
    }

    // 4-Second Non-Destructive Undo Snackbar
    LaunchedEffect(state.lastActionMessage) {
        val msg = state.lastActionMessage
        if (!msg.isNullOrBlank()) {
            val canUndo = msg.startsWith("Completed") ||
                msg.startsWith("Deferred") ||
                msg.startsWith("Skipped") ||
                msg.startsWith("Stimulant logged:") ||
                msg.startsWith("Bio-event logged:")
            val result = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (canUndo) "Undo" else null,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                when {
                    msg.startsWith("Completed") -> {
                        locallyCompletedIds = emptySet()
                        viewModel.undoCompleteTask()
                    }
                    msg.startsWith("Deferred") -> viewModel.undoDeferTask()
                    msg.startsWith("Skipped") -> viewModel.undoSkipNextUpTask()
                    msg.startsWith("Stimulant logged:") -> viewModel.undoLogStimulant()
                    msg.startsWith("Bio-event logged:") -> viewModel.undoLogPhysiologicalEvent()
                }
            } else {
                viewModel.clearActionMessage()
            }
        }
    }

    val currentPhase = state.circadianSummary?.currentSnapshot?.phase
        ?: state.energyTimeline.minByOrNull {
            kotlin.math.abs(it.timestampMillis - nowMillis)
        }?.phase ?: EnergyPhase.PEAK
    val headerAccent = NeuroFlowPaletteV2.accentForPhase(currentPhase)

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 72.dp)
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    contentColor = NeuroFlowThemeV2Colors.TextPrimary,
                    actionColor = NeuroFlowThemeV2Colors.WarmAmber,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        floatingActionButton = {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .shadow(8.dp, CircleShape)
                    .clip(CircleShape)
                    .background(NeuroFlowThemeV2Colors.ElectricIndigo)
                    .border(1.dp, NeuroFlowThemeV2Colors.OnPrimary.copy(alpha = 0.25f), CircleShape)
                    .combinedClickable(
                        onClick = {
                            composerInitialKind = ComposerEntryKind.TASK
                            showComposer = true
                        },
                        onLongClick = { showNotesSheet = true }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Quick Add Task (Long-press for Notes)",
                    tint = NeuroFlowThemeV2Colors.OnPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    ) { innerPanelPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPanelPadding),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .verticalScroll(scrollState)
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "neuroFlow",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        letterSpacing = (-0.5).sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(headerAccent, CircleShape)
                        )
                        Text(
                            text = "Biological High Performance",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f))
                    ) {
                        IconButton(
                            onClick = onOpenToolsSheet,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("tools_sheet_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.GridView,
                                contentDescription = "Tools and Subsystems",
                                tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f))
                    ) {
                        IconButton(
                            onClick = onNavigateToSettings,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = NeuroFlowThemeV2Colors.TextSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.16f),
                thickness = 0.75.dp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )

            // Live Energy Metrics & Slim Circadian Status Pill (tapping opens full Energy & 24h Curve bottom sheet)
            val battery = state.energyUi?.availableEnergy ?: 72
            val currentEnergyLevel = when {
                battery >= 65 -> EnergyLevel.HIGH
                battery >= 35 -> EnergyLevel.MEDIUM
                else -> EnergyLevel.LOW
            }
            val summaryForPill = state.circadianEnergySummary
            val budgetMinutes = summaryForPill?.cognitiveBudgetMinutesRemaining
                ?: (battery * 3).coerceIn(30, 360)

            val energyHubBadge = remember(
                state.currentEnergyBoostPoints,
                state.energyBoosterRecommendations.size,
                state.activePlasmaMg,
                state.simulationState
            ) {
                FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                    boostPoints = state.currentEnergyBoostPoints,
                    boosterRecommendationsCount = state.energyBoosterRecommendations.size,
                    activePlasmaMg = state.activePlasmaMg,
                    simulationState = state.simulationState
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            RhythmDailyWaveCard(
                activePreset = state.activePreset,
                isPresetCustomized = state.isPresetCustomized,
                phase = currentPhase,
                accent = headerAccent,
                batteryPercent = battery,
                boostPoints = state.currentEnergyBoostPoints,
                highlightBadge = energyHubBadge,
                cognitiveBudgetMinutes = budgetMinutes,
                isCrashWindow = state.isCrashWindow,
                topCoachingAction = state.topCoachingAction,
                onOpenPresetSwitcher = { showPresetSwitcher = true },
                onOpenEnergySheet = { activeQuickSheet = FlowQuickSheet.ENERGY },
                onOpenCalculators = onOpenCalculators,
                onExecuteCoachingAction = { action ->
                    viewModel.executeCoachingAction(
                        action = action,
                        onStartDoorway = { taskId -> (onStartDoorwayFocus ?: onStartFocus)(taskId) },
                        onOpenCalculators = onOpenCalculators
                    )
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
            FlowWillpowerMoodBar(
                selectedMoodToday = state.psychologicalState.manualMoodToday,
                effectiveMood = state.psychologicalState.effectiveMood,
                isLowMotivationMode = state.psychologicalState.isLowMotivationMode,
                onSelectMood = { mood -> viewModel.setDailyMood(mood) }
            )

            // Flow Spotlight Hero Card (Takeover or Top Action)
            val activeTakeoverSlot = remember(state.preferences.protectedTimeSlots, nowMinute) {
                ProtectedSlotClock.takeoverOf(state.preferences.protectedTimeSlots, nowMillis)
            }
            val approachingSlot = remember(state.preferences.protectedTimeSlots, nowMinute) {
                ProtectedSlotClock.approaching(state.preferences.protectedTimeSlots, nowMillis, leadInMinutes = 45).firstOrNull()
            }
            val completedIds = remember(state.completedTasks, locallyCompletedIds) {
                state.completedTasks.map { it.id }.toSet() + locallyCompletedIds
            }
            val activeIds = remember(state.activeTasks, locallyCompletedIds) {
                state.activeTasks.map { it.id }.toSet() - locallyCompletedIds
            }

            val topTask = remember(
                state.recommendedTask,
                state.filteredTasks,
                state.selectedTag,
                state.activeFocusSession,
                state.mlEvaluationsByTaskId,
                completedIds,
                activeIds
            ) {
                fun isTaskActionable(task: TaskEntity): Boolean {
                    val isActionableStatus = task.id !in completedIds &&
                        task.id in activeIds &&
                        task.status == TaskStatus.ACTIVE
                    val dependenciesMet = task.dependsOnTaskIds.isBlank() ||
                        task.dependsOnTaskIds.split(",").map { it.trim() }.filter { it.isNotBlank() }.all { it in completedIds }
                    val partNumMatch = PART_NUM_ID_REGEX.find(task.id)
                    val partNum = partNumMatch?.groupValues?.get(1)?.toIntOrNull()
                        ?: PART_NUM_TITLE_REGEX.find(task.title)?.groupValues?.get(1)?.toIntOrNull()
                    val isContinuation = (partNum != null && partNum >= 2) ||
                        task.id.endsWith("_part2") ||
                        task.id.contains("#part2") ||
                        task.parentTaskId != null
                    val parentSlug = task.parentTaskId ?: task.id.replace(PARENT_SLUG_REGEX, "")
                    val isParentActive = (task.parentTaskId != null && task.parentTaskId in activeIds) ||
                        (parentSlug != task.id && parentSlug in activeIds)
                    val hasPartRegex = task.id.contains(PART_NUM_ID_REGEX)
                    val isPart1Active = if (hasPartRegex) {
                        val part1Id = task.id.replace(PART_PREFIX_REGEX, "$1" + "1")
                        part1Id != task.id && part1Id in activeIds
                    } else false
                    val isPrecedingPartActive = if (hasPartRegex && partNum != null) {
                        (1 until partNum).any { prevPart ->
                            val prevId = task.id.replace(PART_PREFIX_REGEX, "$1$prevPart")
                            prevId != task.id && prevId in activeIds
                        }
                    } else if (task.parentTaskId != null && partNum != null && partNum > 1) {
                        state.activeTasks.any { other ->
                            other.id in activeIds &&
                                other.id != task.id &&
                                (other.parentTaskId == task.parentTaskId || other.id == task.parentTaskId) &&
                                (PART_NUM_TITLE_REGEX.find(other.title)?.groupValues?.get(1)?.toIntOrNull() ?: 1) < partNum
                        }
                    } else false
                    val isPartBlocked = isContinuation && (isParentActive || isPart1Active || isPrecedingPartActive)
                    return isActionableStatus && task.waitingFor.isBlank() && dependenciesMet && !isPartBlocked
                }

                val pinnedSessionId = state.activeFocusSession?.taskId
                val vmRecommended = state.recommendedTask?.takeIf { rec ->
                    val isNotLocallyCompleted = rec.id !in completedIds && rec.id in activeIds && rec.status == TaskStatus.ACTIVE
                    val isFocusPinned = pinnedSessionId != null && rec.id == pinnedSessionId
                    isNotLocallyCompleted && (isFocusPinned || isTaskActionable(rec))
                }
                if (vmRecommended != null) {
                    vmRecommended
                } else {
                    state.filteredTasks.firstOrNull {
                        isTaskActionable(it) && (state.isOvertimeActive || state.mlEvaluationsByTaskId[it.id]?.isHiddenByWindowOrCooldown != true)
                    } ?: state.filteredTasks.firstOrNull { isTaskActionable(it) }
                }
            }
            val easyWinTasks = remember(state.activeTasks, topTask?.id, completedIds) {
                state.activeTasks
                    .filter { task ->
                        task.status == TaskStatus.ACTIVE &&
                            task.quadrant != Quadrant.ELIMINATE &&
                            task.id != topTask?.id &&
                            task.id !in completedIds &&
                            task.waitingFor.isBlank() &&
                            (task.energyLevel == EnergyLevel.LOW || TaskBlockPlan.plannedMinutes(task) <= 15)
                    }
                    .sortedWith(
                        compareBy<TaskEntity> { TaskBlockPlan.plannedMinutes(it) }
                            .thenBy { it.energyLevel != EnergyLevel.LOW }
                            .thenBy { it.createdAt }
                    )
            }

            if (state.isShutdownCompletedForCycle) {
                val shutdownPreview = remember(
                    state.activeTasks,
                    state.completedTasks,
                    state.preferences.wakeUpHour,
                    state.preferences.workDayStart,
                    nowMinute
                ) {
                    EveningShutdownPlanner.buildSummary(
                        activeTasks = state.activeTasks,
                        completedTasks = state.completedTasks,
                        nowMillis = nowMillis,
                        wakeUpHour = state.preferences.wakeUpHour,
                        workDayStartHour = state.preferences.workDayStart
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    DayWrappedRestHeroCard(
                        morningLabel = shutdownPreview.morningAnchor.label,
                        morningReadyCount = shutdownPreview.alreadyMorningReadyTasks.size,
                        onReopenDay = { viewModel.reopenDayFromShutdown() }
                    )
                }
            } else if (topTask != null || activeTakeoverSlot != null || currentPhase == EnergyPhase.WIND_DOWN) {
                val microSteps = remember(topTask?.ifThenPlan) {
                    topTask?.ifThenPlan?.let { com.neuroflow.app.domain.model.StepByStepPlanCodec.parse(it) } ?: emptyList()
                }

                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    FlowSpotlightHeroCard(
                        activeTakeoverSlot = activeTakeoverSlot,
                        approachingSlot = approachingSlot,
                        topTaskId = topTask?.id,
                        topTaskTitle = topTask?.title,
                        topTaskFirstMicroStep = microSteps.firstOrNull()?.text,
                        topTaskMicroSteps = microSteps,
                        topTaskDurationMinutes = topTask?.let { com.neuroflow.app.domain.scheduler.TaskBlockPlan.plannedMinutes(it) } ?: 25,
                        topTaskEnergyLevel = topTask?.energyLevel ?: EnergyLevel.LOW,
                        isTopTaskFrog = topTask?.isFrog ?: false,
                        currentPhase = currentPhase,
                        onStartFocusClick = { taskId -> onStartFocus(taskId) },
                        onCompleteQuickClick = { taskId ->
                            val taskToComplete = state.activeTasks.find { it.id == taskId } ?: topTask
                            if (taskToComplete != null) {
                                locallyCompletedIds = locallyCompletedIds + taskToComplete.id
                                if (taskToComplete.isFrog) showFrogConfetti = true
                                viewModel.completeTask(taskToComplete)
                            }
                        },
                        onQuickFocusClick = { onStartFocus(com.neuroflow.app.data.local.entity.TaskEntity.TASK_UNTRACKED_FOCUS) },
                        onShutdownClick = { showShutdownSheet = true },
                        onToggleMicroStep = { stepIndex ->
                            topTask?.let { viewModel.toggleMicroStep(it.id, stepIndex) }
                        },
                        onDoorway2mStart = { taskId ->
                            topTask?.takeIf { it.id == taskId }?.let { viewModel.recordDoorway2mStart(it) }
                            (onStartDoorwayFocus ?: onStartFocus)(taskId)
                        },
                        onEasyWinClick = if (easyWinTasks.isNotEmpty() || battery < 45) {
                            { showEasyWinSheet = true }
                        } else null,
                        isLowBatterySuggested = battery < 45,
                        topTaskFatigueScore = topTask?.let { state.fatigueScoresByTaskId[it.id] },
                        isOvertimeActive = state.isOvertimeActive,
                        onEnableOvertimeClick = { viewModel.toggleOvertimeTonight() },
                        burnoutRiskState = state.burnoutRiskState,
                        activeBreakTimer = activeBreakTimer,
                        onStartBreakTimer = onStartBreakTimer,
                        onLogRestBreak = { mins ->
                            if (onLogRestBreak != null) {
                                onLogRestBreak(mins)
                            } else {
                                viewModel.logRestBreak(mins)
                            }
                        },
                        topTaskPriorityScore = topTask?.let { state.priorityScoresByTaskId[it.id] },
                        onInspectTopTaskScore = topTask?.let { t -> { inspectingScoreTask = t } },
                        heroSyncStatus = when {
                            topTask == null -> FlowHeroSyncStatus.UNIFIED_RANK
                            state.activeFocusSession?.taskId == topTask.id ->
                                if (state.activeFocusSession?.isPaused == true) FlowHeroSyncStatus.FOCUS_PAUSED else FlowHeroSyncStatus.IN_FOCUS
                            topTask.id == state.recommendedTask?.id -> state.heroSyncStatus
                            FlowCurrentTaskPolicy.resolveActiveScheduledWindow(topTask, nowMillis) != null ->
                                FlowHeroSyncStatus.SCHEDULED_NOW
                            else -> FlowHeroSyncStatus.UNIFIED_RANK
                        },
                        heroScheduledWindowLabel = when {
                            topTask == null -> null
                            topTask.id == state.recommendedTask?.id -> state.heroScheduledWindowLabel
                            else -> FlowCurrentTaskPolicy.resolveActiveScheduledWindow(topTask, nowMillis)?.formattedRange
                        },
                        activeFocusRemainingSeconds = state.activeFocusSession
                            ?.takeIf { it.taskId == topTask?.id }
                            ?.remainingSeconds,
                        onSkipTask = topTask?.let { t ->
                            { skippingHeroTask = t }
                        },
                        is2mStarterRecommended = topTask?.let {
                            state.mlEvaluationsByTaskId[it.id]?.recommend2mStarter == true
                        } ?: false,
                        heroTimeWindowBadge = topTask?.let {
                            state.mlEvaluationsByTaskId[it.id]?.timeWindowResolution?.statusBadge
                        },
                        heroMlReasonSummary = topTask?.let {
                            state.mlEvaluationsByTaskId[it.id]?.reasonSummary
                        }
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    FreeFlowHeroCard(
                        onStartFocus = { onStartFocus(com.neuroflow.app.data.local.entity.TaskEntity.TASK_UNTRACKED_FOCUS) },
                        onPlanMyDay = { viewModel.openDailyBlueprint() },
                        onApplyBioBooster = { activeQuickSheet = FlowQuickSheet.BOOST },
                        onAddFirstTask = {
                            composerInitialKind = ComposerEntryKind.TASK
                            showComposer = true
                        }
                    )
                }
            }

            if (activeReminders.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowUpcomingRemindersStrip(
                    reminders = activeReminders,
                    nowMillis = nowMillis,
                    onReminderClick = { reminder -> selectedReminder = reminder },
                    onAddReminderClick = {
                        composerInitialKind = ComposerEntryKind.REMINDER
                        showComposer = true
                    }
                )
            }

            // Contextual Banner Slot (at most ONE slim banner renders above the queue)
            val resetPlan = remember(state.activeTasks, state.showZeroGuiltPrompt, nowMinute) {
                val hasOverdue = state.showZeroGuiltPrompt || state.activeTasks.any { it.postponeCount >= 2 }
                if (hasOverdue) {
                    FreshStartEngine.buildEmergencyResetPlan(
                        activeTasks = state.activeTasks,
                        nowMillis = nowMillis
                    )
                } else null
            }
            val showFreshStart = !state.zeroGuiltDismissed &&
                (state.showZeroGuiltPrompt || (resetPlan != null && resetPlan.tasksPushedToBacklog.isNotEmpty()))
            val baseOvertimePolicyAllows = com.neuroflow.app.domain.assistant.OvertimeAssistantPolicy.shouldShowAssistantCard(
                isEveningShutdownTime = state.isEveningShutdownTime,
                dailyTargetReached = state.dailyTargetReached,
                isOvertimeActive = state.isOvertimeActive,
                eveningShutdownDismissed = state.eveningShutdownDismissed,
                isWindDownPhase = currentPhase == EnergyPhase.WIND_DOWN
            )
            val showOvertimeAssistantCard = FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = state.isShutdownCompletedForCycle,
                currentPhase = currentPhase,
                hasActiveTakeoverSlot = activeTakeoverSlot != null,
                baseOvertimePolicyAllows = baseOvertimePolicyAllows,
                hasTopTask = topTask != null
            )

            if (showFreshStart) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    FreshStartRecoveryBanner(
                        visible = true,
                        resetPlan = resetPlan,
                        onApplyEmergencyReset = {
                            if (resetPlan != null) {
                                viewModel.applyEmergencyReset(resetPlan)
                            } else {
                                viewModel.freshStartRollover()
                            }
                        },
                        onDismiss = { viewModel.dismissZeroGuiltPrompt() }
                    )
                }
            }

            if (showOvertimeAssistantCard) {
                Spacer(modifier = Modifier.height(10.dp))
                val cardAccent = if (state.isOvertimeActive) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.PeakAmber
                val subtitle = when {
                    state.isOvertimeActive -> "Evening slots unlocked · pace with short breaks"
                    state.hasUrgentTonightTask -> "Task due tonight · unlock Overtime or jump in"
                    state.hasUrgentTomorrowMorningTask -> "Urgent AM task · unlock Overtime tonight"
                    state.dailyTargetReached -> "Focus goal met · rest up or enable Overtime"
                    else -> "Evening wind-down · wrap up or enable Overtime"
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("evening_overtime_assistant_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurface,
                    border = BorderStroke(0.85.dp, NeuroFlowPaletteV2.specularBorderBrush(cardAccent, 0.7f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isOvertimeActive) Icons.Default.AutoAwesome else Icons.Default.ShieldMoon,
                            contentDescription = null,
                            tint = cardAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.isOvertimeActive) "Overtime Active" else "Evening Wind-Down",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = cardAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { showShutdownSheet = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wrap_up_evening_button")
                        ) {
                            Text(
                                text = "Wrap Up",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                        Button(
                            onClick = { viewModel.toggleOvertimeTonight() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cardAccent,
                                contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(cardAccent)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_overtime_button")
                        ) {
                            Text(
                                text = if (state.isOvertimeActive) "On ✓" else "Overtime",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Exclude Spotlight task, snoozed/window-hidden tasks, and active-context-mismatched tasks from the stream below
            val spotlightTaskId = if (activeTakeoverSlot == null) topTask?.id else null
            val visibleStreamTasks = remember(
                state.filteredTasks,
                locallyCompletedIds,
                spotlightTaskId,
                state.activeWorkContext,
                state.mlEvaluationsByTaskId
            ) {
                state.filteredTasks.filterNot { task ->
                    task.id in locallyCompletedIds ||
                        task.id == spotlightTaskId ||
                        state.mlEvaluationsByTaskId[task.id]?.isHiddenByWindowOrCooldown == true ||
                        (state.activeWorkContext != WorkContextPreset.ANYWHERE &&
                            state.mlEvaluationsByTaskId[task.id]?.isHiddenByContextPreset == true)
                }
            }
            val activeFilterTag = state.selectedTag?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }

            Spacer(modifier = Modifier.height(10.dp))

            FlowWorkContextPresetBar(
                activePreset = state.activeWorkContext,
                hiddenByContextCount = state.hiddenByContextCount,
                onSelectPreset = { preset -> viewModel.setWorkContextPreset(preset) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Collapsible Single-Row Filter & Sort Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = if (spotlightTaskId != null) "Up Next" else "Today",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                    ) {
                        Text(
                            text = "${visibleStreamTasks.size}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (activeFilterTag != null) {
                        Surface(
                            onClick = { viewModel.selectTag(null) },
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f),
                            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.5f)),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = activeFilterTag,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear tag filter",
                                    tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 1-tap grouping cycle pill (Priority <-> Energy)
                    Surface(
                        onClick = {
                            val next = if (state.groupingMode == FlowGroupingMode.PRIORITY_SCORE) {
                                FlowGroupingMode.ENERGY_DEMAND
                            } else {
                                FlowGroupingMode.PRIORITY_SCORE
                            }
                            viewModel.setGroupingMode(next)
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("flow_grouping_quick_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = "Switch task grouping",
                                tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (state.groupingMode == FlowGroupingMode.PRIORITY_SCORE) "Priority" else "Energy",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                        }
                    }

                    // Expandable filter drawer toggle
                    val filterActive = showFiltersExpanded || activeFilterTag != null
                    Surface(
                        onClick = { showFiltersExpanded = !showFiltersExpanded },
                        shape = RoundedCornerShape(10.dp),
                        color = if (filterActive) {
                            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f)
                        } else {
                            NeuroFlowThemeV2Colors.SlateSurfaceAlt
                        },
                        border = BorderStroke(
                            0.75.dp,
                            if (filterActive) {
                                NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.55f)
                            } else {
                                NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("flow_filter_toggle_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = if (showFiltersExpanded) "Hide filters" else "Show filters",
                                tint = if (filterActive) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Filter",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (filterActive) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                    }
                }
            }

            // Collapsible Tag Strip & Grouping Segmented Control (hidden by default for zero clutter)
            AnimatedVisibility(
                visible = showFiltersExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.9f),
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.availableTags) { tag ->
                                val isSelected = if (tag == "All") {
                                    state.selectedTag == null || state.selectedTag == "All"
                                } else {
                                    state.selectedTag == tag
                                }

                                FilterChip(
                                    selected = isSelected,
                                    onClick = { viewModel.selectTag(if (tag == "All") null else tag) },
                                    label = {
                                        Text(
                                            tag,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                                        selectedLabelColor = NeuroFlowThemeV2Colors.OnPrimary,
                                        containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                        labelColor = NeuroFlowThemeV2Colors.TextSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f),
                                        selectedBorderColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }

                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("flow_grouping_segmented_toggle")
                        ) {
                            SegmentedButton(
                                selected = state.groupingMode == FlowGroupingMode.PRIORITY_SCORE,
                                onClick = { viewModel.setGroupingMode(FlowGroupingMode.PRIORITY_SCORE) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f),
                                    activeContentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    inactiveContainerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                    inactiveContentColor = NeuroFlowThemeV2Colors.TextSecondary
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("flow_toggle_priority")
                            ) {
                                Text(
                                    text = "Priority Score",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            SegmentedButton(
                                selected = state.groupingMode == FlowGroupingMode.ENERGY_DEMAND,
                                onClick = { viewModel.setGroupingMode(FlowGroupingMode.ENERGY_DEMAND) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f),
                                    activeContentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    inactiveContainerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                    inactiveContentColor = NeuroFlowThemeV2Colors.TextSecondary
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("flow_toggle_energy")
                            ) {
                                Text(
                                    text = "Energy Demand",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Minimal Dual-Categorized Flow Stream (tap any card for full insights & actions)
            if (visibleStreamTasks.isEmpty() && topTask == null &&
                state.activeWorkContext != WorkContextPreset.ANYWHERE &&
                state.hiddenByContextCount > 0
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = NeuroFlowPaletteV2.SurfaceCard,
                    border = BorderStroke(0.85.dp, NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("flow_context_empty_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No tasks match ${state.activeWorkContext.label}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "${state.hiddenByContextCount} task${if (state.hiddenByContextCount == 1) "" else "s"} filtered out by your current place preset.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                        OutlinedButton(
                            onClick = { viewModel.setWorkContextPreset(WorkContextPreset.ANYWHERE) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("flow_context_reset_empty_button")
                        ) {
                            Text(
                                text = "Reset to Anywhere",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowPaletteV2.ReboundCyan
                            )
                        }
                    }
                }
            } else {
                EnergyTimelineStream(
                    scheduledTasks = visibleStreamTasks,
                    onTaskClick = { task ->
                        viewModel.recordPickedInstead(task)
                        onStartFocus(task.id)
                    },
                    onCompleteTask = { task ->
                        locallyCompletedIds = locallyCompletedIds + task.id
                        if (task.isFrog) showFrogConfetti = true
                        viewModel.completeTask(task)
                    },
                    onDeferTask = { task -> viewModel.deferTask(task) },
                    onBreakDownTask = { task -> viewModel.breakDownTask(task) },
                    onEditTask = { task -> editingTask = task },
                    onShiftToPeak = { task -> viewModel.shiftTaskToPeak(task) },
                    timeline = state.energyTimeline,
                    fatigueScores = state.fatigueScoresByTaskId,
                    nowMillis = nowMillis,
                    groupingMode = state.groupingMode,
                    priorityScoresByTaskId = state.priorityScoresByTaskId,
                    currentEnergyLevel = currentEnergyLevel,
                    showHeader = false,
                    hasSpotlightTask = spotlightTaskId != null,
                    onInspectScore = { task -> inspectingScoreTask = task }
                )
            }

            if (state.totalReadyTaskCount > 7) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    onClick = onNavigateToPlan,
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurface,
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .heightIn(min = 48.dp)
                        .testTag("flow_top7_footer")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Showing Top 7 of ${state.totalReadyTaskCount} ready tasks · See all in Plan →",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val visibleSnoozedTasks = remember(
                state.snoozedTasks,
                locallyCompletedIds,
                topTask?.id
            ) {
                state.snoozedTasks.filterNot { task ->
                    task.id in locallyCompletedIds || task.id == topTask?.id
                }
            }
            if (visibleSnoozedTasks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                SnoozedTasksSection(
                    snoozedTasks = visibleSnoozedTasks,
                    mlEvaluationsByTaskId = state.mlEvaluationsByTaskId,
                    onBringBackTask = { task -> viewModel.bringBackSkippedTask(task) },
                    onTaskClick = { task -> editingTask = task }
                )
            }

            Spacer(modifier = Modifier.height(104.dp))
        }
        }
    }

    if (showComposer) {
        SmartTaskComposerSheetV2(
            onDismiss = { showComposer = false },
            mode = SheetMode.Create,
            circadianSummary = state.circadianSummary,
            onSave = { task ->
                showComposer = false
                viewModel.addTask(task)
            },
            onSaveReminder = { reminder ->
                showComposer = false
                viewModel.saveEventReminder(reminder)
            },
            initialEntryKind = composerInitialKind,
            completedTasks = state.completedTasks,
            activeTasks = state.activeTasks,
            availableGoals = state.activeGoals,
            energyTimeline = state.energyTimeline,
            preferences = state.preferences,
            burnoutRiskState = state.burnoutRiskState
        )
    }

    editingTask?.let { task ->
        SmartTaskComposerSheetV2(
            onDismiss = { editingTask = null },
            mode = SheetMode.Edit(task),
            circadianSummary = state.circadianSummary,
            onSave = { updated ->
                editingTask = null
                viewModel.updateTask(updated)
            },
            onDelete = { target ->
                editingTask = null
                viewModel.deleteTask(target)
            },
            completedTasks = state.completedTasks,
            activeTasks = state.activeTasks,
            availableGoals = state.activeGoals,
            energyTimeline = state.energyTimeline,
            preferences = state.preferences,
            burnoutRiskState = state.burnoutRiskState
        )
    }

    editingReminder?.let { reminder ->
        SmartTaskComposerSheetV2(
            onDismiss = { editingReminder = null },
            mode = SheetMode.Create,
            circadianSummary = state.circadianSummary,
            onSave = { _ -> editingReminder = null },
            onSaveReminder = { updated ->
                editingReminder = null
                viewModel.saveEventReminder(updated)
            },
            initialEntryKind = ComposerEntryKind.REMINDER,
            editingReminder = reminder,
            completedTasks = state.completedTasks,
            activeTasks = state.activeTasks,
            availableGoals = state.activeGoals,
            energyTimeline = state.energyTimeline,
            preferences = state.preferences,
            burnoutRiskState = state.burnoutRiskState
        )
    }

    inspectingScoreTask?.let { task ->
        val breakdown = state.scoreBreakdownsByTaskId[task.id]
            ?: com.neuroflow.app.domain.service.TaskScoreBreakdown(
                taskId = task.id,
                totalScore = (state.priorityScoresByTaskId[task.id] ?: 50).toDouble(),
                urgencyScore = 50.0,
                impactScore = task.impactScore.toDouble().coerceIn(0.0, 100.0),
                energyFitScore = 50.0,
                momentumScore = 0.0,
                bufferedDurationMinutes = TaskBlockPlan.plannedMinutes(task)
            )
        TaskScoreBreakdownSheet(
            task = task,
            breakdown = breakdown,
            onResetMl = if (state.mlSignalCount > 0) {
                {
                    inspectingScoreTask = null
                    viewModel.resetNextUpMlModel()
                }
            } else null,
            onDismiss = { inspectingScoreTask = null }
        )
    }

    skippingHeroTask?.let { task ->
        FlowQuickSkipSheet(
            task = task,
            mlSignalCount = state.mlSignalCount,
            mlConfidencePercent = state.mlConfidencePercent,
            taskFitPercent = state.mlEvaluationsByTaskId[task.id]?.let {
                (it.predictedProbability * 100.0).toInt().coerceIn(0, 100)
            },
            onSelectReason = { reason, autoBreakDown ->
                skippingHeroTask = null
                viewModel.skipNextUpTask(task = task, reason = reason, autoBreakDown = autoBreakDown)
            },
            onDoorway2mStart = { targetTask ->
                viewModel.recordDoorway2mStart(targetTask)
                (onStartDoorwayFocus ?: onStartFocus)(targetTask.id)
            },
            onResetMl = {
                skippingHeroTask = null
                viewModel.resetNextUpMlModel()
            },
            onDismiss = { skippingHeroTask = null }
        )
    }

    if (showShutdownSheet) {
        val shutdownSummary = remember(
            state.activeTasks,
            state.completedTasks,
            state.preferences.wakeUpHour,
            state.preferences.workDayStart,
            nowMinute
        ) {
            viewModel.buildEveningShutdownSummary()
        }
        EveningShutdownRitualSheet(
            summary = shutdownSummary,
            onConfirmShutdown = { selectedRolloverIds, brainDumpNote ->
                showShutdownSheet = false
                viewModel.executeEveningShutdown(selectedRolloverIds, brainDumpNote)
            },
            onDismiss = { showShutdownSheet = false }
        )
    }

    selectedReminder?.let { reminder ->
        val reminderSheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden }
        )
        ModalBottomSheet(
            onDismissRequest = { selectedReminder = null },
            sheetState = reminderSheetState,
            containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
            dragHandle = null
        ) {
            ReminderDetailPopupContent(
                reminder = reminder,
                nowMillis = nowMillis,
                onMarkDone = {
                    selectedReminder = null
                    viewModel.completeEventReminder(reminder.id)
                },
                onEdit = {
                    selectedReminder = null
                    editingReminder = reminder
                },
                onDelete = {
                    selectedReminder = null
                    viewModel.deleteEventReminder(reminder.id)
                },
                onClose = { selectedReminder = null }
            )
        }
    }

    if (showNotesSheet) {
        QuickNotesBottomSheet(
            notes = recentNotes,
            onSaveNote = { title, content -> viewModel.saveQuickNote(content, title) },
            onDismiss = { showNotesSheet = false },
            onOpenFullNotes = onNavigateToNotes,
            onCreateTaskSynthesis = { syn, content -> viewModel.addTaskFromNote(syn, content) },
            onCreateTask = { title, desc -> viewModel.addTaskFromNote(title, desc) },
            onSynthesizeNote = { viewModel.synthesizeQuickNote(it) }
        )
    }

    if (state.dailyBlueprint != null || state.isBlueprintLoading) {
        DailyBlueprintBottomSheet(
            blueprint = state.dailyBlueprint,
            isLoading = state.isBlueprintLoading,
            includedTaskIds = state.blueprintIncludedTaskIds,
            onToggleTask = { taskId, included -> viewModel.toggleBlueprintTask(taskId, included) },
            onApply = { viewModel.applyDailyBlueprint() },
            onDismiss = { viewModel.dismissDailyBlueprint() },
            fatigueScoresByTaskId = state.fatigueScoresByTaskId,
            onRegenerate = { viewModel.openDailyBlueprint() }
        )
    }

    if (showEasyWinSheet) {
        EasyWinPickerSheet(
            easyWinTasks = run {
                val completedSet = state.completedTasks.map { it.id }.toSet() + locallyCompletedIds
                state.activeTasks
                    .filter { task ->
                        task.status == TaskStatus.ACTIVE &&
                            task.quadrant != Quadrant.ELIMINATE &&
                            task.id !in completedSet &&
                            task.waitingFor.isBlank() &&
                            (task.energyLevel == EnergyLevel.LOW || TaskBlockPlan.plannedMinutes(task) <= 15)
                    }
                    .sortedWith(
                        compareBy<TaskEntity> { TaskBlockPlan.plannedMinutes(it) }
                            .thenBy { it.energyLevel != EnergyLevel.LOW }
                    )
            },
            onStartTask = { id ->
                state.activeTasks.find { it.id == id }?.let { viewModel.recordPickedInstead(it) }
                onStartFocus(id)
            },
            onDoorwayStartTask = { id ->
                state.activeTasks.find { it.id == id }?.let { viewModel.recordPickedInstead(it) }
                (onStartDoorwayFocus ?: onStartFocus)(id)
            },
            onDismiss = { showEasyWinSheet = false }
        )
    }

    if (activeQuickSheet != FlowQuickSheet.NONE) {
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden }
        )
        val sheetEnergyScore = state.energyUi?.rawEnergy ?: 50f
        val sheetBattery = state.energyUi?.availableEnergy ?: 72
        val sheetEnergyLevel = when {
            sheetBattery >= 65 -> EnergyLevel.HIGH
            sheetBattery >= 35 -> EnergyLevel.MEDIUM
            else -> EnergyLevel.LOW
        }
        ModalBottomSheet(
            onDismissRequest = { activeQuickSheet = FlowQuickSheet.NONE },
            sheetState = sheetState,
            containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
            dragHandle = null
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                EnergyBioHubTabBar(
                    selectedTab = activeQuickSheet,
                    boostPoints = state.currentEnergyBoostPoints,
                    boosterCount = state.energyBoosterRecommendations.size,
                    activePlasmaMg = state.activePlasmaMg,
                    isSimulationActive = state.simulationState.isActive,
                    onSelectTab = { activeQuickSheet = it }
                )

                when (activeQuickSheet) {
                    FlowQuickSheet.ENERGY -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 28.dp)
                                .testTag("flow_energy_bottom_sheet")
                        ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ShowChart,
                                    contentDescription = null,
                                    tint = headerAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Biological Energy & 24h Curve",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                            }
                            IconButton(
                                onClick = { activeQuickSheet = FlowQuickSheet.NONE },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close energy dashboard",
                                    tint = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        CircadianHeroBarometer(
                            summary = state.circadianEnergySummary,
                            rawEnergyScore = sheetEnergyScore,
                            batteryPercent = sheetBattery,
                            energyZone = sheetEnergyLevel,
                            sleepPressurePoints = state.energyUi?.sleepPressurePoints ?: 450,
                            fatigueZone = state.energyUi?.fatigueZone ?: com.neuroflow.app.domain.model.FatigueZone.RESTED,
                            circadianFactor = state.energyUi?.circadianFactor ?: 0.85f,
                            recommendedTask = state.recommendedTask,
                            onStartRecommendedTask = { taskId ->
                                activeQuickSheet = FlowQuickSheet.NONE
                                onStartFocus(taskId)
                            },
                            onNavigateToMEQ = {
                                activeQuickSheet = FlowQuickSheet.NONE
                                onNavigateToMEQ()
                            },
                            onNavigateToSleepLogs = {
                                activeQuickSheet = FlowQuickSheet.NONE
                                onNavigateToSleepLogs()
                            },
                            dayTimeline = state.energyTimeline,
                            cognitiveBlocks = state.dailyCognitiveBlocks,
                            naps = state.daytimeNaps,
                            isFallbackSleep = state.isFallbackSleep,
                            learnedSampleCount = state.learnedSampleCount,
                            stimulantDoses = state.stimulantDoses,
                            isCrashWindow = state.isCrashWindow,
                            activePlasmaMg = state.activePlasmaMg,
                            socialJetlagLagHours = state.socialJetlagLagHours,
                            predictedSwsSuppressionPercent = state.predictedSwsSuppressionPercent,
                            latestSafeStimulantCutoffFormatted = state.latestSafeStimulantCutoffFormatted,
                            simulationState = state.simulationState,
                            onToggleSimulationMode = { active -> viewModel.toggleSimulationMode(active) },
                            onToggleSimulatedLever = { lever -> viewModel.toggleSimulatedLever(lever) },
                            onResetSimulation = { viewModel.resetSimulation() },
                            onApplySimulationToPlan = { viewModel.applySimulationToPlan() },
                            onClearStimulants = { viewModel.clearAllStimulants() },
                            onRemoveStimulantDose = { dose -> viewModel.removeStimulantDose(dose.timestampMillis, dose.type) },
                            onLogStimulant = { type -> viewModel.logStimulant(type) },
                            onLogPhysiologicalEvent = { type -> viewModel.logPhysiologicalEvent(type) },
                            onClearPhysiologicalEvents = { viewModel.clearAllPhysiologicalEvents() },
                            unboostedDayTimeline = state.unboostedDayTimeline,
                            currentEnergyBoostPoints = state.currentEnergyBoostPoints,
                            energyBoosterRecommendations = state.energyBoosterRecommendations,
                            graphBoosterMarkers = state.graphBoosterMarkers,
                            previewedBoosterId = state.previewedBoosterId,
                            previewedBoosterTimeline = state.previewedBoosterTimeline,
                            previewedBoosterSummary = state.previewedBoosterSummary,
                            energyBoostDeltaBanner = state.energyBoostDeltaBanner,
                            onTogglePreviewBooster = { rec -> viewModel.togglePreviewEnergyBooster(rec) },
                            onCompleteBooster = { rec -> viewModel.completeEnergyBooster(rec) },
                            onStartBoosterTimer = onStartBreakTimer,
                            onRefreshUnlockedSchedule = { viewModel.refreshUnlockedScheduleAfterBoost() },
                            onDismissEnergyBoostDeltaBanner = { viewModel.dismissEnergyBoostDeltaBanner() },
                            physEventCooldownMinutes = state.physEventCooldownMinutes,
                            showInlineBoostAndBio = false,
                            showInlineSimulateControls = false,
                            initialGraphExpanded = true,
                            showCompactMetricsWithGraph = true,
                            isOvertimeActive = state.isOvertimeActive,
                            onToggleOvertimeClick = { viewModel.toggleOvertimeTonight() }
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            ActiveBiophysicalImpulseStrip(
                                cognitiveBlocks = state.dailyCognitiveBlocks,
                                activePlasmaMg = state.activePlasmaMg,
                                nowMillis = nowMillis
                            )
                        }
                    }
                }

                FlowQuickSheet.BOOST -> {
                    BoostEnergyPopupContent(
                        batteryPercent = sheetBattery,
                        boostPoints = state.currentEnergyBoostPoints,
                        recommendations = state.energyBoosterRecommendations,
                        previewedBoosterId = state.previewedBoosterId,
                        previewedBoosterSummary = state.previewedBoosterSummary,
                        energyBoostDeltaBanner = state.energyBoostDeltaBanner,
                        onTogglePreview = { rec -> viewModel.togglePreviewEnergyBooster(rec) },
                        onComplete = { rec -> viewModel.completeEnergyBooster(rec) },
                        onStartTimer = onStartBreakTimer,
                        onRefreshUnlockedSchedule = { viewModel.refreshUnlockedScheduleAfterBoost() },
                        onDismissDeltaBanner = { viewModel.dismissEnergyBoostDeltaBanner() },
                        onOpenEnergyCurve = { activeQuickSheet = FlowQuickSheet.ENERGY },
                        onOpenBioLog = { activeQuickSheet = FlowQuickSheet.BIO_LOG },
                        onClose = { activeQuickSheet = FlowQuickSheet.NONE },
                        contextSignals = state.boosterContextSignals,
                        onSkip = { rec -> viewModel.skipEnergyBooster(rec) }
                    )
                }

                FlowQuickSheet.BIO_LOG -> {
                    BioLogPopupContent(
                        stimulantDoses = state.stimulantDoses,
                        isCrashWindow = state.isCrashWindow,
                        activePlasmaMg = state.activePlasmaMg,
                        predictedSwsSuppressionPercent = state.predictedSwsSuppressionPercent,
                        latestSafeStimulantCutoffFormatted = state.latestSafeStimulantCutoffFormatted,
                        cognitiveBlocks = state.dailyCognitiveBlocks,
                        physEventCooldownMinutes = state.physEventCooldownMinutes,
                        nowMillis = nowMillis,
                        onLogStimulant = { type -> viewModel.logStimulant(type) },
                        onRemoveStimulantDose = { dose -> viewModel.removeStimulantDose(dose.timestampMillis, dose.type) },
                        onClearStimulants = { viewModel.clearAllStimulants() },
                        onLogPhysiologicalEvent = { type -> viewModel.logPhysiologicalEvent(type) },
                        onClearPhysiologicalEvents = { viewModel.clearAllPhysiologicalEvents() },
                        onClose = { activeQuickSheet = FlowQuickSheet.NONE },
                        todayPhysiologicalLogs = state.todayPhysiologicalLogs,
                        onLogStimulantAtTime = { type, ts -> viewModel.logStimulant(type, ts) },
                        onUpdateStimulantDoseTime = { dose, newTs ->
                            viewModel.updateStimulantDoseTimestamp(dose.timestampMillis, dose.type, newTs)
                        },
                        onLogPhysiologicalEventAtTime = { type, ts -> viewModel.logPhysiologicalEvent(type, ts) },
                        onUpdatePhysiologicalEventTime = { log, newTs ->
                            viewModel.updatePhysiologicalEventTimestamp(log.type, log.timestampMillis, newTs)
                        },
                        onRemovePhysiologicalEvent = { log ->
                            viewModel.removePhysiologicalEvent(log.type, log.timestampMillis)
                        }
                    )
                }

                FlowQuickSheet.SIMULATE -> {
                    SimulateLeversPopupContent(
                        batteryPercent = sheetBattery,
                        currentPhase = currentPhase,
                        simulationState = state.simulationState,
                        onToggleSimulatedLever = { lever -> viewModel.toggleSimulatedLever(lever) },
                        onResetSimulation = { viewModel.resetSimulation() },
                        onApplySimulationToPlan = { viewModel.applySimulationToPlan() },
                        onOpenEnergyCurve = { activeQuickSheet = FlowQuickSheet.ENERGY },
                        onClose = { activeQuickSheet = FlowQuickSheet.NONE }
                    )
                }

                    FlowQuickSheet.NONE -> Unit
                }
            }
        }
    }

    if (showPresetSwitcher) {
        PresetSwitcherSheet(
            presets = state.presets,
            activePreset = state.activePreset,
            isPresetCustomized = state.isPresetCustomized,
            onSelectPreset = { id -> viewModel.applyPreset(id) },
            onSaveCurrentAsCustom = { name, subtitle -> viewModel.saveCurrentAsCustomPreset(name, subtitle) },
            onCreateCustomPreset = { preset -> viewModel.upsertCustomPreset(preset, activate = true) },
            onDeleteCustomPreset = { id -> viewModel.deleteCustomPreset(id) },
            onDismiss = { showPresetSwitcher = false }
        )
    }

    FrogConfettiOverlay(trigger = showFrogConfetti)
    LaunchedEffect(showFrogConfetti) {
        if (showFrogConfetti) {
            kotlinx.coroutines.delay(2500)
            showFrogConfetti = false
        }
    }
}

@Composable
private fun EnergyBioHubTabBar(
    selectedTab: FlowQuickSheet,
    boostPoints: Int,
    boosterCount: Int,
    activePlasmaMg: Double,
    isSimulationActive: Boolean,
    onSelectTab: (FlowQuickSheet) -> Unit
) {
    val tabs = listOf(
        Triple(FlowQuickSheet.ENERGY, "Curve", null as String?),
        Triple(
            FlowQuickSheet.BOOST,
            "Boost",
            when {
                boostPoints > 0 -> "+$boostPoints%"
                boosterCount > 0 -> "$boosterCount"
                else -> null
            }
        ),
        Triple(
            FlowQuickSheet.BIO_LOG,
            "Bio Log",
            if (activePlasmaMg >= 10.0) "${activePlasmaMg.toInt()}mg" else null
        ),
        Triple(
            FlowQuickSheet.SIMULATE,
            "Simulate",
            if (isSimulationActive) "On" else null
        )
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)
            .testTag("energy_bio_hub_tab_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { (tab, label, badge) ->
                val isSelected = selectedTab == tab
                val tabAccent = when (tab) {
                    FlowQuickSheet.ENERGY -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    FlowQuickSheet.BOOST -> NeuroFlowPaletteV2.OptimalEmerald
                    FlowQuickSheet.BIO_LOG -> NeuroFlowPaletteV2.ReboundCyan
                    FlowQuickSheet.SIMULATE -> NeuroFlowPaletteV2.PeakAmber
                    FlowQuickSheet.NONE -> NeuroFlowThemeV2Colors.TextSecondary
                }
                Surface(
                    onClick = { onSelectTab(tab) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) tabAccent.copy(alpha = 0.18f) else Color.Transparent,
                    border = if (isSelected) BorderStroke(0.85.dp, tabAccent.copy(alpha = 0.55f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("energy_bio_hub_tab_${tab.name.lowercase()}")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (isSelected) tabAccent else NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (badge != null) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                fontWeight = FontWeight.Bold,
                                color = tabAccent,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlimCircadianEnergyPill(
    phase: EnergyPhase,
    accent: Color,
    batteryPercent: Int,
    boostPoints: Int,
    highlightBadge: String?,
    cognitiveBudgetMinutes: Int,
    isOvertimeActive: Boolean,
    isStretchMode: Boolean,
    isCrashWindow: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val budgetLabel = when {
        isOvertimeActive -> "${cognitiveBudgetMinutes}m OT"
        isStretchMode -> "${cognitiveBudgetMinutes}m stretch"
        else -> "${cognitiveBudgetMinutes}m"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 2.dp,
        border = BorderStroke(
            width = 0.85.dp,
            brush = NeuroFlowPaletteV2.specularBorderBrush(accent, alphaBoost = 0.7f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .heightIn(min = 48.dp)
            .testTag("flow_slim_energy_pill")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(accent, CircleShape)
                )
                Text(
                    text = PhaseBadgeText(phase),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = accent,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "$batteryPercent%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (highlightBadge != null) {
                    val badgeTint = if (boostPoints > 0 || highlightBadge.contains("Boost")) {
                        NeuroFlowPaletteV2.OptimalEmerald
                    } else if (highlightBadge.startsWith("Sim")) {
                        NeuroFlowPaletteV2.PeakAmber
                    } else {
                        NeuroFlowPaletteV2.ReboundCyan
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = badgeTint.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = highlightBadge,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.ExtraBold,
                            color = badgeTint,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
                if (isCrashWindow) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = "Crash Guard active",
                        tint = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = budgetLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    maxLines = 1
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(0.75.dp, accent.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ShowChart,
                            contentDescription = "Open Energy and Bio Hub",
                            tint = accent,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Hub",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowWillpowerMoodBar(
    selectedMoodToday: WillpowerMood?,
    effectiveMood: WillpowerMood,
    isLowMotivationMode: Boolean,
    onSelectMood: (WillpowerMood) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("flow_mood_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(WillpowerMood.entries) { mood ->
            val isManualSelected = selectedMoodToday == mood
            val isAutoEffective = selectedMoodToday == null && isLowMotivationMode && effectiveMood == mood
            val chipAccent = when (mood) {
                WillpowerMood.SHARP -> NeuroFlowPaletteV2.OptimalEmerald
                WillpowerMood.STEADY -> NeuroFlowPaletteV2.ReboundCyan
                WillpowerMood.LOW_WILL -> NeuroFlowPaletteV2.PeakAmber
                WillpowerMood.STRESSED -> NeuroFlowPaletteV2.RecoveryRose
            }
            Surface(
                onClick = { onSelectMood(mood) },
                shape = RoundedCornerShape(12.dp),
                color = when {
                    isManualSelected -> chipAccent.copy(alpha = 0.22f)
                    isAutoEffective -> chipAccent.copy(alpha = 0.12f)
                    else -> NeuroFlowPaletteV2.SurfaceCard
                },
                border = BorderStroke(
                    width = if (isManualSelected || isAutoEffective) 1.dp else 0.75.dp,
                    color = when {
                        isManualSelected -> chipAccent
                        isAutoEffective -> chipAccent.copy(alpha = 0.55f)
                        else -> NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)
                    }
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("flow_mood_chip_${mood.name.lowercase()}")
            ) {
                Text(
                    text = if (isAutoEffective) "${mood.shortBadge} · Auto" else mood.shortBadge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (isManualSelected || isAutoEffective) FontWeight.ExtraBold else FontWeight.SemiBold
                    ),
                    color = if (isManualSelected || isAutoEffective) chipAccent else NeuroFlowThemeV2Colors.TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun FlowWorkContextPresetBar(
    activePreset: WorkContextPreset,
    hiddenByContextCount: Int,
    onSelectPreset: (WorkContextPreset) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("flow_context_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(WorkContextPreset.entries) { preset ->
            val isSelected = activePreset == preset
            val presetIcon = when (preset) {
                WorkContextPreset.ANYWHERE -> Icons.Default.Public
                WorkContextPreset.AT_DESK -> Icons.Default.Laptop
                WorkContextPreset.OUT_AND_ABOUT -> Icons.AutoMirrored.Filled.DirectionsWalk
                WorkContextPreset.LOW_NOISE -> Icons.AutoMirrored.Filled.VolumeOff
            }
            val chipAccent = when (preset) {
                WorkContextPreset.ANYWHERE -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                WorkContextPreset.AT_DESK -> NeuroFlowPaletteV2.ReboundCyan
                WorkContextPreset.OUT_AND_ABOUT -> NeuroFlowPaletteV2.OptimalEmerald
                WorkContextPreset.LOW_NOISE -> NeuroFlowPaletteV2.PeakAmber
            }
            Surface(
                onClick = { onSelectPreset(preset) },
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected) chipAccent.copy(alpha = 0.20f) else NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(
                    width = if (isSelected) 1.dp else 0.75.dp,
                    color = if (isSelected) chipAccent else NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("flow_context_chip_${preset.name.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = presetIcon,
                        contentDescription = null,
                        tint = if (isSelected) chipAccent else NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                        ),
                        color = if (isSelected) chipAccent else NeuroFlowThemeV2Colors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        if (activePreset != WorkContextPreset.ANYWHERE && hiddenByContextCount > 0) {
            item {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                ) {
                    Text(
                        text = "$hiddenByContextCount hidden",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("flow_context_hidden_count")
                    )
                }
            }
        }
    }
}



