package com.neuroflow.app.presentation.v2.calculators

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.neuroflow.app.domain.flow.BioFlowCalculatorEngine
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BioFlowCalculatorsScreen(
    onNavigateBack: () -> Unit,
    onStartBreakTimer: ((Int) -> Unit)? = null,
    viewModel: BioFlowCalculatorsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val tabs = listOf("Capacity", "Sleep & Cutoff", "What-If", "Hydration")

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Bio & Flow Calculators", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("bio_calculators_screen")
        ) {
            PrimaryScrollableTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                edgePadding = 16.dp
            ) {
                tabs.forEachIndexed { idx, title ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = {
                            Text(
                                text = title,
                                fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("calculator_tab_$idx")
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedTab) {
                    0 -> CapacityCalculatorTab(
                        state = state,
                        onApplyBurnoutShield = { viewModel.applyBurnoutShieldToday() },
                        onShiftOverflow = { viewModel.autoShiftOverflowTasks() }
                    )
                    1 -> SleepCutoffCalculatorTab(
                        state = state,
                        onBedtimeChange = { viewModel.setPreviewBedtimeMinute(it) },
                        onCaffeineTimeChange = { viewModel.setPreviewCaffeineMinute(it) },
                        onCaffeineDoseChange = { viewModel.setPreviewCaffeineDoseMg(it) },
                        onNapChange = { viewModel.setPreviewNapMinutes(it) },
                        onSaveTargetBedtime = { viewModel.saveTargetBedtime() },
                        onConfirmEstimatedSleep = { viewModel.confirmEstimatedLastNightSleep() }
                    )
                    2 -> WhatIfCalculatorTab(
                        state = state,
                        onToggleNap = { viewModel.toggleWhatIfNap() },
                        onToggleWalk = { viewModel.toggleWhatIfWalk() },
                        onToggleCaffeinePreview = { viewModel.toggleWhatIfCaffeinePreview() },
                        onBedtimeEarlierChange = { viewModel.setWhatIfBedtimeEarlier(it) },
                        onApplyToToday = { viewModel.applyWhatIfToTodayPlan() }
                    )
                    3 -> HydrationRestCalculatorTab(
                        state = state,
                        onLogCup = { viewModel.logOneCupWater() },
                        onStartSigh = { onStartBreakTimer?.invoke(1) }
                    )
                }

                // Non-medical disclaimer footer on every calculator view
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calculator_non_medical_disclaimer")
                ) {
                    Text(
                        text = BioFlowCalculatorEngine.NON_MEDICAL_DISCLAIMER,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowPaletteV2.TextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun CapacityCalculatorTab(
    state: BioFlowCalculatorsUiState,
    onApplyBurnoutShield: () -> Unit,
    onShiftOverflow: () -> Unit
) {
    val cap = state.capacityResult ?: return
    CalculatorCard(title = "Today's Energy & Burnout Budget") {
        Text(
            text = "${cap.calibratedPlannedMinutesToday}m planned vs ${cap.usableCapacityMinutesToday}m usable capacity",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color = NeuroFlowPaletteV2.TextPrimary
        )
        LinearProgressIndicator(
            progress = { (cap.utilizationPercent / 100f).coerceIn(0f, 1f) },
            color = if (cap.overflowMinutes > 0) NeuroFlowThemeV2Colors.WarmAmber else NeuroFlowThemeV2Colors.BioMint,
            trackColor = NeuroFlowPaletteV2.SurfaceElevated,
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
        )
        Text(
            text = cap.summaryLabel,
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowPaletteV2.TextSecondary
        )
        Text(
            text = "Preset: ${state.activePreset.name} · Calibration: ${String.format("%.2f", cap.calibrationFactor)}x · Burnout Risk: ${cap.burnoutLevel.name}",
            style = MaterialTheme.typography.labelSmall,
            color = NeuroFlowPaletteV2.TextSecondary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onApplyBurnoutShield,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("calc_apply_burnout_shield_btn")
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Burnout Shield")
            }
            OutlinedButton(
                onClick = onShiftOverflow,
                enabled = cap.overflowTaskIds.isNotEmpty(),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("calc_shift_overflow_btn")
            ) {
                Text("Shift Overflow (${cap.overflowTaskIds.size})")
            }
        }
    }
}

@Composable
private fun SleepCutoffCalculatorTab(
    state: BioFlowCalculatorsUiState,
    onBedtimeChange: (Int) -> Unit,
    onCaffeineTimeChange: (Int) -> Unit,
    onCaffeineDoseChange: (Int) -> Unit,
    onNapChange: (Int) -> Unit,
    onSaveTargetBedtime: () -> Unit,
    onConfirmEstimatedSleep: () -> Unit
) {
    val res = state.sleepCutoffResult ?: return
    CalculatorCard(title = "Sleep Debt & Caffeine Cutoff") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Target: ${res.targetSleepMinutes / 60}h · Last night: ${res.lastNightSleepMinutes / 60}h ${res.lastNightSleepMinutes % 60}m",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowPaletteV2.TextPrimary,
                modifier = Modifier.weight(1f)
            )
            if (res.isEstimated) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = "Estimated",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
        Text(
            text = "7-Day Sleep Debt: ${res.sevenDayCumulativeDebtMinutes}m · Effective Safe Cutoff: ${BioFlowCalculatorEngine.formatMinute(res.effectiveCaffeineCutoffMinute)}",
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowThemeV2Colors.BioMint,
            fontWeight = FontWeight.SemiBold
        )
        if (res.isEstimated) {
            OutlinedButton(
                onClick = onConfirmEstimatedSleep,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("calc_confirm_estimated_sleep_btn")
            ) {
                Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Confirm Estimated Sleep Log")
            }
        }
    }

    CalculatorCard(title = "Interactive Bedtime & Stimulant Preview") {
        Text(
            text = "Preview Bedtime: ${BioFlowCalculatorEngine.formatMinute(state.previewBedtimeMinuteOfDay)}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = state.previewBedtimeMinuteOfDay.toFloat(),
            onValueChange = { onBedtimeChange((it / 15f).roundToInt() * 15) },
            valueRange = (19 * 60f)..(23 * 60 + 45f)
        )

        Text(
            text = "Hypothetical Caffeine Time: ${BioFlowCalculatorEngine.formatMinute(state.previewCaffeineMinuteOfDay)} (${state.previewCaffeineDoseMg}mg)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = state.previewCaffeineMinuteOfDay.toFloat(),
            onValueChange = { onCaffeineTimeChange((it / 15f).roundToInt() * 15) },
            valueRange = (6 * 60f)..(21 * 60f)
        )
        Slider(
            value = state.previewCaffeineDoseMg.toFloat(),
            onValueChange = { onCaffeineDoseChange((it / 25f).roundToInt() * 25) },
            valueRange = 0f..300f
        )

        Text(
            text = "Nap Preview: ${state.previewNapMinutes}m",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = state.previewNapMinutes.toFloat(),
            onValueChange = { onNapChange((it / 5f).roundToInt() * 5) },
            valueRange = 0f..90f
        )

        Text(
            text = "Projected at Bedtime: ~${res.projectedResidualMgAtBedtime}mg residual · Deep Sleep (SWS) impact: -${res.projectedSwsSuppressionPercent}%",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = if (res.isStimulantSafeForBedtime) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.WarmAmber
        )
        Text(
            text = res.napRecommendationLabel,
            style = MaterialTheme.typography.labelSmall,
            color = NeuroFlowPaletteV2.TextSecondary
        )

        Button(
            onClick = onSaveTargetBedtime,
            colors = ButtonDefaults.buttonColors(
                containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                contentColor = NeuroFlowThemeV2Colors.OnPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("calc_save_target_bedtime_btn")
        ) {
            Icon(Icons.Default.Bedtime, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Save as Target Bedtime")
        }
    }
}

@Composable
private fun WhatIfCalculatorTab(
    state: BioFlowCalculatorsUiState,
    onToggleNap: () -> Unit,
    onToggleWalk: () -> Unit,
    onToggleCaffeinePreview: () -> Unit,
    onBedtimeEarlierChange: (Int) -> Unit,
    onApplyToToday: () -> Unit
) {
    val res = state.whatIfResult ?: return
    CalculatorCard(title = "What-If Energy Intervention Simulator") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.whatIfNap20m,
                onClick = onToggleNap,
                label = { Text("+20m Nap") },
                modifier = Modifier.testTag("whatif_nap_chip")
            )
            FilterChip(
                selected = state.whatIfWalk,
                onClick = onToggleWalk,
                label = { Text("Walk / Sun") },
                modifier = Modifier.testTag("whatif_walk_chip")
            )
            FilterChip(
                selected = state.whatIfCaffeinePreview,
                onClick = onToggleCaffeinePreview,
                label = { Text("Caffeine Preview") },
                modifier = Modifier.testTag("whatif_caffeine_chip")
            )
        }

        Text(
            text = "Shift Bedtime Earlier: ${state.whatIfBedtimeEarlierMinutes}m",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = state.whatIfBedtimeEarlierMinutes.toFloat(),
            onValueChange = { onBedtimeEarlierChange((it / 15f).roundToInt() * 15) },
            valueRange = 0f..90f
        )

        Text(
            text = res.projectedPeakWindowNote,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = NeuroFlowThemeV2Colors.BioMint
        )
        Text(
            text = res.projectedBedtimeRiskNote,
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowPaletteV2.TextSecondary
        )

        Button(
            onClick = onApplyToToday,
            colors = ButtonDefaults.buttonColors(
                containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                contentColor = NeuroFlowThemeV2Colors.OnPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("whatif_apply_plan_btn")
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Apply to Today's Plan")
        }
    }
}

@Composable
private fun HydrationRestCalculatorTab(
    state: BioFlowCalculatorsUiState,
    onLogCup: () -> Unit,
    onStartSigh: () -> Unit
) {
    val res = state.hydrationResult ?: return
    CalculatorCard(title = "Hydration & Ultradian Rest Pacer") {
        Text(
            text = "${res.cupsLoggedToday} / ${res.targetCupsToday} cups (${res.loggedMl} / ${res.targetMl} ml)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color = NeuroFlowPaletteV2.TextPrimary
        )
        LinearProgressIndicator(
            progress = { res.progressFraction },
            color = NeuroFlowThemeV2Colors.BioMint,
            trackColor = NeuroFlowPaletteV2.SurfaceElevated,
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
        )
        Text(
            text = "Remaining: ${res.remainingCups} cups · Workout bonus: +${res.workoutBonusCups} · Caffeine offset: +${res.caffeineOffsetCups}",
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowPaletteV2.TextSecondary
        )
        Text(
            text = "Ultradian Wave: ${res.continuousFocusMinutes}m / ${res.ultradianWaveMinutes}m · Next reset in ${res.minutesUntilNextReset}m",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onLogCup,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.BioMint,
                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowThemeV2Colors.BioMint)
                ),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("calc_log_water_btn")
            ) {
                Icon(Icons.Default.LocalDrink, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("+1 Cup (250ml)", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onStartSigh,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("calc_start_sigh_btn")
            ) {
                Icon(Icons.Default.Air, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Start 60s Sigh")
            }
        }
    }
}

@Composable
private fun CalculatorCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
            )
            content()
        }
    }
}
