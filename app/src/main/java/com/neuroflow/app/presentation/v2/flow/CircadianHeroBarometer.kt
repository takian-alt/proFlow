package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.ShieldMoon
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.CircadianEnergySummary
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.DaytimeNapBout
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.StimulantDoseBout
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.domain.service.StimulantType
import com.neuroflow.app.domain.service.PharmacokineticStimulantCalculator
import com.neuroflow.app.presentation.v2.theme.LocalNeuroFlowColors
import com.neuroflow.app.presentation.v2.theme.NeuroFlowExtendedColors
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.phaseAccentColor
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun CircadianHeroBarometer(
    summary: CircadianEnergySummary,
    dayTimeline: List<CircadianSnapshot>,
    modifier: Modifier = Modifier,
    cognitiveBlocks: List<CognitiveBlockWindow> = emptyList(),
    naps: List<DaytimeNapBout> = emptyList(),
    isFallbackSleep: Boolean = false,
    learnedSampleCount: Double = 0.0,
    stimulantDoses: List<StimulantDoseBout> = emptyList(),
    isCrashWindow: Boolean = false,
    activePlasmaMg: Double = 0.0,
    socialJetlagLagHours: Double = 0.0,
    predictedSwsSuppressionPercent: Int = 0,
    latestSafeStimulantCutoffFormatted: String = "16:11",
    simulationState: SimulationState = SimulationState(),
    onToggleSimulationMode: (Boolean?) -> Unit = {},
    onToggleSimulatedLever: (SimulationLeverType) -> Unit = {},
    onResetSimulation: () -> Unit = {},
    onApplySimulationToPlan: () -> Unit = {},
    onClearStimulants: () -> Unit = {},
    onRemoveStimulantDose: (StimulantDoseBout) -> Unit = {},
    onLogStimulant: (StimulantType) -> Unit = {},
    onLogPhysiologicalEvent: (PhysiologicalEventType) -> Unit = {},
    onClearPhysiologicalEvents: () -> Unit = {},
    onNavigateToMEQ: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {},
    unboostedDayTimeline: List<CircadianSnapshot> = emptyList(),
    currentEnergyBoostPoints: Int = 0,
    energyBoosterRecommendations: List<com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation> = emptyList(),
    graphBoosterMarkers: List<com.neuroflow.app.domain.assistant.EnergyGraphBoosterMarker> = emptyList(),
    previewedBoosterId: String? = null,
    previewedBoosterTimeline: List<CircadianSnapshot>? = null,
    previewedBoosterSummary: String? = null,
    energyBoostDeltaBanner: com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner? = null,
    onTogglePreviewBooster: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit = {},
    onCompleteBooster: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit = {},
    onStartBoosterTimer: ((Int) -> Unit)? = null,
    onRefreshUnlockedSchedule: () -> Unit = {},
    onDismissEnergyBoostDeltaBanner: () -> Unit = {},
    physEventCooldownMinutes: Map<PhysiologicalEventType, Int> = emptyMap(),
    showInlineBoostAndBio: Boolean = true,
    showInlineSimulateControls: Boolean = true,
    initialGraphExpanded: Boolean = false,
    showCompactMetricsWithGraph: Boolean = false,
    isOvertimeActive: Boolean = false,
    onToggleOvertimeClick: (() -> Unit)? = null
) {
    val colors = LocalNeuroFlowColors.current
    val activeSnapshot = dayTimeline.minByOrNull {
        kotlin.math.abs(it.timestampMillis - System.currentTimeMillis())
    }
    val activePhase = activeSnapshot?.phase ?: summary.currentPhase
    val accent = phaseAccentColor(activePhase, colors)
    val cardShape = RoundedCornerShape(24.dp)
    var isGraphExpanded by remember(initialGraphExpanded) { mutableStateOf(initialGraphExpanded) }
    var isBioInspectorExpanded by remember { mutableStateOf(false) }
    val showExpandedGraph = (isGraphExpanded || simulationState.isActive || previewedBoosterTimeline != null) && dayTimeline.size >= 2

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(cardShape)
            .border(
                width = 1.dp,
                brush = NeuroFlowPaletteV2.specularBorderBrush(accent, alphaBoost = 0.85f),
                shape = cardShape
            ),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
                .padding(18.dp),
        ) {
            // Header: Phase Badge + Battery Score + Simulation & 24h Curve Toggles
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhaseBadge(phase = activePhase, accent = accent)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentEnergyBoostPoints > 0) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.45f)),
                                modifier = Modifier.testTag("energy_live_boost_badge")
                            ) {
                                Text(
                                    text = "+${currentEnergyBoostPoints}% Boost",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = NeuroFlowPaletteV2.OptimalEmerald,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "${summary.currentEnergyScore}% Battery",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.ExtraBold,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                if (showInlineSimulateControls || !initialGraphExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showInlineSimulateControls) {
                            Surface(
                                onClick = {
                                    val next = !simulationState.isActive
                                    onToggleSimulationMode(next)
                                    if (next) isGraphExpanded = true
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (simulationState.isActive) accent.copy(alpha = 0.18f) else NeuroFlowPaletteV2.SurfaceElevated,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (simulationState.isActive) accent else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bolt,
                                        contentDescription = null,
                                        tint = if (simulationState.isActive) accent else NeuroFlowPaletteV2.TextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (simulationState.isActive) "Simulating" else "Simulate Levers",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (simulationState.isActive) accent else NeuroFlowPaletteV2.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (!initialGraphExpanded && dayTimeline.size >= 2) {
                            Surface(
                                onClick = { isGraphExpanded = !isGraphExpanded },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isGraphExpanded) accent.copy(alpha = 0.12f) else NeuroFlowPaletteV2.SurfaceElevated,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (isGraphExpanded) accent.copy(alpha = 0.45f) else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ShowChart,
                                        contentDescription = null,
                                        tint = if (isGraphExpanded) accent else NeuroFlowPaletteV2.TextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "24h Curve",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isGraphExpanded) accent else NeuroFlowPaletteV2.TextSecondary,
                                        maxLines = 1
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Icon(
                                        imageVector = if (isGraphExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = if (isGraphExpanded) accent else NeuroFlowPaletteV2.TextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (showExpandedGraph) {
                EnhancedCircadianEnergyGraph(
                    timeline = dayTimeline,
                    currentMillis = System.currentTimeMillis(),
                    cognitiveBlocks = cognitiveBlocks,
                    naps = naps,
                    isFallbackSleep = isFallbackSleep,
                    learnedSampleCount = learnedSampleCount,
                    embeddedInHeroCard = true,
                    simulatedTimeline = previewedBoosterTimeline ?: simulationState.outcome?.simulatedTimeline,
                    showSleepPressure = true,
                    unboostedBaselineTimeline = unboostedDayTimeline.takeIf { it.size >= 2 },
                    boosterMarkers = graphBoosterMarkers,
                    previewBoostSummary = previewedBoosterSummary,
                    modifier = Modifier.fillMaxWidth()
                )

                if (simulationState.isActive && showInlineSimulateControls) {
                    SimulationTray(
                        simulationState = simulationState,
                        onToggleSimulatedLever = onToggleSimulatedLever,
                        onResetSimulation = onResetSimulation,
                        onApplySimulationToPlan = onApplySimulationToPlan,
                        accent = accent
                    )
                }
            }

            if (!showExpandedGraph || showCompactMetricsWithGraph) {
                if (showExpandedGraph) {
                    Spacer(modifier = Modifier.height(10.dp))
                }
                // Compact 3-metric strip
                val effectiveOvertime = summary.isOvertimeActive || isOvertimeActive
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val fmt = DateTimeFormatter.ofPattern("HH:mm")
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("PEAK", style = MaterialTheme.typography.labelSmall, color = NeuroFlowPaletteV2.TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text("${summary.peakStart.format(fmt)}–${summary.peakEnd.format(fmt)}", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = NeuroFlowPaletteV2.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val budgetHeader = when {
                                effectiveOvertime -> "OVERTIME"
                                summary.isStretchMode -> "STRETCH"
                                else -> "BUDGET"
                            }
                            Text(budgetHeader, style = MaterialTheme.typography.labelSmall, color = NeuroFlowPaletteV2.TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text("${summary.cognitiveBudgetMinutesRemaining}m", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = accent, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("CUTOFF", style = MaterialTheme.typography.labelSmall, color = NeuroFlowPaletteV2.TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(latestSafeStimulantCutoffFormatted.ifBlank { "--:--" }, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = NeuroFlowPaletteV2.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            PhaseGuidanceRow(
                phase = activePhase,
                cognitiveBudget = summary.cognitiveBudgetMinutesRemaining,
                peakStart = summary.peakStart,
                peakEnd = summary.peakEnd,
                dipStart = summary.dipStart,
                dipEnd = summary.dipEnd,
                colors = colors,
                isOvertimeActive = summary.isOvertimeActive || isOvertimeActive,
                isStretchMode = summary.isStretchMode
            )

            if (onToggleOvertimeClick != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val overtimeAccent = if (isOvertimeActive) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.PeakAmber
                Surface(
                    onClick = onToggleOvertimeClick,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isOvertimeActive) overtimeAccent.copy(alpha = 0.14f) else NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(
                        0.85.dp,
                        if (isOvertimeActive) overtimeAccent.copy(alpha = 0.5f) else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("energy_hub_overtime_toggle")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(overtimeAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isOvertimeActive) Icons.Default.AutoAwesome else Icons.Default.ShieldMoon,
                                contentDescription = null,
                                tint = overtimeAccent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isOvertimeActive) "Overtime Mode · Active Tonight" else "Overtime Mode",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isOvertimeActive) overtimeAccent else NeuroFlowPaletteV2.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isOvertimeActive) {
                                    "Evening slots unlocked · light-to-moderate tasks paced tonight"
                                } else {
                                    "Unlock evening focus slots anytime without waiting for wind-down"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowPaletteV2.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = isOvertimeActive,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = NeuroFlowPaletteV2.onAccentColorForTheme(overtimeAccent),
                                checkedTrackColor = overtimeAccent,
                                uncheckedThumbColor = NeuroFlowPaletteV2.TextSecondary,
                                uncheckedTrackColor = NeuroFlowPaletteV2.SurfaceCard,
                                uncheckedBorderColor = NeuroFlowPaletteV2.BorderSubtle
                            )
                        )
                    }
                }
            }

            if (isCrashWindow) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.7f))
                        )
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Crash Guard active: Stimulant wear-off in progress — protecting you from high-friction tasks.",
                            style = MaterialTheme.typography.labelSmall,
                            color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (showInlineBoostAndBio) {
                if (energyBoostDeltaBanner != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    EnergyBoostRefreshBanner(
                        banner = energyBoostDeltaBanner,
                        onRefreshSchedule = onRefreshUnlockedSchedule,
                        onDismiss = onDismissEnergyBoostDeltaBanner
                    )
                }

                if (energyBoosterRecommendations.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    EnergyBoosterCoachingStrip(
                        recommendations = energyBoosterRecommendations,
                        previewedBoosterId = previewedBoosterId,
                        onTogglePreview = { rec ->
                            isGraphExpanded = true
                            onTogglePreviewBooster(rec)
                        },
                        onComplete = { rec ->
                            isGraphExpanded = true
                            onCompleteBooster(rec)
                        },
                        onStartTimer = onStartBoosterTimer
                    )
                } else if (currentEnergyBoostPoints > 0 || graphBoosterMarkers.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("energy_booster_recovering_card"),
                        shape = RoundedCornerShape(14.dp),
                        color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.08f),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TrendingUp,
                                contentDescription = null,
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (currentEnergyBoostPoints > 0) {
                                        "Boosted & Recovering (+${currentEnergyBoostPoints}% active)"
                                    } else {
                                        "Recent Boosters Active"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowPaletteV2.OptimalEmerald
                                )
                                Text(
                                    text = "Recent boosts are already on cooldown — next actions unlock as effects taper.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.TextSecondary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    onClick = { isBioInspectorExpanded = !isBioInspectorExpanded },
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("bio_inspector_toggle")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val inspectorSummary = buildString {
                            append("Bio Log & Stimulants")
                            if (activePlasmaMg >= 1.0) {
                                append(" · ~${activePlasmaMg.roundToInt()}mg active")
                            } else if (stimulantDoses.isNotEmpty()) {
                                append(" · ${stimulantDoses.size} dose(s)")
                            } else if (graphBoosterMarkers.isNotEmpty()) {
                                append(" · ${graphBoosterMarkers.size} logged today")
                            } else {
                                append(" · Manual Log & Clear")
                            }
                        }
                        Text(
                            text = inspectorSummary,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (isBioInspectorExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isBioInspectorExpanded) "Collapse Bio Inspector" else "Expand Bio Inspector",
                            tint = NeuroFlowPaletteV2.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = isBioInspectorExpanded) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        StimulantQuickLogRow(
                            stimulantDoses = stimulantDoses,
                            isCrashWindow = isCrashWindow,
                            activePlasmaMg = activePlasmaMg,
                            predictedSwsSuppressionPercent = predictedSwsSuppressionPercent,
                            latestSafeStimulantCutoffFormatted = latestSafeStimulantCutoffFormatted,
                            onClearStimulants = onClearStimulants,
                            onRemoveStimulantDose = onRemoveStimulantDose,
                            onLogStimulant = onLogStimulant,
                            onLogPhysiologicalEvent = onLogPhysiologicalEvent,
                            onClearPhysiologicalEvents = onClearPhysiologicalEvents,
                            physEventCooldownMinutes = physEventCooldownMinutes,
                            colors = colors,
                            showCrashBanner = false
                        )
                    }
                }
            }

            if (kotlin.math.abs(socialJetlagLagHours) >= 1.0) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    onClick = onNavigateToMEQ,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize(),
                    shape = RoundedCornerShape(12.dp),
                    color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.7f))
                        )
                        Icon(
                            imageVector = Icons.Default.WbSunny,
                            contentDescription = null,
                            tint = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Weekend Drift: ${if (socialJetlagLagHours > 0) "+" else ""}${String.format(java.util.Locale.US, "%.1f", socialJetlagLagHours)}h phase shift. Tap for MEQ advice.",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (isFallbackSleep) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    onClick = onNavigateToSleepLogs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize(),
                    shape = RoundedCornerShape(12.dp),
                    color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.7f))
                        )
                        Icon(
                            imageVector = Icons.Default.Bedtime,
                            contentDescription = null,
                            tint = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.RoseCoral,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Baseline sleep estimate used. Tap to log actual sleep.",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CircadianHeroBarometer(
    rawEnergyScore: Float,
    batteryPercent: Int,
    energyZone: EnergyLevel,
    sleepPressurePoints: Int = 450,
    fatigueZone: FatigueZone = FatigueZone.RESTED,
    circadianFactor: Float = 0.85f,
    recommendedTask: TaskEntity? = null,
    onStartRecommendedTask: (String) -> Unit = {},
    onNavigateToMEQ: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {},
    dayTimeline: List<CircadianSnapshot> = emptyList(),
    cognitiveBlocks: List<CognitiveBlockWindow> = emptyList(),
    naps: List<DaytimeNapBout> = emptyList(),
    isFallbackSleep: Boolean = false,
    learnedSampleCount: Double = 0.0,
    stimulantDoses: List<StimulantDoseBout> = emptyList(),
    isCrashWindow: Boolean = false,
    activePlasmaMg: Double = 0.0,
    socialJetlagLagHours: Double = 0.0,
    predictedSwsSuppressionPercent: Int = 0,
    latestSafeStimulantCutoffFormatted: String = "16:11",
    simulationState: SimulationState = SimulationState(),
    onToggleSimulationMode: (Boolean?) -> Unit = {},
    onToggleSimulatedLever: (SimulationLeverType) -> Unit = {},
    onResetSimulation: () -> Unit = {},
    onApplySimulationToPlan: () -> Unit = {},
    onClearStimulants: () -> Unit = {},
    onRemoveStimulantDose: (StimulantDoseBout) -> Unit = {},
    onLogStimulant: (StimulantType) -> Unit = {},
    onLogPhysiologicalEvent: (PhysiologicalEventType) -> Unit = {},
    onClearPhysiologicalEvents: () -> Unit = {},
    summary: CircadianEnergySummary? = null,
    unboostedDayTimeline: List<CircadianSnapshot> = emptyList(),
    currentEnergyBoostPoints: Int = 0,
    energyBoosterRecommendations: List<com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation> = emptyList(),
    graphBoosterMarkers: List<com.neuroflow.app.domain.assistant.EnergyGraphBoosterMarker> = emptyList(),
    previewedBoosterId: String? = null,
    previewedBoosterTimeline: List<CircadianSnapshot>? = null,
    previewedBoosterSummary: String? = null,
    energyBoostDeltaBanner: com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner? = null,
    onTogglePreviewBooster: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit = {},
    onCompleteBooster: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit = {},
    onStartBoosterTimer: ((Int) -> Unit)? = null,
    onRefreshUnlockedSchedule: () -> Unit = {},
    onDismissEnergyBoostDeltaBanner: () -> Unit = {},
    physEventCooldownMinutes: Map<PhysiologicalEventType, Int> = emptyMap(),
    showInlineBoostAndBio: Boolean = true,
    showInlineSimulateControls: Boolean = true,
    initialGraphExpanded: Boolean = false,
    showCompactMetricsWithGraph: Boolean = false,
    isOvertimeActive: Boolean = false,
    onToggleOvertimeClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val phase = when {
        batteryPercent >= 70 -> EnergyPhase.PEAK
        batteryPercent >= 45 -> EnergyPhase.REBOUND
        batteryPercent >= 30 -> EnergyPhase.DIP
        batteryPercent >= 15 -> EnergyPhase.WIND_DOWN
        else -> EnergyPhase.TROUGH
    }

    val effectiveSummary = summary ?: remember(batteryPercent, phase, sleepPressurePoints) {
        CircadianEnergySummary(
            currentEnergyScore = batteryPercent,
            currentPhase = phase,
            phaseConfidence = 0.9f,
            peakStart = LocalTime.of(9, 30),
            peakEnd = LocalTime.of(12, 30),
            dipStart = LocalTime.of(13, 30),
            dipEnd = LocalTime.of(15, 30),
            windDownStart = LocalTime.of(21, 30),
            sleepPressureNormalized = (sleepPressurePoints / 1000f).coerceIn(0f, 1f),
            cognitiveBudgetMinutesRemaining = (batteryPercent * 3).coerceIn(30, 360),
            calibrationQuality = 0.85f
        )
    }

    val effectiveTimeline = remember(dayTimeline, batteryPercent) {
        if (dayTimeline.isNotEmpty()) {
            dayTimeline
        } else {
            val baseTime = System.currentTimeMillis() - (12 * 3600_000L)
            List(25) { i ->
                val frac = i / 24f
                val cWave = 0.5f - 0.35f * cos(frac * 2 * Math.PI).toFloat() + 0.15f * sin(frac * 4 * Math.PI).toFloat()
                val score = (cWave * 100f).roundToInt().coerceIn(10, 95)
                val itemPhase = when {
                    score >= 70 -> EnergyPhase.PEAK
                    score >= 45 -> EnergyPhase.REBOUND
                    score >= 30 -> EnergyPhase.DIP
                    score >= 15 -> EnergyPhase.WIND_DOWN
                    else -> EnergyPhase.TROUGH
                }
                CircadianSnapshot(
                    timestampMillis = baseTime + (i * 3600_000L),
                    usableEnergy = score,
                    homeostaticPressureS = 0.4,
                    circadianAlertnessC = cWave.toDouble(),
                    focusDepletionPenalty = 0.0,
                    phase = itemPhase,
                    sleepInertiaPenalty = 0.0
                )
            }
        }
    }

    CircadianHeroBarometer(
        summary = effectiveSummary,
        dayTimeline = effectiveTimeline,
        modifier = modifier,
        cognitiveBlocks = cognitiveBlocks,
        naps = naps,
        isFallbackSleep = isFallbackSleep,
        learnedSampleCount = learnedSampleCount,
        stimulantDoses = stimulantDoses,
        isCrashWindow = isCrashWindow,
        activePlasmaMg = activePlasmaMg,
        socialJetlagLagHours = socialJetlagLagHours,
        predictedSwsSuppressionPercent = predictedSwsSuppressionPercent,
        latestSafeStimulantCutoffFormatted = latestSafeStimulantCutoffFormatted,
        simulationState = simulationState,
        onToggleSimulationMode = onToggleSimulationMode,
        onToggleSimulatedLever = onToggleSimulatedLever,
        onResetSimulation = onResetSimulation,
        onApplySimulationToPlan = onApplySimulationToPlan,
        onClearStimulants = onClearStimulants,
        onRemoveStimulantDose = onRemoveStimulantDose,
        onLogStimulant = onLogStimulant,
        onLogPhysiologicalEvent = onLogPhysiologicalEvent,
        onClearPhysiologicalEvents = onClearPhysiologicalEvents,
        onNavigateToMEQ = onNavigateToMEQ,
        onNavigateToSleepLogs = onNavigateToSleepLogs,
        unboostedDayTimeline = unboostedDayTimeline,
        currentEnergyBoostPoints = currentEnergyBoostPoints,
        energyBoosterRecommendations = energyBoosterRecommendations,
        graphBoosterMarkers = graphBoosterMarkers,
        previewedBoosterId = previewedBoosterId,
        previewedBoosterTimeline = previewedBoosterTimeline,
        previewedBoosterSummary = previewedBoosterSummary,
        energyBoostDeltaBanner = energyBoostDeltaBanner,
        onTogglePreviewBooster = onTogglePreviewBooster,
        onCompleteBooster = onCompleteBooster,
        onStartBoosterTimer = onStartBoosterTimer,
        onRefreshUnlockedSchedule = onRefreshUnlockedSchedule,
        onDismissEnergyBoostDeltaBanner = onDismissEnergyBoostDeltaBanner,
        physEventCooldownMinutes = physEventCooldownMinutes,
        showInlineBoostAndBio = showInlineBoostAndBio,
        showInlineSimulateControls = showInlineSimulateControls,
        initialGraphExpanded = initialGraphExpanded,
        showCompactMetricsWithGraph = showCompactMetricsWithGraph,
        isOvertimeActive = isOvertimeActive,
        onToggleOvertimeClick = onToggleOvertimeClick
    )
}

@Composable
fun PhaseBadge(phase: EnergyPhase, accent: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accent, CircleShape)
            )
            Text(
                text = PhaseBadgeText(phase),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                letterSpacing = 0.6.sp
            )
        }
    }
}

@Composable
fun PhaseGuidanceRow(
    phase: EnergyPhase,
    cognitiveBudget: Int,
    peakStart: LocalTime,
    peakEnd: LocalTime,
    dipStart: LocalTime,
    dipEnd: LocalTime,
    colors: NeuroFlowExtendedColors,
    isOvertimeActive: Boolean = false,
    isStretchMode: Boolean = false
) {
    val guidance = if (isOvertimeActive) {
        "Overtime Mode active — light-to-moderate tasks unlocked for tonight. Hydrate and pace yourself."
    } else {
        PhaseRecommendation(phase, peakStart, peakEnd, dipStart, dipEnd)
    }
    val accent = if (isOvertimeActive) NeuroFlowPaletteV2.PeakAmber else phaseAccentColor(phase, colors)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NeuroFlowPaletteV2.SurfaceElevated.copy(alpha = 0.7f))
            .border(1.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (phase) {
                    EnergyPhase.SURGE -> Icons.Default.Bolt
                    EnergyPhase.PEAK -> Icons.Default.Bolt
                    EnergyPhase.MORNING_RAMP -> Icons.Default.WbSunny
                    EnergyPhase.REBOUND -> Icons.Default.TrendingUp
                    EnergyPhase.DIP -> Icons.Default.LocalCafe
                    EnergyPhase.WIND_DOWN -> Icons.Default.Bedtime
                    EnergyPhase.TROUGH -> Icons.Default.NightlightRound
                    EnergyPhase.RECOVERY -> Icons.Default.Spa
                    EnergyPhase.RECOVERY_NEEDED -> Icons.Default.SelfImprovement
                    EnergyPhase.INERTIA -> Icons.Default.Schedule
                    EnergyPhase.CRASH -> Icons.Default.WarningAmber
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = guidance,
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowPaletteV2.TextSecondary,
            modifier = Modifier.weight(1f),
            lineHeight = 17.sp,
        )
        Surface(
            color = accent.copy(alpha = 0.14f),
            shape = RoundedCornerShape(8.dp)
        ) {
            val pillLabel = when {
                isOvertimeActive -> "${cognitiveBudget}m OT"
                isStretchMode -> "${cognitiveBudget}m stretch"
                else -> "${cognitiveBudget}m left"
            }
            Text(
                text = pillLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

fun PhaseBadgeText(phase: EnergyPhase): String = when (phase) {
    EnergyPhase.SURGE -> "HYPERFOCUS SURGE"
    EnergyPhase.PEAK -> "PEAK COGNITIVE"
    EnergyPhase.MORNING_RAMP -> "MORNING RAMP"
    EnergyPhase.REBOUND -> "ENERGY REBOUND"
    EnergyPhase.DIP -> "CIRCADIAN DIP"
    EnergyPhase.WIND_DOWN -> "WIND-DOWN"
    EnergyPhase.TROUGH -> "CIRCADIAN NADIR"
    EnergyPhase.RECOVERY -> "ACTIVE RECOVERY"
    EnergyPhase.RECOVERY_NEEDED -> "RECOVERY NEEDED"
    EnergyPhase.INERTIA -> "SLEEP INERTIA"
    EnergyPhase.CRASH -> "ENERGY CRASH"
}

fun PhaseRecommendation(
    phase: EnergyPhase,
    peakStart: LocalTime,
    peakEnd: LocalTime,
    dipStart: LocalTime,
    dipEnd: LocalTime,
): String {
    val fmt = DateTimeFormatter.ofPattern("HH:mm")
    return when (phase) {
        EnergyPhase.SURGE -> "Peak stimulant / flow state active. Ideal window for high-friction, critical goals."
        EnergyPhase.PEAK -> "Tackle highest-leverage deep work. Peak window active until ${peakEnd.format(fmt)}."
        EnergyPhase.MORNING_RAMP -> "Ascending morning vigilance. Great window for structured focus and planning."
        EnergyPhase.REBOUND -> "Secondary alertness wave. Ideal for collaborative execution."
        EnergyPhase.DIP -> "Midday lull (${dipStart.format(fmt)}–${dipEnd.format(fmt)}). Switch to light admin or rest."
        EnergyPhase.INERTIA -> "Waking grogginess active. Clear brain fog with hydration and natural light."
        EnergyPhase.CRASH -> "Metabolic drop or stimulant crash. Recharge with hydration or a 15-min power nap."
        EnergyPhase.RECOVERY -> "Active restoration in progress. Recharging cognitive energy."
        EnergyPhase.RECOVERY_NEEDED -> "Synaptic fatigue detected. Take a 15m NSDR or walk before resuming."
        EnergyPhase.WIND_DOWN -> "Evening wind-down window. Great for light wrap-up, or turn on Overtime if you have an urgent deadline."
        EnergyPhase.TROUGH -> "Late-night low alertness. Keep sessions short if working on something urgent, and protect your sleep."
    }
}

@Composable
fun ActiveDoseHistoryDialog(
    stimulantDoses: List<StimulantDoseBout>,
    onDismiss: () -> Unit,
    onRemoveDose: (StimulantDoseBout) -> Unit,
    zoneId: ZoneId = ZoneId.systemDefault()
) {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Active Stimulant Doses",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowPaletteV2.TextPrimary
            )
        },
        text = {
            if (stimulantDoses.isEmpty()) {
                Text(
                    text = "No active doses recorded in the last 24h.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuroFlowPaletteV2.TextSecondary
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Tap ✕ to remove any accidentally logged dose:",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                    stimulantDoses.sortedByDescending { it.timestampMillis }.forEach { dose ->
                        val timeStr = java.time.Instant.ofEpochMilli(dose.timestampMillis)
                            .atZone(zoneId)
                            .format(timeFormatter)
                        val doseIcon = when (dose.type) {
                            StimulantType.CAFFEINE -> Icons.Default.LocalCafe
                            StimulantType.GREEN_TEA_L_THEANINE -> Icons.Default.Spa
                            StimulantType.PRESCRIPTION_STIMULANT_IR, StimulantType.PRESCRIPTION_STIMULANT_XR -> Icons.Default.Medication
                            else -> Icons.Default.Bolt
                        }
                        val typeName = when (dose.type) {
                            StimulantType.CAFFEINE -> "Caffeine"
                            StimulantType.GREEN_TEA_L_THEANINE -> "Green Tea"
                            StimulantType.PRESCRIPTION_STIMULANT_IR -> "Meds IR"
                            StimulantType.PRESCRIPTION_STIMULANT_XR -> "Meds XR"
                            else -> dose.type.name
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = doseIcon,
                                        contentDescription = null,
                                        tint = NeuroFlowPaletteV2.OptimalEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f, fill = false)) {
                                        Text(
                                            text = "$typeName (~${dose.doseMg.roundToInt()}mg)",
                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = NeuroFlowPaletteV2.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Logged at $timeStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeuroFlowPaletteV2.TextSecondary
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                IconButton(
                                    onClick = { onRemoveDose(dose) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove dose",
                                        tint = NeuroFlowPaletteV2.RecoveryRose,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = NeuroFlowPaletteV2.OptimalEmerald, fontWeight = FontWeight.Bold)
            }
        },
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        shape = RoundedCornerShape(20.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StimulantQuickLogRow(
    stimulantDoses: List<StimulantDoseBout>,
    isCrashWindow: Boolean,
    activePlasmaMg: Double = 0.0,
    predictedSwsSuppressionPercent: Int = 0,
    latestSafeStimulantCutoffFormatted: String = "16:11",
    simulationState: SimulationState = SimulationState(),
    onToggleSimulationMode: (Boolean?) -> Unit = {},
    onToggleSimulatedLever: (SimulationLeverType) -> Unit = {},
    onResetSimulation: () -> Unit = {},
    onApplySimulationToPlan: () -> Unit = {},
    onClearStimulants: () -> Unit = {},
    onRemoveStimulantDose: (StimulantDoseBout) -> Unit = {},
    onLogStimulant: (StimulantType) -> Unit,
    onLogPhysiologicalEvent: ((PhysiologicalEventType) -> Unit)? = null,
    onClearPhysiologicalEvents: (() -> Unit)? = null,
    physEventCooldownMinutes: Map<PhysiologicalEventType, Int> = emptyMap(),
    colors: NeuroFlowExtendedColors,
    modifier: Modifier = Modifier,
    showCrashBanner: Boolean = true
) {
    var showDoseHistoryDialog by remember { mutableStateOf(false) }

    if (showDoseHistoryDialog) {
        ActiveDoseHistoryDialog(
            stimulantDoses = stimulantDoses,
            onDismiss = { showDoseHistoryDialog = false },
            onRemoveDose = { dose ->
                onRemoveStimulantDose(dose)
            }
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isCrashWindow && showCrashBanner) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.08f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(24.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.7f))
                    )
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Crash Guard active: Stimulant wear-off in progress — protecting you from high-friction tasks.",
                        style = MaterialTheme.typography.labelSmall,
                        color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Active Plasma Status, SWS Suppression & Safe Cutoff Bar
        if (activePlasmaMg > 0.05 || stimulantDoses.isNotEmpty() || latestSafeStimulantCutoffFormatted.isNotBlank()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Status & Risk Badges
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (activePlasmaMg > 0.05 || stimulantDoses.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(NeuroFlowPaletteV2.OptimalEmerald, CircleShape)
                                )
                                Text(
                                    text = if (activePlasmaMg >= 1.0) "~${activePlasmaMg.roundToInt()}mg active" else "<1mg active",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowPaletteV2.TextSecondary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Safe Stimulant Cutoff Pill
                    if (latestSafeStimulantCutoffFormatted.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = NeuroFlowPaletteV2.TextSecondary,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "Cutoff: $latestSafeStimulantCutoffFormatted",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowPaletteV2.TextSecondary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Bedtime SWS Suppression Risk
                    if (predictedSwsSuppressionPercent > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bedtime,
                                    contentDescription = null,
                                    tint = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "SWS -$predictedSwsSuppressionPercent%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors.WarmAmber,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
                Text(
                    text = com.neuroflow.app.domain.flow.BioFlowCalculatorEngine.NON_MEDICAL_DISCLAIMER,
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowPaletteV2.TextSecondary,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                )

                // Dose Management Actions
                if (activePlasmaMg > 0.05 || stimulantDoses.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (stimulantDoses.isNotEmpty()) {
                            Surface(
                                onClick = { showDoseHistoryDialog = true },
                                shape = RoundedCornerShape(8.dp),
                                color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.45f)),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ListAlt,
                                        contentDescription = null,
                                        tint = NeuroFlowPaletteV2.OptimalEmerald,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "Doses (${stimulantDoses.size})",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = NeuroFlowPaletteV2.OptimalEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = onClearStimulants,
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CleaningServices,
                                    contentDescription = null,
                                    tint = NeuroFlowPaletteV2.TextSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        // Horizontally scrollable quick-log chips (prevents screen overflow)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Quick Log:",
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowPaletteV2.TextSecondary,
                fontWeight = FontWeight.SemiBold
            )

            // + Coffee (100mg)
            Surface(
                onClick = { onLogStimulant(StimulantType.CAFFEINE) },
                shape = RoundedCornerShape(50),
                color = NeuroFlowPaletteV2.SurfaceElevated,
                border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.LocalCafe, contentDescription = null, tint = NeuroFlowPaletteV2.PeakAmber, modifier = Modifier.size(13.dp))
                    Text(
                        text = "+ Coffee (100mg)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = NeuroFlowPaletteV2.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // + Green Tea (50mg)
            Surface(
                onClick = { onLogStimulant(StimulantType.GREEN_TEA_L_THEANINE) },
                shape = RoundedCornerShape(50),
                color = NeuroFlowPaletteV2.SurfaceElevated,
                border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Spa, contentDescription = null, tint = NeuroFlowPaletteV2.OptimalEmerald, modifier = Modifier.size(13.dp))
                    Text(
                        text = "+ Green Tea (50mg)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = NeuroFlowPaletteV2.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // + Meds IR (10mg)
            Surface(
                onClick = { onLogStimulant(StimulantType.PRESCRIPTION_STIMULANT_IR) },
                shape = RoundedCornerShape(50),
                color = NeuroFlowPaletteV2.SurfaceElevated,
                border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Medication, contentDescription = null, tint = NeuroFlowPaletteV2.ReboundCyan, modifier = Modifier.size(13.dp))
                    Text(
                        text = "+ Meds IR (10mg)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = NeuroFlowPaletteV2.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // + Meds XR (20mg)
            Surface(
                onClick = { onLogStimulant(StimulantType.PRESCRIPTION_STIMULANT_XR) },
                shape = RoundedCornerShape(50),
                color = NeuroFlowPaletteV2.SurfaceElevated,
                border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Medication, contentDescription = null, tint = NeuroFlowPaletteV2.DipIndigo, modifier = Modifier.size(13.dp))
                    Text(
                        text = "+ Meds XR (20mg)",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = NeuroFlowPaletteV2.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Quick Dose History Chip
            if (stimulantDoses.isNotEmpty()) {
                Surface(
                    onClick = { showDoseHistoryDialog = true },
                    shape = RoundedCornerShape(50),
                    color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.4f)),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.ListAlt, contentDescription = null, tint = NeuroFlowPaletteV2.OptimalEmerald, modifier = Modifier.size(13.dp))
                        Text(
                            text = "Doses (${stimulantDoses.size})",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowPaletteV2.OptimalEmerald,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Quick Clear Doses Chip
            if (stimulantDoses.isNotEmpty() || activePlasmaMg > 0.05) {
                Surface(
                    onClick = onClearStimulants,
                    shape = RoundedCornerShape(50),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, tint = NeuroFlowPaletteV2.TextSecondary, modifier = Modifier.size(13.dp))
                        Text(
                            text = "Clear Doses",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (onLogPhysiologicalEvent != null) {
                BioQuickLogChip(
                    readyLabel = "+ Water",
                    cooldownPrefix = "Water",
                    icon = Icons.Default.WaterDrop,
                    iconTint = NeuroFlowPaletteV2.ReboundCyan,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.HYDRATION] ?: 0,
                    testTag = "bio_quick_log_water",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.HYDRATION) }
                )
                BioQuickLogChip(
                    readyLabel = "+ Snack",
                    cooldownPrefix = "Snack",
                    icon = Icons.Default.Restaurant,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.SNACK] ?: 0,
                    testTag = "bio_quick_log_snack",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.SNACK) }
                )
                BioQuickLogChip(
                    readyLabel = "+ Walk",
                    cooldownPrefix = "Walk",
                    icon = Icons.Default.DirectionsWalk,
                    iconTint = NeuroFlowPaletteV2.PeakAmber,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.SUNLIGHT_WALK] ?: 0,
                    testTag = "bio_quick_log_walk",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.SUNLIGHT_WALK) }
                )
                BioQuickLogChip(
                    readyLabel = "+ 10m Rest",
                    cooldownPrefix = "Rest",
                    icon = Icons.Default.SelfImprovement,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.REST_BREAK] ?: 0,
                    testTag = "bio_quick_log_rest",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.REST_BREAK) }
                )
                BioQuickLogChip(
                    readyLabel = "+ Meal Dip",
                    cooldownPrefix = "Meal",
                    icon = Icons.Default.Restaurant,
                    iconTint = NeuroFlowPaletteV2.PeakAmber,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.MEAL] ?: 0,
                    testTag = "bio_quick_log_meal",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.MEAL) }
                )
                BioQuickLogChip(
                    readyLabel = "+ Workout",
                    cooldownPrefix = "Workout",
                    icon = Icons.Default.DirectionsRun,
                    iconTint = NeuroFlowPaletteV2.ReboundCyan,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.WORKOUT] ?: 0,
                    testTag = "bio_quick_log_workout",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.WORKOUT) }
                )
                BioQuickLogChip(
                    readyLabel = "+ 20m Nap",
                    cooldownPrefix = "Nap",
                    icon = Icons.Default.Bedtime,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = physEventCooldownMinutes[PhysiologicalEventType.NAP] ?: 0,
                    testTag = "bio_quick_log_nap",
                    onClick = { onLogPhysiologicalEvent(PhysiologicalEventType.NAP) }
                )

                if (onClearPhysiologicalEvents != null) {
                    Surface(
                        onClick = onClearPhysiologicalEvents,
                        shape = RoundedCornerShape(50),
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, tint = NeuroFlowPaletteV2.TextSecondary, modifier = Modifier.size(13.dp))
                            Text(
                                text = "Clear Bio",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowPaletteV2.TextSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BioQuickLogChip(
    readyLabel: String,
    cooldownPrefix: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    cooldownMinutes: Int,
    testTag: String,
    onClick: () -> Unit
) {
    val isCoolingDown = cooldownMinutes > 0
    val labelText = if (isCoolingDown) {
        val wait = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.formatCooldownCompact(cooldownMinutes)
        "✓ $cooldownPrefix ($wait)"
    } else {
        readyLabel
    }
    Surface(
        onClick = onClick,
        enabled = !isCoolingDown,
        shape = RoundedCornerShape(50),
        color = if (isCoolingDown) {
            NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.08f)
        } else {
            NeuroFlowPaletteV2.SurfaceElevated
        },
        border = BorderStroke(
            1.dp,
            if (isCoolingDown) {
                NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.28f)
            } else {
                NeuroFlowPaletteV2.BorderSubtle
            }
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isCoolingDown) NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.7f) else iconTint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = if (isCoolingDown) NeuroFlowPaletteV2.TextSecondary else NeuroFlowPaletteV2.TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun SimulationTray(
    simulationState: SimulationState,
    onToggleSimulatedLever: (SimulationLeverType) -> Unit,
    onResetSimulation: () -> Unit,
    onApplySimulationToPlan: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .background(
                color = NeuroFlowPaletteV2.SurfaceElevated.copy(alpha = 0.6f),
                shape = RoundedCornerShape(14.dp)
            )
            .border(
                1.dp,
                accent.copy(alpha = 0.25f),
                RoundedCornerShape(14.dp)
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "BIO-SIMULATOR LEVERS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    letterSpacing = 0.6.sp
                )
            }
            if (simulationState.outcome != null) {
                Text(
                    text = "+${simulationState.outcome.netEnergyDeltaPercent}% Avg Lift",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.ExtraBold,
                    color = NeuroFlowPaletteV2.OptimalEmerald
                )
            }
        }

        // Horizontal scrollable levers row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val isNapActive = simulationState.simulatedNaps.isNotEmpty()
            val isCaffeineActive = simulationState.simulatedStimulants.isNotEmpty()
            val isWalkActive = simulationState.simulatedImpulses.isNotEmpty()
            val isBedtimeActive = simulationState.simulatedBedtimeDeltaMinutes > 0

            SimulationLeverChip(
                label = "+20m Nap",
                icon = Icons.Default.Bedtime,
                isSelected = isNapActive,
                accent = accent,
                onClick = { onToggleSimulatedLever(SimulationLeverType.NAP) }
            )
            SimulationLeverChip(
                label = "+100mg Caffeine",
                icon = Icons.Default.LocalCafe,
                isSelected = isCaffeineActive,
                accent = accent,
                onClick = { onToggleSimulatedLever(SimulationLeverType.CAFFEINE) }
            )
            SimulationLeverChip(
                label = "+30m Walk",
                icon = Icons.Default.DirectionsWalk,
                isSelected = isWalkActive,
                accent = accent,
                onClick = { onToggleSimulatedLever(SimulationLeverType.WALK) }
            )
            SimulationLeverChip(
                label = "Bedtime -45m",
                icon = Icons.Default.NightlightRound,
                isSelected = isBedtimeActive,
                accent = accent,
                onClick = { onToggleSimulatedLever(SimulationLeverType.BEDTIME) }
            )
        }

        if (simulationState.outcome != null) {
            val outcome = simulationState.outcome
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(0.5.dp, NeuroFlowPaletteV2.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = outcome.summaryInsight,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextPrimary,
                        fontSize = 12.sp
                    )
                    if (outcome.netFocusMinutesSaved > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lightbulb,
                                contentDescription = null,
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Saved ~${outcome.netFocusMinutesSaved}m of cognitive focus capacity.",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = NeuroFlowPaletteV2.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onResetSimulation,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall, color = NeuroFlowPaletteV2.TextTertiary)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = onApplySimulationToPlan,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(accent)
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Apply to Plan", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SimulationLeverChip(
    label: String,
    isSelected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.minimumInteractiveComponentSize(),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) accent.copy(alpha = 0.2f) else NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(
            1.dp,
            if (isSelected) accent else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.6f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) accent else NeuroFlowPaletteV2.TextSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) accent else NeuroFlowPaletteV2.TextSecondary
            )
        }
    }
}

@Composable
private fun EnergyBoostRefreshBanner(
    banner: com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner,
    onRefreshSchedule: () -> Unit,
    onDismiss: () -> Unit
) {
    val emerald = NeuroFlowPaletteV2.OptimalEmerald
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("energy_boost_refresh_banner"),
        shape = RoundedCornerShape(14.dp),
        color = emerald.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, emerald.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${banner.boosterEmoji} ${banner.boosterTitle} logged (+${banner.deltaPoints}%)",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = emerald
                    )
                    Text(
                        text = "Energy ${banner.previousEnergyPercent}% → ${banner.newEnergyPercent}%. Flow task updated — refresh unlocked schedule?",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("energy_boost_banner_dismiss_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss energy boost banner",
                        tint = NeuroFlowPaletteV2.TextTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(
                    onClick = onRefreshSchedule,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = emerald.copy(alpha = 0.22f),
                        contentColor = emerald
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("energy_boost_refresh_schedule_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.TrendingUp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Refresh Plan",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun EnergyBoosterCoachingStrip(
    recommendations: List<com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation>,
    previewedBoosterId: String?,
    onTogglePreview: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit,
    onComplete: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit,
    onStartTimer: ((Int) -> Unit)?
) {
    val emerald = NeuroFlowPaletteV2.OptimalEmerald
    val cyan = phaseAccentColor(EnergyPhase.SURGE)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("energy_booster_strip"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.TrendingUp,
                    contentDescription = null,
                    tint = emerald,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "BOOST YOUR ENERGY",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = emerald,
                    letterSpacing = 0.7.sp
                )
            }
            Text(
                text = "Preview or log done",
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowPaletteV2.TextTertiary,
                fontSize = 11.sp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            recommendations.forEach { rec ->
                val isPreviewing = previewedBoosterId == rec.id
                Surface(
                    modifier = Modifier
                        .width(228.dp)
                        .testTag("energy_booster_card_${rec.type.name.lowercase()}"),
                    shape = RoundedCornerShape(16.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(
                        width = if (isPreviewing) 1.25.dp else 0.75.dp,
                        color = if (isPreviewing) cyan else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.65f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(text = rec.emoji, fontSize = 17.sp)
                                Text(
                                    text = rec.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = emerald.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = rec.boostBadgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = emerald,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Text(
                            text = rec.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 15.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onTogglePreview(rec) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isPreviewing) cyan else NeuroFlowPaletteV2.BorderSubtle
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("booster_preview_${rec.type.name.lowercase()}")
                            ) {
                                Text(
                                    text = if (isPreviewing) "Hide" else "Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPreviewing) cyan else NeuroFlowPaletteV2.TextSecondary,
                                    maxLines = 1
                                )
                            }

                            if (rec.supportsTimer && onStartTimer != null) {
                                FilledTonalIconButton(
                                    onClick = { onStartTimer(rec.durationMinutes) },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = emerald.copy(alpha = 0.14f),
                                        contentColor = emerald
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("booster_timer_${rec.type.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = "Start ${rec.durationMinutes}m timer",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Button(
                                onClick = { onComplete(rec) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = emerald,
                                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(emerald)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("booster_done_${rec.type.name.lowercase()}")
                            ) {
                                Text(
                                    text = "Done ✓",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


