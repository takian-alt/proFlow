package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner
import com.neuroflow.app.domain.assistant.EnergyBoosterEngine
import com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation
import com.neuroflow.app.domain.assistant.EnergyBoosterType
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.data.local.PhysiologicalEventLog
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.StimulantDoseBout
import com.neuroflow.app.domain.service.StimulantType
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.phaseAccentColor
import androidx.compose.ui.graphics.Brush
import kotlin.math.roundToInt

enum class FlowQuickSheet {
    NONE,
    ENERGY,
    BOOST,
    BIO_LOG,
    SIMULATE
}

@Composable
fun FlowBioQuickActionStrip(
    boostPoints: Int,
    boosterRecommendationsCount: Int,
    activePlasmaMg: Double,
    activeBioEventsCount: Int,
    simulationState: SimulationState,
    onOpenBoost: () -> Unit,
    onOpenBioLog: () -> Unit,
    onOpenSimulate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeSimulationLeverCount = remember(simulationState) {
        var count = 0
        if (simulationState.simulatedNaps.isNotEmpty()) count++
        if (simulationState.simulatedStimulants.isNotEmpty()) count++
        if (simulationState.simulatedImpulses.isNotEmpty()) count++
        if (simulationState.simulatedBedtimeDeltaMinutes > 0) count++
        count
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("flow_bio_quick_action_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickBioActionPill(
            label = "Boost",
            icon = Icons.AutoMirrored.Filled.TrendingUp,
            accent = NeuroFlowPaletteV2.OptimalEmerald,
            badgeText = when {
                boostPoints > 0 -> "+${boostPoints}%"
                boosterRecommendationsCount > 0 -> "$boosterRecommendationsCount"
                else -> null
            },
            isHighlighted = boostPoints > 0,
            onClick = onOpenBoost,
            testTag = "flow_quick_boost_pill",
            modifier = Modifier.weight(1f)
        )

        QuickBioActionPill(
            label = "Bio Log",
            icon = Icons.Default.WaterDrop,
            accent = NeuroFlowPaletteV2.ReboundCyan,
            badgeText = when {
                activePlasmaMg >= 1.0 -> "${activePlasmaMg.roundToInt()}mg"
                activeBioEventsCount > 0 -> "$activeBioEventsCount"
                else -> null
            },
            isHighlighted = activePlasmaMg > 0.05 || activeBioEventsCount > 0,
            onClick = onOpenBioLog,
            testTag = "flow_quick_biolog_pill",
            modifier = Modifier.weight(1f)
        )

        QuickBioActionPill(
            label = "Simulate",
            icon = Icons.Default.Bolt,
            accent = NeuroFlowPaletteV2.PeakAmber,
            badgeText = when {
                simulationState.outcome != null -> {
                    val delta = simulationState.outcome.netEnergyDeltaPercent
                    if (delta >= 0) "+${delta}%" else "${delta}%"
                }
                activeSimulationLeverCount > 0 -> "$activeSimulationLeverCount"
                else -> null
            },
            isHighlighted = simulationState.isActive && activeSimulationLeverCount > 0,
            onClick = onOpenSimulate,
            testTag = "flow_quick_simulate_pill",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickBioActionPill(
    label: String,
    icon: ImageVector,
    accent: Color,
    badgeText: String?,
    isHighlighted: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isHighlighted) {
            accent.copy(alpha = 0.14f)
        } else {
            NeuroFlowPaletteV2.SurfaceCard
        },
        border = BorderStroke(
            width = if (isHighlighted) 1.dp else 0.75.dp,
            color = if (isHighlighted) {
                accent.copy(alpha = 0.55f)
            } else {
                NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.8f)
            }
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!badgeText.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(5.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = accent,
                        fontSize = 10.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoostEnergyPopupContent(
    batteryPercent: Int,
    boostPoints: Int,
    recommendations: List<EnergyBoosterRecommendation>,
    previewedBoosterId: String?,
    previewedBoosterSummary: String?,
    energyBoostDeltaBanner: EnergyBoostDeltaBanner?,
    onTogglePreview: (EnergyBoosterRecommendation) -> Unit,
    onComplete: (EnergyBoosterRecommendation) -> Unit,
    onStartTimer: ((Int) -> Unit)?,
    onRefreshUnlockedSchedule: () -> Unit,
    onDismissDeltaBanner: () -> Unit,
    onOpenEnergyCurve: () -> Unit,
    onOpenBioLog: () -> Unit,
    onClose: () -> Unit,
    contextSignals: List<String> = emptyList(),
    onSkip: ((EnergyBoosterRecommendation) -> Unit)? = null
) {
    val emerald = NeuroFlowPaletteV2.OptimalEmerald
    val cyan = NeuroFlowPaletteV2.ReboundCyan
    val amber = NeuroFlowPaletteV2.PeakAmber

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("flow_boost_bottom_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PopupSheetHeader(
            title = "Boost Your Energy",
            icon = Icons.AutoMirrored.Filled.TrendingUp,
            accent = emerald,
            statusPillText = if (boostPoints > 0) "$batteryPercent% (+${boostPoints}%)" else "$batteryPercent%",
            closeContentDescription = "Close Boost Your Energy",
            onClose = onClose
        )

        if (contextSignals.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("booster_context_signals_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                contextSignals.forEach { signal ->
                    val dotColor = when {
                        signal.contains("bedtime", ignoreCase = true) -> phaseAccentColor(EnergyPhase.INERTIA)
                        signal.contains("crash", ignoreCase = true) || signal.contains("debt", ignoreCase = true) -> amber
                        signal.contains("deep work", ignoreCase = true) -> cyan
                        else -> emerald
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = NeuroFlowPaletteV2.SurfaceCard,
                        border = BorderStroke(0.75.dp, dotColor.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = signal,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = NeuroFlowPaletteV2.TextSecondary
                            )
                        }
                    }
                }
            }
        }

        if (energyBoostDeltaBanner != null) {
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
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${energyBoostDeltaBanner.boosterEmoji} ${energyBoostDeltaBanner.boosterTitle} logged (+${energyBoostDeltaBanner.deltaPoints}%)",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.ExtraBold,
                                color = emerald
                            )
                            Text(
                                text = "Energy ${energyBoostDeltaBanner.previousEnergyPercent}% → ${energyBoostDeltaBanner.newEnergyPercent}%. Refresh unlocked schedule?",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowPaletteV2.TextSecondary
                            )
                        }
                        IconButton(
                            onClick = onDismissDeltaBanner,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("energy_boost_banner_dismiss_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss boost banner",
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
                            onClick = onRefreshUnlockedSchedule,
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
                                imageVector = Icons.AutoMirrored.Filled.TrendingUp,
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

        if (!previewedBoosterSummary.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = cyan.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, cyan.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = previewedBoosterSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onOpenEnergyCurve,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = "24h Curve",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = cyan
                        )
                    }
                }
            }
        }

        if (recommendations.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SelfImprovement,
                        contentDescription = null,
                        tint = emerald,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "All quick boosters are on cooldown",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Your recent actions are already boosting your curve. You can still log manual events in Bio Log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                    FilledTonalButton(
                        onClick = onOpenBioLog,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Open Bio Log", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            val hero = recommendations.first()
            val alternatives = recommendations.drop(1)

            // Best-Now Hero Pick
            AnimatedContent(
                targetState = hero,
                transitionSpec = {
                    (fadeIn() + slideInVertically { it / 6 }) togetherWith
                        (fadeOut() + slideOutVertically { -it / 6 })
                },
                label = "booster_hero_transition"
            ) { currentHero ->
                val isPreviewing = previewedBoosterId == currentHero.id
                val isWindDown = currentHero.type == EnergyBoosterType.SLEEP_WIND_DOWN
                val heroAccent = if (isWindDown) phaseAccentColor(EnergyPhase.INERTIA) else emerald

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("booster_hero_card"),
                    shape = RoundedCornerShape(18.dp),
                    color = NeuroFlowPaletteV2.SurfaceCard,
                    border = BorderStroke(
                        width = if (isPreviewing) 1.5.dp else 1.25.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                (if (isPreviewing) cyan else heroAccent).copy(alpha = 0.7f),
                                NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f)
                            )
                        )
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("energy_booster_card_${currentHero.type.name.lowercase()}")
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = heroAccent.copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = "BEST NOW",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp,
                                        color = heroAccent,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.35f)
                                ) {
                                    Text(
                                        text = "${currentHero.durationMinutes}m",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = NeuroFlowPaletteV2.TextSecondary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = heroAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = currentHero.boostBadgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = heroAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(text = currentHero.emoji, fontSize = 24.sp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentHero.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (currentHero.whyNowTag.isNotBlank()) {
                                    Text(
                                        text = currentHero.whyNowTag,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isWindDown) NeuroFlowThemeV2Colors.ElectricIndigoGlow else cyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (onSkip != null && !isWindDown) {
                                TextButton(
                                    onClick = { onSkip(currentHero) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("booster_skip_${currentHero.type.name.lowercase()}")
                                ) {
                                    Text(
                                        text = "Not now",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeuroFlowPaletteV2.TextTertiary
                                    )
                                }
                            }
                        }

                        Text(
                            text = currentHero.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            lineHeight = 18.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onTogglePreview(currentHero) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isPreviewing) cyan else NeuroFlowPaletteV2.BorderSubtle
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("booster_preview_${currentHero.type.name.lowercase()}")
                            ) {
                                Text(
                                    text = if (isPreviewing) "Hide Curve" else "Preview",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPreviewing) cyan else NeuroFlowPaletteV2.TextSecondary,
                                    maxLines = 1
                                )
                            }

                            if (currentHero.supportsTimer && onStartTimer != null) {
                                FilledTonalIconButton(
                                    onClick = {
                                        onStartTimer(currentHero.durationMinutes)
                                        onClose()
                                    },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = heroAccent.copy(alpha = 0.16f),
                                        contentColor = heroAccent
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("booster_timer_${currentHero.type.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = "Start ${currentHero.durationMinutes} minute timer",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Button(
                                onClick = { onComplete(currentHero) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = heroAccent,
                                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(heroAccent)
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .heightIn(min = 48.dp)
                                    .testTag("booster_done_${currentHero.type.name.lowercase()}")
                            ) {
                                Text(
                                    text = "Done ✓",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Quick Alternatives Section
            if (alternatives.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("booster_alternatives_section"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "QUICK ALTERNATIVES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp,
                        color = NeuroFlowPaletteV2.TextTertiary,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                    )

                    alternatives.forEach { rec ->
                        val isPreviewing = previewedBoosterId == rec.id
                        val isWindDown = rec.type == EnergyBoosterType.SLEEP_WIND_DOWN
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("energy_booster_card_${rec.type.name.lowercase()}"),
                            shape = RoundedCornerShape(14.dp),
                            color = NeuroFlowPaletteV2.SurfaceCard,
                            border = BorderStroke(
                                width = if (isPreviewing) 1.25.dp else 0.75.dp,
                                color = if (isPreviewing) cyan else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.65f)
                            )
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
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(text = rec.emoji, fontSize = 18.sp)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${rec.title} · ${rec.durationMinutes}m",
                                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                                fontWeight = FontWeight.Bold,
                                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitle = rec.whyNowTag.ifBlank { rec.reason }
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = NeuroFlowPaletteV2.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = emerald.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = rec.boostBadgeLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.Bold,
                                            color = emerald,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                }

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
                                            onClick = {
                                                onStartTimer(rec.durationMinutes)
                                                onClose()
                                            },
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
                                                contentDescription = "Start ${rec.durationMinutes} minute timer",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    if (onSkip != null && !isWindDown) {
                                        IconButton(
                                            onClick = { onSkip(rec) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("booster_skip_${rec.type.name.lowercase()}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Not now for ${rec.title}",
                                                tint = NeuroFlowPaletteV2.TextTertiary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    FilledTonalButton(
                                        onClick = { onComplete(rec) },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = emerald.copy(alpha = 0.2f),
                                            contentColor = emerald
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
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
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BioLogPopupContent(
    stimulantDoses: List<StimulantDoseBout>,
    isCrashWindow: Boolean,
    activePlasmaMg: Double,
    predictedSwsSuppressionPercent: Int,
    latestSafeStimulantCutoffFormatted: String,
    cognitiveBlocks: List<CognitiveBlockWindow>,
    physEventCooldownMinutes: Map<PhysiologicalEventType, Int>,
    nowMillis: Long,
    onLogStimulant: (StimulantType) -> Unit,
    onRemoveStimulantDose: (StimulantDoseBout) -> Unit,
    onClearStimulants: () -> Unit,
    onLogPhysiologicalEvent: (PhysiologicalEventType) -> Unit,
    onClearPhysiologicalEvents: () -> Unit,
    onClose: () -> Unit,
    todayPhysiologicalLogs: List<PhysiologicalEventLog> = emptyList(),
    onLogStimulantAtTime: ((StimulantType, Long) -> Unit)? = null,
    onUpdateStimulantDoseTime: ((StimulantDoseBout, Long) -> Unit)? = null,
    onLogPhysiologicalEventAtTime: ((PhysiologicalEventType, Long) -> Unit)? = null,
    onUpdatePhysiologicalEventTime: ((PhysiologicalEventLog, Long) -> Unit)? = null,
    onRemovePhysiologicalEvent: ((PhysiologicalEventLog) -> Unit)? = null
) {
    val zoneId = remember { ZoneId.systemDefault() }
    var showDoseHistoryDialog by remember { mutableStateOf(false) }

    // Time selector state: 0 = Now, 1 = 15m ago, 2 = 30m ago, 3 = 1h ago, -1 = Exact picked time
    var selectedTimePresetIndex by remember { mutableIntStateOf(0) }
    var customLogTimestampMillis by remember { mutableLongStateOf(nowMillis) }
    var showLogTimePicker by remember { mutableStateOf(false) }
    var logTimeValidationError by remember { mutableStateOf<String?>(null) }

    // Individual log item timestamp editing state
    var editingPhysLog by remember { mutableStateOf<PhysiologicalEventLog?>(null) }
    var editingStimDose by remember { mutableStateOf<StimulantDoseBout?>(null) }

    val timePresetOptions = remember {
        listOf(
            "Now" to 0L,
            "15m ago" to 15 * 60_000L,
            "30m ago" to 30 * 60_000L,
            "1h ago" to 60 * 60_000L
        )
    }

    fun resolveSelectedLogTimestamp(): Long {
        val freshNow = System.currentTimeMillis()
        val preset = timePresetOptions.getOrNull(selectedTimePresetIndex)
        return if (preset != null) {
            (freshNow - preset.second).coerceAtMost(freshNow)
        } else {
            customLogTimestampMillis.coerceAtMost(freshNow)
        }
    }

    fun dispatchStimulantLog(type: StimulantType) {
        if (selectedTimePresetIndex == 0 || onLogStimulantAtTime == null) {
            onLogStimulant(type)
        } else {
            onLogStimulantAtTime(type, resolveSelectedLogTimestamp())
        }
    }

    fun dispatchPhysLog(type: PhysiologicalEventType) {
        if (selectedTimePresetIndex == 0 || onLogPhysiologicalEventAtTime == null) {
            onLogPhysiologicalEvent(type)
        } else {
            onLogPhysiologicalEventAtTime(type, resolveSelectedLogTimestamp())
        }
    }

    if (showDoseHistoryDialog) {
        ActiveDoseHistoryDialog(
            stimulantDoses = stimulantDoses,
            onDismiss = { showDoseHistoryDialog = false },
            onRemoveDose = onRemoveStimulantDose
        )
    }

    // M3 TimePicker for choosing custom log time for new entries
    if (showLogTimePicker) {
        val seedZdt = Instant.ofEpochMilli(
            if (selectedTimePresetIndex == -1) customLogTimestampMillis else System.currentTimeMillis()
        ).atZone(zoneId)
        val pickerState = rememberTimePickerState(
            initialHour = seedZdt.hour,
            initialMinute = seedZdt.minute
        )
        AlertDialog(
            onDismissRequest = { showLogTimePicker = false },
            title = {
                Text(
                    text = "When did this happen?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val freshNow = System.currentTimeMillis()
                        val todayDate = Instant.ofEpochMilli(freshNow).atZone(zoneId).toLocalDate()
                        val pickedMs = todayDate
                            .atTime(LocalTime.of(pickerState.hour, pickerState.minute))
                            .atZone(zoneId)
                            .toInstant()
                            .toEpochMilli()
                        showLogTimePicker = false
                        if (pickedMs > freshNow + 60_000L) {
                            logTimeValidationError = "Pick a time earlier today — future events can't be logged yet."
                        } else {
                            customLogTimestampMillis = pickedMs
                            selectedTimePresetIndex = -1
                            logTimeValidationError = null
                        }
                    }
                ) {
                    Text("Use Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // M3 TimePicker for editing an existing physiological log's timestamp
    editingPhysLog?.let { targetLog ->
        val seedZdt = Instant.ofEpochMilli(targetLog.timestampMillis).atZone(zoneId)
        val pickerState = rememberTimePickerState(
            initialHour = seedZdt.hour,
            initialMinute = seedZdt.minute
        )
        AlertDialog(
            onDismissRequest = { editingPhysLog = null },
            title = {
                Text(
                    text = "Edit ${physEventDisplayLabel(targetLog.type)} Time",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val freshNow = System.currentTimeMillis()
                        val logDate = Instant.ofEpochMilli(targetLog.timestampMillis).atZone(zoneId).toLocalDate()
                        val updatedMs = logDate
                            .atTime(LocalTime.of(pickerState.hour, pickerState.minute))
                            .atZone(zoneId)
                            .toInstant()
                            .toEpochMilli()
                            .coerceAtMost(freshNow)
                        onUpdatePhysiologicalEventTime?.invoke(targetLog, updatedMs)
                        editingPhysLog = null
                    }
                ) {
                    Text("Save Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPhysLog = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // M3 TimePicker for editing an existing stimulant dose timestamp
    editingStimDose?.let { targetDose ->
        val seedZdt = Instant.ofEpochMilli(targetDose.timestampMillis).atZone(zoneId)
        val pickerState = rememberTimePickerState(
            initialHour = seedZdt.hour,
            initialMinute = seedZdt.minute
        )
        AlertDialog(
            onDismissRequest = { editingStimDose = null },
            title = {
                Text(
                    text = "Edit Dose Time",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = pickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val freshNow = System.currentTimeMillis()
                        val doseDate = Instant.ofEpochMilli(targetDose.timestampMillis).atZone(zoneId).toLocalDate()
                        val updatedMs = doseDate
                            .atTime(LocalTime.of(pickerState.hour, pickerState.minute))
                            .atZone(zoneId)
                            .toInstant()
                            .toEpochMilli()
                            .coerceAtMost(freshNow)
                        onUpdateStimulantDoseTime?.invoke(targetDose, updatedMs)
                        editingStimDose = null
                    }
                ) {
                    Text("Save Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingStimDose = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("flow_biolog_bottom_sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PopupSheetHeader(
            title = "Bio Log & Stimulants",
            icon = Icons.Default.WaterDrop,
            accent = NeuroFlowPaletteV2.ReboundCyan,
            statusPillText = if (activePlasmaMg >= 1.0) "${activePlasmaMg.roundToInt()}mg active" else null,
            closeContentDescription = "Close Bio Log and Stimulants",
            onClose = onClose
        )

        if (isCrashWindow) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.1f),
                border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Crash Guard active: stimulant wear-off in progress — protecting you from high-friction work.",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.WarmAmber,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Active status strip & dose controls
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (latestSafeStimulantCutoffFormatted.isNotBlank()) {
                BioStatusBadge(
                    icon = Icons.Default.Schedule,
                    text = "Safe cutoff: $latestSafeStimulantCutoffFormatted",
                    tint = NeuroFlowPaletteV2.TextSecondary
                )
            }
            if (predictedSwsSuppressionPercent > 0) {
                BioStatusBadge(
                    icon = Icons.Default.Bedtime,
                    text = "Deep sleep -$predictedSwsSuppressionPercent%",
                    tint = NeuroFlowThemeV2Colors.WarmAmber
                )
            }
            if (stimulantDoses.isNotEmpty()) {
                Surface(
                    onClick = { showDoseHistoryDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("biolog_dose_history_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ListAlt,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Doses (${stimulantDoses.size})",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowPaletteV2.OptimalEmerald,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Log Time Selector strip (Now, presets, or Exact clock time)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("biolog_time_selector_card"),
            shape = RoundedCornerShape(14.dp),
            color = NeuroFlowPaletteV2.SurfaceCard,
            border = BorderStroke(
                width = 1.dp,
                color = if (selectedTimePresetIndex == -1) {
                    NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.55f)
                } else {
                    NeuroFlowPaletteV2.BorderSubtle
                }
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val activeTimeLabel = if (selectedTimePresetIndex == 0) {
                    "Logging at: Now"
                } else {
                    "Logging at: ${SmartAssistantCodecs.formatTimestampShort(resolveSelectedLogTimestamp(), zoneId)}"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "EVENT TIME",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowPaletteV2.TextSecondary,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = activeTimeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowPaletteV2.ReboundCyan
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    timePresetOptions.forEachIndexed { idx, (label, _) ->
                        val isSelected = selectedTimePresetIndex == idx
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedTimePresetIndex = idx
                                logTimeValidationError = null
                            },
                            label = {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("biolog_time_preset_$idx")
                        )
                    }
                    val isExactSelected = selectedTimePresetIndex == -1
                    OutlinedButton(
                        onClick = { showLogTimePicker = true },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isExactSelected) NeuroFlowPaletteV2.ReboundCyan else NeuroFlowPaletteV2.BorderSubtle
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isExactSelected) NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.16f) else Color.Transparent,
                            contentColor = if (isExactSelected) NeuroFlowPaletteV2.ReboundCyan else NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("biolog_pick_exact_time_btn")
                    ) {
                        Icon(Icons.Default.AccessTime, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isExactSelected) {
                                SmartAssistantCodecs.formatTimestampShort(customLogTimestampMillis, zoneId)
                            } else {
                                "Pick time"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                logTimeValidationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.RoseCoral,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        ActiveBiophysicalImpulseStrip(
            cognitiveBlocks = cognitiveBlocks,
            activePlasmaMg = activePlasmaMg,
            nowMillis = nowMillis
        )

        // Stimulants section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "STIMULANTS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = NeuroFlowPaletteV2.TextSecondary,
                    letterSpacing = 0.8.sp
                )
                if (stimulantDoses.isNotEmpty() || activePlasmaMg > 0.05) {
                    TextButton(
                        onClick = onClearStimulants,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("biolog_clear_stimulants_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CleaningServices,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Clear Doses",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PopupActionChip(
                    label = "+ Coffee (100mg)",
                    icon = Icons.Default.LocalCafe,
                    iconTint = NeuroFlowPaletteV2.PeakAmber,
                    testTag = "biolog_stim_coffee",
                    onClick = { dispatchStimulantLog(StimulantType.CAFFEINE) }
                )
                PopupActionChip(
                    label = "+ Green Tea (50mg)",
                    icon = Icons.Default.Spa,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    testTag = "biolog_stim_greentea",
                    onClick = { dispatchStimulantLog(StimulantType.GREEN_TEA_L_THEANINE) }
                )
                PopupActionChip(
                    label = "+ Meds IR (10mg)",
                    icon = Icons.Default.Medication,
                    iconTint = NeuroFlowPaletteV2.ReboundCyan,
                    testTag = "biolog_stim_meds_ir",
                    onClick = { dispatchStimulantLog(StimulantType.PRESCRIPTION_STIMULANT_IR) }
                )
                PopupActionChip(
                    label = "+ Meds XR (20mg)",
                    icon = Icons.Default.Medication,
                    iconTint = NeuroFlowPaletteV2.DipIndigo,
                    testTag = "biolog_stim_meds_xr",
                    onClick = { dispatchStimulantLog(StimulantType.PRESCRIPTION_STIMULANT_XR) }
                )
            }
        }

        HorizontalDivider(color = NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))

        // Body & Recovery Events section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BODY & RECOVERY",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = NeuroFlowPaletteV2.TextSecondary,
                    letterSpacing = 0.8.sp
                )
                TextButton(
                    onClick = onClearPhysiologicalEvents,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("biolog_clear_bio_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.CleaningServices,
                        contentDescription = null,
                        tint = NeuroFlowPaletteV2.TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Clear Bio",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
            }

            val ignoreCooldownForCustomTime = selectedTimePresetIndex != 0
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PopupCooldownBioChip(
                    readyLabel = "+ Water",
                    cooldownPrefix = "Water",
                    icon = Icons.Default.WaterDrop,
                    iconTint = NeuroFlowPaletteV2.ReboundCyan,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.HYDRATION] ?: 0),
                    testTag = "bio_quick_log_water",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.HYDRATION) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ Snack",
                    cooldownPrefix = "Snack",
                    icon = Icons.Default.Restaurant,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.SNACK] ?: 0),
                    testTag = "bio_quick_log_snack",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.SNACK) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ Walk",
                    cooldownPrefix = "Walk",
                    icon = Icons.AutoMirrored.Filled.DirectionsWalk,
                    iconTint = NeuroFlowPaletteV2.PeakAmber,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.SUNLIGHT_WALK] ?: 0),
                    testTag = "bio_quick_log_walk",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.SUNLIGHT_WALK) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ 10m Rest",
                    cooldownPrefix = "Rest",
                    icon = Icons.Default.SelfImprovement,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.REST_BREAK] ?: 0),
                    testTag = "bio_quick_log_rest",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.REST_BREAK) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ Meal",
                    cooldownPrefix = "Meal",
                    icon = Icons.Default.Restaurant,
                    iconTint = NeuroFlowPaletteV2.PeakAmber,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.MEAL] ?: 0),
                    testTag = "bio_quick_log_meal",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.MEAL) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ Workout",
                    cooldownPrefix = "Workout",
                    icon = Icons.AutoMirrored.Filled.DirectionsRun,
                    iconTint = NeuroFlowPaletteV2.ReboundCyan,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.WORKOUT] ?: 0),
                    testTag = "bio_quick_log_workout",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.WORKOUT) }
                )
                PopupCooldownBioChip(
                    readyLabel = "+ 20m Nap",
                    cooldownPrefix = "Nap",
                    icon = Icons.Default.Bedtime,
                    iconTint = NeuroFlowPaletteV2.OptimalEmerald,
                    cooldownMinutes = if (ignoreCooldownForCustomTime) 0 else (physEventCooldownMinutes[PhysiologicalEventType.NAP] ?: 0),
                    testTag = "bio_quick_log_nap",
                    onClick = { dispatchPhysLog(PhysiologicalEventType.NAP) }
                )
            }
        }

        // Today's Logged Bio Events & Doses (individual Edit Time + Delete)
        if (todayPhysiologicalLogs.isNotEmpty() || stimulantDoses.isNotEmpty()) {
            HorizontalDivider(color = NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("biolog_today_history_section"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "TODAY'S LOGGED EVENTS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = NeuroFlowPaletteV2.TextSecondary,
                    letterSpacing = 0.8.sp
                )

                todayPhysiologicalLogs.take(10).forEach { log ->
                    val slotTag = log.sourceCheckInType
                        ?.lowercase()
                        ?.replace('_', ' ')
                        ?.replaceFirstChar { it.uppercase() }
                    val title = if (slotTag != null && log.type == PhysiologicalEventType.MEAL) {
                        slotTag
                    } else {
                        physEventDisplayLabel(log.type)
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("biolog_history_row_${log.type.name.lowercase()}_${log.timestampMillis}"),
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.SurfaceCard,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.7f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(text = physEventEmoji(log.type), fontSize = 16.sp)
                                Column {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    Text(
                                        text = SmartAssistantCodecs.formatTimestampShort(log.timestampMillis, zoneId),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = NeuroFlowPaletteV2.ReboundCyan,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (onUpdatePhysiologicalEventTime != null) {
                                    IconButton(
                                        onClick = { editingPhysLog = log },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("biolog_edit_${log.type.name.lowercase()}_${log.timestampMillis}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit $title time",
                                            tint = NeuroFlowPaletteV2.TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                if (onRemovePhysiologicalEvent != null) {
                                    IconButton(
                                        onClick = { onRemovePhysiologicalEvent(log) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("biolog_delete_${log.type.name.lowercase()}_${log.timestampMillis}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Delete $title log",
                                            tint = NeuroFlowThemeV2Colors.RoseCoral,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                stimulantDoses.sortedByDescending { it.timestampMillis }.take(6).forEach { dose ->
                    val doseTitle = when (dose.type) {
                        StimulantType.CAFFEINE -> "Coffee (${dose.doseMg.roundToInt()}mg)"
                        StimulantType.GREEN_TEA_L_THEANINE -> "Green Tea (${dose.doseMg.roundToInt()}mg)"
                        StimulantType.PRESCRIPTION_STIMULANT_IR -> "Meds IR (${dose.doseMg.roundToInt()}mg)"
                        StimulantType.PRESCRIPTION_STIMULANT_XR -> "Meds XR (${dose.doseMg.roundToInt()}mg)"
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.SurfaceCard,
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.7f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = if (dose.type == StimulantType.GREEN_TEA_L_THEANINE) "🍵" else "☕",
                                    fontSize = 16.sp
                                )
                                Column {
                                    Text(
                                        text = doseTitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    Text(
                                        text = SmartAssistantCodecs.formatTimestampShort(dose.timestampMillis, zoneId),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = NeuroFlowPaletteV2.PeakAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (onUpdateStimulantDoseTime != null) {
                                    IconButton(
                                        onClick = { editingStimDose = dose },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Edit $doseTitle time",
                                            tint = NeuroFlowPaletteV2.TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRemoveStimulantDose(dose) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete $doseTitle log",
                                        tint = NeuroFlowThemeV2Colors.RoseCoral,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun physEventDisplayLabel(type: PhysiologicalEventType): String = when (type) {
    PhysiologicalEventType.MEAL -> "Meal"
    PhysiologicalEventType.SNACK -> "Balanced Snack"
    PhysiologicalEventType.WORKOUT -> "Workout"
    PhysiologicalEventType.NAP -> "Power Nap"
    PhysiologicalEventType.HYDRATION -> "Hydration"
    PhysiologicalEventType.SUNLIGHT_WALK -> "Sunlight Walk"
    PhysiologicalEventType.REST_BREAK -> "Rest Break"
    PhysiologicalEventType.WIND_DOWN -> "Sleep Wind-Down"
}

private fun physEventEmoji(type: PhysiologicalEventType): String = when (type) {
    PhysiologicalEventType.MEAL -> "🍽️"
    PhysiologicalEventType.SNACK -> "🥜"
    PhysiologicalEventType.WORKOUT -> "🏃"
    PhysiologicalEventType.NAP -> "💤"
    PhysiologicalEventType.HYDRATION -> "💧"
    PhysiologicalEventType.SUNLIGHT_WALK -> "☀️"
    PhysiologicalEventType.REST_BREAK -> "🌿"
    PhysiologicalEventType.WIND_DOWN -> "🌙"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SimulateLeversPopupContent(
    batteryPercent: Int,
    currentPhase: EnergyPhase,
    simulationState: SimulationState,
    onToggleSimulatedLever: (SimulationLeverType) -> Unit,
    onResetSimulation: () -> Unit,
    onApplySimulationToPlan: () -> Unit,
    onOpenEnergyCurve: () -> Unit,
    onClose: () -> Unit
) {
    val accent = NeuroFlowPaletteV2.PeakAmber
    val outcome = simulationState.outcome
    val isNapActive = simulationState.simulatedNaps.isNotEmpty()
    val isCaffeineActive = simulationState.simulatedStimulants.isNotEmpty()
    val isWalkActive = simulationState.simulatedImpulses.isNotEmpty()
    val isBedtimeActive = simulationState.simulatedBedtimeDeltaMinutes > 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("flow_simulate_bottom_sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PopupSheetHeader(
            title = "Simulate Energy Levers",
            icon = Icons.Default.Bolt,
            accent = accent,
            statusPillText = "$batteryPercent% now",
            closeContentDescription = "Close Simulate Energy Levers",
            onClose = onClose
        )

        // Compact energy delta summary card (no heavy 24h curve inside this focused popup)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("simulate_delta_summary_card"),
            shape = RoundedCornerShape(16.dp),
            color = NeuroFlowPaletteV2.SurfaceCard,
            border = BorderStroke(
                width = 1.dp,
                color = if (outcome != null) {
                    NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.45f)
                } else {
                    NeuroFlowPaletteV2.BorderSubtle
                }
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (outcome != null) {
                    val deltaSign = if (outcome.netEnergyDeltaPercent >= 0) "+" else ""
                    val deltaColor = if (outcome.netEnergyDeltaPercent >= 0) {
                        NeuroFlowPaletteV2.OptimalEmerald
                    } else {
                        NeuroFlowThemeV2Colors.WarmAmber
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${deltaSign}${outcome.netEnergyDeltaPercent}% Avg Lift",
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Black,
                            color = deltaColor
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = deltaColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = PhaseBadgeText(currentPhase),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = deltaColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Text(
                        text = outcome.summaryInsight,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        lineHeight = 18.sp
                    )

                    if (outcome.netFocusMinutesSaved > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lightbulb,
                                contentDescription = null,
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Saved ~${outcome.netFocusMinutesSaved}m of cognitive focus capacity.",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = NeuroFlowPaletteV2.TextSecondary
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Text(
                            text = "What-If Energy Preview",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    Text(
                        text = "Toggle any combination of levers below to see projected energy lift and focus capacity before committing to your day.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // Lever toggles
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "INTERVENTION LEVERS",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold,
                color = NeuroFlowPaletteV2.TextSecondary,
                letterSpacing = 0.8.sp
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                    icon = Icons.AutoMirrored.Filled.DirectionsWalk,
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
        }

        // Footer actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onOpenEnergyCurve,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("simulate_view_curve_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ShowChart,
                    contentDescription = null,
                    tint = NeuroFlowPaletteV2.TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "24h Curve",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeuroFlowPaletteV2.TextSecondary
                )
            }

            if (outcome != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onResetSimulation,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("simulate_reset_btn")
                    ) {
                        Text(
                            text = "Reset",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeuroFlowPaletteV2.TextTertiary
                        )
                    }
                    Button(
                        onClick = {
                            onApplySimulationToPlan()
                            onClose()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(accent)
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("simulate_apply_btn")
                    ) {
                        Text(
                            text = "Apply to Plan",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PopupSheetHeader(
    title: String,
    icon: ImageVector,
    accent: Color,
    statusPillText: String?,
    closeContentDescription: String,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!statusPillText.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = statusPillText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = closeContentDescription,
                tint = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
    }
}

@Composable
private fun BioStatusBadge(
    icon: ImageVector,
    text: String,
    tint: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = tint,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun PopupActionChip(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = NeuroFlowThemeV2Colors.TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun PopupCooldownBioChip(
    readyLabel: String,
    cooldownPrefix: String,
    icon: ImageVector,
    iconTint: Color,
    cooldownMinutes: Int,
    testTag: String,
    onClick: () -> Unit
) {
    val isCoolingDown = cooldownMinutes > 0
    val labelText = if (isCoolingDown) {
        val wait = EnergyBoosterEngine.formatCooldownCompact(cooldownMinutes)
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
            NeuroFlowPaletteV2.SurfaceCard
        },
        border = BorderStroke(
            1.dp,
            if (isCoolingDown) {
                NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.3f)
            } else {
                NeuroFlowPaletteV2.BorderSubtle
            }
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isCoolingDown) NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.7f) else iconTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = if (isCoolingDown) NeuroFlowPaletteV2.TextSecondary else NeuroFlowThemeV2Colors.TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
