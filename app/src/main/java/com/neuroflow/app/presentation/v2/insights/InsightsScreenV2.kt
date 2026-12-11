package com.neuroflow.app.presentation.v2.insights

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.work.WorkManager
import com.neuroflow.app.domain.assistant.BriefActionType
import com.neuroflow.app.domain.assistant.BriefPillarCard
import com.neuroflow.app.domain.assistant.BriefPrimaryAction
import com.neuroflow.app.domain.assistant.BriefTone
import com.neuroflow.app.domain.assistant.CheckInDailyStatus
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.DailyLogbookEntry
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.timeusage.InsightAction
import com.neuroflow.app.domain.timeusage.LedgerBlockRef
import com.neuroflow.app.presentation.common.LogTimeBlockPrefill
import com.neuroflow.app.presentation.common.LogTimeBlockSheet
import com.neuroflow.app.presentation.common.UlyssesContractSheet
import com.neuroflow.app.presentation.v2.assistant.SmartAssistantViewModel
import com.neuroflow.app.presentation.v2.assistant.SmartCheckInPopupCard
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.time.ZoneId
import kotlin.math.roundToInt

private enum class VaultTabMode {
    TIME_USAGE,
    BRIEF_AND_LOGBOOK
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreenV2(
    onNavigateToMEQ: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {},
    onNavigateToHistory: () -> Unit = {},
    onNavigateToIdentity: () -> Unit = {},
    onNavigateToNotes: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onStartDoorwayFocus: (String) -> Unit = {},
    onOpenHyperFocus: () -> Unit = {},
    onOpenCalculators: () -> Unit = {},
    onStartBreakTimer: (Int) -> Unit = {},
    viewModel: InsightsViewModelV2 = hiltViewModel(),
    smartAssistantViewModel: SmartAssistantViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val isCalibrating by viewModel.isCalibratingCoach.collectAsState()
    val metrics by viewModel.insightsMetricsFlow.collectAsState()
    val assistantState by smartAssistantViewModel.uiState.collectAsState()

    var selectedTabName by rememberSaveable { mutableStateOf(VaultTabMode.TIME_USAGE.name) }
    val selectedTab = remember(selectedTabName) {
        runCatching { VaultTabMode.valueOf(selectedTabName) }.getOrDefault(VaultTabMode.TIME_USAGE)
    }

    var showUlyssesSheet by remember { mutableStateOf(false) }
    var showAdvancedScience by rememberSaveable { mutableStateOf(false) }
    var editingLogType by remember { mutableStateOf<CheckInLogType?>(null) }
    var activeLogBlockPrefill by remember { mutableStateOf<LogTimeBlockPrefill?>(null) }
    var showCalibrationDetails by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val workManager = remember(context) { viewModel.workManager ?: WorkManager.getInstance(context) }

    LaunchedEffect(Unit) {
        viewModel.refreshUsageIfNeeded()
    }

    LaunchedEffect(state.feedbackMessage) {
        val msg = state.feedbackMessage
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearFeedbackMessage()
        }
    }

    val hasPendingCheckIn = remember(assistantState.todayLogbook) {
        assistantState.todayLogbook.any { it.status == CheckInDailyStatus.PENDING }
    }

    // Smart default gap when tapping "+ Log" with no prefill
    val smartDefaultGap = remember(state.timeUsageReport) {
        state.timeUsageReport.ribbonSegments
            .filter { it.sourceRef is LedgerBlockRef.InvisibleGap && it.durationMinutes >= 20 }
            .maxByOrNull { it.durationMinutes }
            ?.let { it.startMillis to it.endMillis }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Clean Personal Vault Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Vault",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = if (selectedTab == VaultTabMode.TIME_USAGE) {
                            "Time usage ledger & leak intelligence"
                        } else {
                            "Daily brief, check-in logbook & records"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.LocalFireDepartment,
                                contentDescription = null,
                                tint = NeuroFlowThemeV2Colors.WarmAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${state.dailyStreak}d",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.WarmAmber
                            )
                        }
                    }

                    IconButton(
                        onClick = onNavigateToSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("vault_settings_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Open Settings",
                            tint = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
            }

            // 2. Calm 2-Mode Segmented Switcher (Time Usage | Brief & Logbook)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowThemeV2Colors.SlateSurface,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VaultSegmentButton(
                        label = "Time Usage",
                        selected = selectedTab == VaultTabMode.TIME_USAGE,
                        showDot = false,
                        testTag = "vault_tab_time_usage",
                        onClick = { selectedTabName = VaultTabMode.TIME_USAGE.name },
                        modifier = Modifier.weight(1f)
                    )
                    VaultSegmentButton(
                        label = "Brief & Logbook",
                        selected = selectedTab == VaultTabMode.BRIEF_AND_LOGBOOK,
                        showDot = hasPendingCheckIn && selectedTab != VaultTabMode.BRIEF_AND_LOGBOOK,
                        testTag = "vault_tab_brief_logbook",
                        onClick = { selectedTabName = VaultTabMode.BRIEF_AND_LOGBOOK.name },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 3. Active Mode Content
            when (selectedTab) {
                VaultTabMode.TIME_USAGE -> {
                    VaultTimeUsageTab(
                        report = state.timeUsageReport,
                        selection = state.selectedRange,
                        appRulesCount = state.appCategoryRules.size,
                        onSelectPreset = { viewModel.setRangePreset(it) },
                        onSelectCustomDate = { viewModel.selectCustomDate(it) },
                        onSelectPastDaysCount = { viewModel.setPastDaysCount(it) },
                        onOpenLogSheet = { prefill -> activeLogBlockPrefill = prefill },
                        onConfirmProtectedSlot = { viewModel.confirmProtectedSlot(it) },
                        onSkipProtectedSlot = { viewModel.skipProtectedSlot(it) },
                        onClassifyApp = { pkg, label, bucket -> viewModel.classifyApp(pkg, label, bucket) },
                        onQuickTagGap = { viewModel.quickTagGap(it) },
                        onConfirmEstimatedSleep = { s, e -> viewModel.confirmEstimatedSleep(s, e) },
                        onOpenCalibrationDetails = { showCalibrationDetails = true },
                        onOpenHourlySheet = { viewModel.openHourlySheet() },
                        onInsightAction = { action ->
                            when (action) {
                                is InsightAction.StartDoorwayFocus -> onStartDoorwayFocus(action.taskId)
                                is InsightAction.OpenHyperFocus -> onOpenHyperFocus()
                                is InsightAction.StartBreakTimer -> onStartBreakTimer(action.minutes)
                                is InsightAction.OpenCalibrationDetails -> showCalibrationDetails = true
                                else -> Unit
                            }
                        }
                    )
                }

                VaultTabMode.BRIEF_AND_LOGBOOK -> {
                    VaultDailyBriefCard(
                        state = state,
                        isCalibrating = isCalibrating,
                        onRefreshCoach = { viewModel.calibrateAiCoach() },
                        onPrimaryAction = { action ->
                            when (action.type) {
                                BriefActionType.START_FOCUS -> action.taskId?.let(onStartDoorwayFocus)
                                BriefActionType.TAKE_BREAK -> onStartBreakTimer(action.breakMinutes)
                                BriefActionType.LOG_HYDRATION -> smartAssistantViewModel.logHydrationDrink()
                            }
                        },
                        onExecuteCoachingAction = { coachingAction ->
                            viewModel.executeCoachingAction(
                                action = coachingAction,
                                onStartDoorway = onStartDoorwayFocus,
                                onOpenCalculators = onOpenCalculators
                            )
                        }
                    )

                    if (state.preferences.firstWinCompleted &&
                        state.preferences.geminiApiKey.isBlank() &&
                        !state.preferences.byokBannerDismissed
                    ) {
                        VaultPostWinByokBanner(
                            onAddKey = onNavigateToSettings,
                            onDismiss = { viewModel.dismissByokBanner() }
                        )
                    }

                    VaultTodayLogbookCard(
                        entries = assistantState.todayLogbook,
                        hydrationCount = assistantState.todayHydrationCount,
                        onEntryClick = { editingLogType = it },
                        onAddWater = { smartAssistantViewModel.logHydrationDrink() },
                        onCustomizeSchedule = onNavigateToSettings
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        VaultQuickRecordTile(
                            title = "Quick Notes",
                            subtitle = "Ideas & parked thoughts",
                            icon = Icons.AutoMirrored.Filled.Notes,
                            accent = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            testTag = "vault_quick_notes_card",
                            onClick = onNavigateToNotes,
                            modifier = Modifier.weight(1f)
                        )
                        VaultQuickRecordTile(
                            title = "Completed",
                            subtitle = "${state.totalTasksCompletedToday} done today",
                            icon = Icons.Default.History,
                            accent = NeuroFlowThemeV2Colors.SageGreen,
                            testTag = "vault_completed_history_card",
                            onClick = onNavigateToHistory,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    WeeklyAiFrictionAuditCard(
                        state = state,
                        isCalibrating = isCalibrating,
                        onCalibrateCoach = { viewModel.calibrateAiCoach() },
                        onExecuteCoachingAction = { coachingAction ->
                            viewModel.executeCoachingAction(
                                action = coachingAction,
                                onStartDoorway = onStartDoorwayFocus,
                                onOpenCalculators = onOpenCalculators
                            )
                        }
                    )

                    // Collapsible "Advanced Science & Focus Tools" Drawer (Closed by Default)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurface,
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { showAdvancedScience = !showAdvancedScience }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("vault_advanced_science_toggle"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Psychology,
                                    contentDescription = null,
                                    tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "Advanced Science & Focus Tools",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    Text(
                                        text = "Borbély curves, heatmap, contracts & affirmations",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeuroFlowThemeV2Colors.TextTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (showAdvancedScience) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (showAdvancedScience) "Collapse advanced tools" else "Expand advanced tools",
                                tint = NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                    }

                    AnimatedVisibility(visible = showAdvancedScience) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            BorbelyTwoProcessDeepDiveCard(
                                state = state,
                                onNavigateToMEQ = onNavigateToMEQ,
                                onNavigateToSleepLogs = onNavigateToSleepLogs
                            )
                            val effPeakStart = if (state.preferences.effectivePeakStart in 0..23) state.preferences.effectivePeakStart else state.preferences.peakEnergyStart.coerceIn(0, 23)
                            val effPeakEnd = if (state.preferences.effectivePeakEnd in 0..23) state.preferences.effectivePeakEnd else state.preferences.peakEnergyEnd.coerceIn(0, 23)
                            CircadianDensityHeatmapCard(
                                density = metrics.hourlyDensity,
                                peakStart = effPeakStart,
                                peakEnd = effPeakEnd
                            )
                            UlyssesCommitmentsCard(
                                activeContractsCount = state.activeContractsCount,
                                onCreateContractClick = { showUlyssesSheet = true }
                            )
                            IdentityAffirmationsCard(
                                affirmations = state.preferences.affirmations,
                                onNavigateToIdentity = onNavigateToIdentity
                            )
                        }
                    }
                }
            }
        }
    }

    // Unified Log / Edit Time Block Sheet
    activeLogBlockPrefill?.let { prefill ->
        LogTimeBlockSheet(
            prefill = prefill,
            tasks = state.allTasks,
            distractingPackages = state.preferences.distractingPackages,
            appCategoryRules = state.appCategoryRules,
            appUsageSnapshots = state.appUsageSnapshots,
            recentLogs = state.recentActivityLogs,
            existingSegmentsForOverlap = state.timeUsageReport.ribbonSegments,
            smartDefaultGap = if (prefill.startMillis == null && prefill.durationMinutes == null) smartDefaultGap else null,
            onSave = { req ->
                viewModel.saveTimeBlock(req)
                activeLogBlockPrefill = null
            },
            onDelete = { editLogId, editSessionId ->
                viewModel.deleteTimeBlock(editLogId, editSessionId)
                activeLogBlockPrefill = null
            },
            onClassifyApp = { pkg, label, bucket ->
                viewModel.classifyApp(pkg, label, bucket)
                activeLogBlockPrefill = null
            },
            onRemoveAppRule = { pkg, label ->
                viewModel.removeAppRule(pkg, label)
                activeLogBlockPrefill = null
            },
            onDismiss = { activeLogBlockPrefill = null }
        )
    }

    // Hour-by-Hour Day View Sheet (opened by tapping the Vault donut circle)
    val hourlyReport = state.hourlyDayReport
    val hourlyDay = state.hourlyEpochDay
    if (hourlyReport != null && hourlyDay != null) {
        VaultHourlyDaySheet(
            epochDay = hourlyDay,
            report = hourlyReport,
            onPreviousDay = { viewModel.stepHourlySheetDay(-1L) },
            onNextDay = { viewModel.stepHourlySheetDay(+1L) },
            onJumpToday = { viewModel.selectHourlySheetToday() },
            onOpenPrefill = { prefill -> activeLogBlockPrefill = prefill },
            onDismiss = { viewModel.closeHourlySheet() }
        )
    }

    // Calibration & Friction Details Sheet (replaces retired AnalyticsScreen)
    if (showCalibrationDetails) {
        VaultCalibrationDetailsSheet(
            details = state.timeUsageReport.intelligenceDetails,
            underestimatedPct = state.analyticsSummary?.underestimatedPct ?: 0f,
            overestimatedPct = state.analyticsSummary?.overestimatedPct ?: 0f,
            appCategoryRules = state.appCategoryRules,
            onClassifyApp = { pkg, label, bucket -> viewModel.classifyApp(pkg, label, bucket) },
            onRemoveAppRule = { pkg, label -> viewModel.removeAppRule(pkg, label) },
            onResetEstimationData = { viewModel.resetEstimationData() },
            onDismiss = { showCalibrationDetails = false }
        )
    }

    // Bottom sheet for editing/logging any of the 8 daily check-ins directly from Vault
    editingLogType?.let { logType ->
        val selectedEntry = assistantState.todayLogbook.firstOrNull { it.type == logType }
        val existingLoggedMillis = if (selectedEntry?.status == CheckInDailyStatus.LOGGED) {
            selectedEntry.loggedAtMillis
        } else {
            null
        }
        ModalBottomSheet(
            onDismissRequest = { editingLogType = null },
            containerColor = NeuroFlowPaletteV2.SurfaceCard,
            contentColor = NeuroFlowThemeV2Colors.TextPrimary,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                SmartCheckInPopupCard(
                    type = logType,
                    initialStep = 1,
                    defaultBedHour = assistantState.preferences.sleepHour,
                    defaultWakeHour = assistantState.preferences.wakeUpHour,
                    existingLoggedMillis = existingLoggedMillis,
                    detectedSleep = if (logType == CheckInLogType.SLEEP_RECAP && existingLoggedMillis == null) {
                        assistantState.detectedOvernightSleep
                    } else null,
                    sleepScheduleShiftProposal = if (logType == CheckInLogType.SLEEP_RECAP) {
                        assistantState.sleepScheduleShiftProposal
                    } else null,
                    onAcceptSleepScheduleShift = { proposal ->
                        smartAssistantViewModel.acceptSleepScheduleShift(proposal)
                    },
                    onDismissSleepScheduleShift = {
                        smartAssistantViewModel.dismissSleepScheduleShift()
                    },
                    onLogAtTime = { ts, detail, dur ->
                        smartAssistantViewModel.logCheckInAtTime(logType, ts, detail, dur)
                        editingLogType = null
                    },
                    onLogSleep = { bed, wake ->
                        smartAssistantViewModel.logSleepInterval(bed, wake)
                        editingLogType = null
                    },
                    onSnoozeUntil = { target ->
                        smartAssistantViewModel.snoozeCheckInUntil(logType, target)
                        editingLogType = null
                    },
                    onSkipToday = {
                        smartAssistantViewModel.skipCheckInToday(logType)
                        editingLogType = null
                    },
                    onRemoveLog = if (selectedEntry?.status == CheckInDailyStatus.LOGGED ||
                        selectedEntry?.status == CheckInDailyStatus.SKIPPED
                    ) {
                        {
                            smartAssistantViewModel.removeCheckInLog(logType, selectedEntry.loggedAtMillis)
                            editingLogType = null
                        }
                    } else null,
                    onDismiss = { editingLogType = null }
                )
            }
        }
    }

    if (showUlyssesSheet) {
        UlyssesContractSheet(
            taskRepository = viewModel.taskRepository,
            contractRepository = viewModel.contractRepository,
            workManager = workManager,
            onDismiss = { showUlyssesSheet = false }
        )
    }
}

@Composable
private fun VaultSegmentButton(
    label: String,
    selected: Boolean,
    showDot: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.20f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.45f)) else null,
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .testTag(testTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold
                ),
                color = if (selected) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextSecondary,
                maxLines = 1
            )
            if (showDot) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(NeuroFlowThemeV2Colors.WarmAmber)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultDailyBriefCard(
    state: InsightsUiStateV2,
    isCalibrating: Boolean,
    onRefreshCoach: () -> Unit,
    onPrimaryAction: (BriefPrimaryAction) -> Unit = {},
    onExecuteCoachingAction: (com.neuroflow.app.domain.flow.CoachingAction) -> Unit = {}
) {
    val brief = state.assistantBrief
    val usablePct = state.energyUi?.availableEnergy ?: brief.energyPercent
    val energyColor = when {
        usablePct >= 65 -> NeuroFlowThemeV2Colors.SageGreen
        usablePct >= 40 -> NeuroFlowThemeV2Colors.WarmAmber
        else -> NeuroFlowThemeV2Colors.PulseCoral
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_daily_brief_card"),
        shape = RoundedCornerShape(20.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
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
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Smart Assistant Brief",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        if (brief.statusPill.isNotBlank()) {
                            val subline = listOf(brief.statusPill, brief.trajectoryLabel)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            Text(
                                text = subline,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = NeuroFlowThemeV2Colors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = energyColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, energyColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Energy $usablePct%",
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = energyColor
                    )
                }
            }

            Text(
                text = brief.statusHeadline,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary,
                lineHeight = 20.sp
            )

            if (brief.pillars.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    brief.pillars.forEach { pillar ->
                        VaultBriefPillarRow(pillar = pillar)
                    }
                }
            } else {
                state.plainEnglishTakeaways.forEach { bullet ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = bullet,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val primaryAction = brief.primaryAction
                if (primaryAction != null) {
                    FilledTonalButton(
                        onClick = { onPrimaryAction(primaryAction) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .heightIn(min = 42.dp)
                            .testTag("vault_brief_primary_action_btn")
                    ) {
                        Text(
                            text = primaryAction.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                TextButton(
                    onClick = onRefreshCoach,
                    enabled = !isCalibrating,
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("vault_refresh_coach_btn")
                ) {
                    if (isCalibrating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Refreshing…", fontSize = 12.sp)
                    } else {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Refresh",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            if (state.coachingActions.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.coachingActions.take(2).forEach { coachingAction ->
                        AssistChip(
                            onClick = { onExecuteCoachingAction(coachingAction) },
                            label = {
                                Text(
                                    text = coachingAction.ctaLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("vault_brief_action_${coachingAction.id}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultPostWinByokBanner(
    onAddKey: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_post_win_byok_banner"),
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Optional: Deeper AI Coaching (BYOK)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = "Everything works 100% offline. Add your own Gemini key in Settings anytime to personalize weekly audits & goal breakdowns.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onAddKey,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vault_byok_add_key_btn")
                ) {
                    Text("Add Key in Settings", fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vault_byok_dismiss_btn")
                ) {
                    Text("Dismiss", color = NeuroFlowThemeV2Colors.TextSecondary)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultBriefPillarRow(pillar: BriefPillarCard) {
    val accentColor = when (pillar.tone) {
        BriefTone.OPTIMAL -> NeuroFlowThemeV2Colors.SageGreen
        BriefTone.INFO -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
        BriefTone.CAUTION -> NeuroFlowThemeV2Colors.WarmAmber
        BriefTone.URGENT -> NeuroFlowThemeV2Colors.PulseCoral
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vault_brief_pillar_${pillar.id}"),
        shape = RoundedCornerShape(14.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.32f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .fillMaxHeight()
                    .background(accentColor)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = pillar.eyebrow,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.5.sp,
                    color = accentColor
                )
                Text(
                    text = pillar.headline,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    lineHeight = 20.sp
                )
                Text(
                    text = pillar.detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.sp,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    lineHeight = 19.sp
                )
                if (pillar.metrics.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pillar.metrics.take(3).forEach { metric ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accentColor.copy(alpha = 0.12f),
                                border = BorderStroke(0.5.dp, accentColor.copy(alpha = 0.28f))
                            ) {
                                Text(
                                    text = metric,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultTodayLogbookCard(
    entries: List<DailyLogbookEntry>,
    hydrationCount: Int,
    onEntryClick: (CheckInLogType) -> Unit,
    onAddWater: () -> Unit,
    onCustomizeSchedule: () -> Unit
) {
    val zoneId = remember { ZoneId.systemDefault() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_logbook_card"),
        shape = RoundedCornerShape(20.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Today's Check-In Logbook",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Tap any item to log past time, snooze, or skip",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }

                TextButton(
                    onClick = onCustomizeSchedule,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "Timers",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    )
                }
            }

            entries.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { entry ->
                        val (statusText, statusColor) = when (entry.status) {
                            CheckInDailyStatus.LOGGED -> {
                                val text = if (entry.type == CheckInLogType.SLEEP_RECAP && entry.detailLabel.isNotBlank()) {
                                    "✓ ${entry.detailLabel}"
                                } else {
                                    val t = entry.loggedAtMillis?.let {
                                        SmartAssistantCodecs.formatTimestampShort(it, zoneId)
                                    } ?: "Logged"
                                    "✓ $t"
                                }
                                text to NeuroFlowThemeV2Colors.SageGreen
                            }
                            CheckInDailyStatus.SNOOZED -> {
                                val t = entry.snoozedUntilMillis?.let {
                                    SmartAssistantCodecs.formatTimestampShort(it, zoneId)
                                } ?: "Later"
                                "Later · $t" to NeuroFlowThemeV2Colors.WarmAmber
                            }
                            CheckInDailyStatus.SKIPPED -> {
                                "Skipped" to NeuroFlowThemeV2Colors.TextTertiary
                            }
                            CheckInDailyStatus.PENDING -> {
                                "+ Log · ~${SmartAssistantCodecs.formatMinuteOfDay(entry.defaultMinuteOfDay)}" to NeuroFlowThemeV2Colors.ElectricIndigoGlow
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 60.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .testTag("vault_logbook_tile_${entry.type.name.lowercase()}")
                                .clickable { onEntryClick(entry.type) },
                            shape = RoundedCornerShape(14.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (entry.status == CheckInDailyStatus.LOGGED) {
                                    NeuroFlowThemeV2Colors.SageGreen.copy(alpha = 0.4f)
                                } else {
                                    NeuroFlowThemeV2Colors.SlateBorder
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(entry.type.emoji, fontSize = 15.sp)
                                    Text(
                                        text = entry.type.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowThemeV2Colors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WaterDrop,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Hydration",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                            Text(
                                text = "$hydrationCount cup${if (hydrationCount == 1) "" else "s"} logged today",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = onAddWater,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f),
                            contentColor = NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vault_add_water_btn")
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Add one cup of water",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("1 Cup", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultQuickRecordTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(18.dp))
            .testTag(testTag)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.32f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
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
        }
    }
}

@Composable
private fun UlyssesCommitmentsCard(
    activeContractsCount: Int,
    onCreateContractClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Text("⚔️", fontSize = 16.sp)
                    Text(
                        text = "Ulysses Pre-Commitment Contracts",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
                Text(
                    text = "$activeContractsCount Active",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                )
            }

            Text(
                text = "Lock in decisions ahead of time. Pre-commit stakes on high-friction tasks so future impulses cannot derail execution.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )

            Button(
                onClick = onCreateContractClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowPaletteV2.onAccentColor(NeuroFlowThemeV2Colors.ElectricIndigo)
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create Ulysses Contract", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun BorbelyTwoProcessDeepDiveCard(
    state: InsightsUiStateV2,
    onNavigateToMEQ: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {}
) {
    val pressure = state.energyUi?.sleepPressurePoints ?: 450
    val zone = state.energyUi?.fatigueZone ?: FatigueZone.RESTED
    val circadianFactor = state.energyUi?.circadianFactor ?: 0.85f
    val battery = state.energyUi?.availableEnergy ?: 75
    val profile = state.energyUi?.effectivePeakProfile

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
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
                        Icons.Default.Psychology,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    )
                    Text(
                        "Borbély Two-Process Model",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }

                Text(
                    text = "$battery% Usable",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Black,
                    color = when {
                        battery >= 65 -> NeuroFlowThemeV2Colors.SageGreen
                        battery >= 35 -> NeuroFlowThemeV2Colors.WarmAmber
                        else -> NeuroFlowThemeV2Colors.RoseCoral
                    }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Process C (Circadian Alertness): ${(circadianFactor * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    )
                    Text(
                        "Suprachiasmatic Nucleus",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
                LinearProgressIndicator(
                    progress = { circadianFactor.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                    trackColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Process S (Sleep Pressure): $pressure pts",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Zone: ${zone.name}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = when (zone) {
                            FatigueZone.RESTED -> NeuroFlowThemeV2Colors.SageGreen
                            FatigueZone.MODERATE -> NeuroFlowThemeV2Colors.WarmAmber
                            else -> NeuroFlowThemeV2Colors.RoseCoral
                        }
                    )
                }
                val pressureFraction = (pressure / 3000f).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { pressureFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = when (zone) {
                        FatigueZone.RESTED -> NeuroFlowThemeV2Colors.SageGreen
                        FatigueZone.MODERATE -> NeuroFlowThemeV2Colors.WarmAmber
                        else -> NeuroFlowThemeV2Colors.RoseCoral
                    },
                    trackColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                )
            }

            if (profile != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricTile(
                        label = "Sleep Signal",
                        value = "${(profile.confidence.sleepCoverage * 100).roundToInt()}%",
                        subtitle = "Log coverage"
                    )
                    MetricTile(
                        label = "Wake Stability",
                        value = "${(profile.confidence.wakeConsistency * 100).roundToInt()}%",
                        subtitle = "Anchor rhythm"
                    )
                    MetricTile(
                        label = "Session Fit",
                        value = "${(profile.confidence.behaviorPerformance * 100).roundToInt()}%",
                        subtitle = "Empirical match"
                    )
                }
            }

            val displayPeakStart = if (state.preferences.effectivePeakStart in 0..23) state.preferences.effectivePeakStart else state.preferences.peakEnergyStart.coerceIn(0, 23)
            val displayPeakEnd = if (state.preferences.effectivePeakEnd in 0..23) state.preferences.effectivePeakEnd else state.preferences.peakEnergyEnd.coerceIn(0, 23)
            Text(
                text = "Chronotype: ${(state.preferences.quizChronotype ?: state.preferences.manualChronotype)?.replace('_', ' ') ?: "Intermediate"} • Peak hours: ${String.format("%02d:00", displayPeakStart)} - ${String.format("%02d:00", displayPeakEnd)}",
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onNavigateToMEQ,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("🧬 Chronotype Quiz", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = onNavigateToSleepLogs,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("🌙 Sleep Logs", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Black,
            color = NeuroFlowThemeV2Colors.TextPrimary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = NeuroFlowThemeV2Colors.TextTertiary,
            fontSize = 10.sp
        )
    }
}

@Composable
fun CircadianDensityHeatmapCard(
    density: List<Float>,
    peakStart: Int,
    peakEnd: Int
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("🔥", fontSize = 16.sp)
                    Text(
                        text = "24-Hr Circadian Focus Density Heatmap",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Peak: ${String.format("%02d:00", peakStart)}–${String.format("%02d:00", peakEnd)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.WarmAmber,
                    maxLines = 1
                )
            }

            Text(
                text = "Empirical focus distribution across 24 hourly circadian bins.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )

            val maxDensity = density.maxOrNull()?.coerceAtLeast(0.01f) ?: 1f

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                density.forEachIndexed { hour, frac ->
                    val isPeakHour = if (peakStart <= peakEnd) {
                        hour in peakStart until peakEnd
                    } else {
                        hour >= peakStart || hour < peakEnd
                    }
                    val normalized = (frac / maxDensity).coerceIn(0.05f, 1f)
                    val barHeight = (normalized * 50f).dp.coerceAtLeast(4.dp)
                    val barColor = when {
                        isPeakHour -> NeuroFlowThemeV2Colors.WarmAmber
                        frac > 0.05f -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        else -> NeuroFlowThemeV2Colors.SlateSurfaceAlt
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(barHeight)
                                .background(barColor, RoundedCornerShape(2.dp))
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("00:00", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.TextTertiary, fontSize = 9.sp)
                Text("06:00", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.TextTertiary, fontSize = 9.sp)
                Text("12:00", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.TextTertiary, fontSize = 9.sp)
                Text("18:00", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.TextTertiary, fontSize = 9.sp)
                Text("23:00", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.TextTertiary, fontSize = 9.sp)
            }
        }
    }
}

@Composable
fun IdentityAffirmationsCard(
    affirmations: List<String>,
    onNavigateToIdentity: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("🧘", fontSize = 16.sp)
                    Text(
                        text = "Subliminal Identity Affirmations",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onNavigateToIdentity, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        "Manage",
                        color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }

            if (affirmations.isEmpty()) {
                Text(
                    text = "No affirmations configured yet. Rewire subconscious beliefs and reduce executive resistance by defining your core identity statements.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                OutlinedButton(
                    onClick = onNavigateToIdentity,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Add Identity Affirmations", fontSize = 12.sp)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    affirmations.take(3).forEach { affirmation ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                        ) {
                            Text(
                                text = "“$affirmation”",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeeklyAiFrictionAuditCard(
    state: InsightsUiStateV2,
    isCalibrating: Boolean,
    onCalibrateCoach: () -> Unit,
    onExecuteCoachingAction: (com.neuroflow.app.domain.flow.CoachingAction) -> Unit = {}
) {
    val prefs = state.preferences
    val directive = prefs.adaptiveSystemDirective
    val auditJson = prefs.weeklyAiAuditJson

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Psychology,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "AI Coach",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Weekly check-in from your tasks & time",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))

                FilledTonalButton(
                    onClick = onCalibrateCoach,
                    enabled = !isCalibrating,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 42.dp)
                ) {
                    if (isCalibrating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            if (auditJson.isNotBlank()) "Refresh" else "Run Audit",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (auditJson.isNotBlank()) {
                val auditObj = remember(auditJson) {
                    runCatching { org.json.JSONObject(auditJson) }.getOrNull()
                }
                if (auditObj != null) {
                    val pattern = auditObj.optString("primaryAvoidancePattern", "")
                    val mismatch = auditObj.optString("biologicalCircadianMismatch", "")
                    val trigger = auditObj.optString("neuropsychologicalTrigger", "")
                    val prescriptionsArr = auditObj.optJSONArray("tacticalPrescriptions")

                    if (pattern.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "WHAT'S HAPPENING THIS WEEK",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.5.sp,
                                    color = NeuroFlowThemeV2Colors.WarmAmber
                                )
                                Text(
                                    text = pattern,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary,
                                    lineHeight = 20.sp
                                )
                                if (mismatch.isNotBlank()) {
                                    Text(
                                        text = "Timing: $mismatch",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 13.sp,
                                        color = NeuroFlowThemeV2Colors.TextSecondary,
                                        lineHeight = 19.sp
                                    )
                                }
                                if (trigger.isNotBlank()) {
                                    Text(
                                        text = "Friction: $trigger",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 13.sp,
                                        color = NeuroFlowThemeV2Colors.TextSecondary,
                                        lineHeight = 19.sp
                                    )
                                }
                            }
                        }
                    }

                    if (prescriptionsArr != null && prescriptionsArr.length() > 0) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "TRY THIS TODAY",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.5.sp,
                                color = NeuroFlowThemeV2Colors.BioMint
                            )
                            for (i in 0 until minOf(3, prescriptionsArr.length())) {
                                val item = prescriptionsArr.getJSONObject(i)
                                val name = item.optString("strategyName", "Next Step")
                                val why = item.optString("scientificRationale", "")
                                val action = item.optString("immediateActionProtocol", "")
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.30f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = NeuroFlowThemeV2Colors.TextPrimary
                                        )
                                        if (action.isNotBlank()) {
                                            Text(
                                                text = action,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontSize = 13.sp,
                                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                                lineHeight = 19.sp
                                            )
                                        }
                                        if (why.isNotBlank()) {
                                            Text(
                                                text = why,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontSize = 12.sp,
                                                color = NeuroFlowThemeV2Colors.TextTertiary,
                                                lineHeight = 17.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Tap 'Run Audit' to get a plain-English check-in on what kept getting pushed this week and 2–3 concrete steps for today.",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.sp,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    lineHeight = 19.sp
                )
            }

            if (state.coachingActions.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.coachingActions.take(3).forEach { coachingAction ->
                        FilledTonalButton(
                            onClick = { onExecuteCoachingAction(coachingAction) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("vault_audit_action_${coachingAction.id}")
                        ) {
                            Text(
                                text = coachingAction.ctaLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (directive.isNotBlank()) {
                Text(
                    text = "Calibrated · Personalizes AI task breakdown & scheduling",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 11.sp,
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                )
            }
        }
    }
}
