package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.domain.flow.CoachingAction
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors

/**
 * Compact 2-line Rhythm & Daily Wave Front-Door Card (replaces SlimCircadianEnergyPill).
 *
 * Line 1: Active Rhythm Preset selector pill (with Auto-Custom badge) + live clickable Energy/Wave pill + Calculator Hub icon.
 * Line 2: Single collapsible shared action slot for the highest-priority verified CoachingAction.
 */
@Composable
fun RhythmDailyWaveCard(
    activePreset: FlowPresetEntity,
    isPresetCustomized: Boolean,
    phase: EnergyPhase,
    accent: Color,
    batteryPercent: Int,
    boostPoints: Int,
    highlightBadge: String?,
    cognitiveBudgetMinutes: Int,
    isCrashWindow: Boolean,
    topCoachingAction: CoachingAction?,
    onOpenPresetSwitcher: () -> Unit,
    onOpenEnergySheet: () -> Unit,
    onOpenCalculators: () -> Unit,
    onExecuteCoachingAction: (CoachingAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val phaseLabel = when (phase) {
        EnergyPhase.PEAK -> "Peak"
        EnergyPhase.SURGE -> "Surge"
        EnergyPhase.MORNING_RAMP -> "Warming Up"
        EnergyPhase.REBOUND -> "Rebound"
        EnergyPhase.DIP -> "Dip"
        EnergyPhase.TROUGH -> "Trough"
        EnergyPhase.RECOVERY -> "Recovery"
        EnergyPhase.RECOVERY_NEEDED -> "Rest Needed"
        EnergyPhase.INERTIA -> "Waking Up"
        EnergyPhase.CRASH -> "Crash"
        EnergyPhase.WIND_DOWN -> "Wind Down"
    }
    val statusColor = if (isCrashWindow) NeuroFlowThemeV2Colors.WarmAmber else accent

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("rhythm_daily_wave_card"),
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.specularBorderBrush(statusColor, 0.7f)),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Line 1: Preset selector + Live Wave/Energy pill + Calculators button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    onClick = onOpenPresetSwitcher,
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .weight(1.15f)
                        .heightIn(min = 48.dp)
                        .testTag("rhythm_preset_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(15.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = activePreset.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isPresetCustomized) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = "Custom",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = NeuroFlowThemeV2Colors.WarmAmber,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "${activePreset.ultradianWaveMinutes}m wave · ${activePreset.recoveryBreakMinutes}m break",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowPaletteV2.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Switch Rhythm Preset",
                            tint = NeuroFlowPaletteV2.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Surface(
                    onClick = onOpenEnergySheet,
                    shape = RoundedCornerShape(12.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.75.dp, statusColor.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(0.95f)
                        .heightIn(min = 48.dp)
                        .testTag("daily_wave_energy_pill")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(statusColor, CircleShape)
                            )
                            Text(
                                text = "$batteryPercent% $phaseLabel",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.ExtraBold,
                                color = NeuroFlowPaletteV2.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val subMeta = when {
                            boostPoints > 0 -> "+${boostPoints}% boosted"
                            !highlightBadge.isNullOrBlank() -> highlightBadge
                            else -> "${cognitiveBudgetMinutes}m budget"
                        }
                        Text(
                            text = subMeta,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = statusColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                    modifier = Modifier.size(48.dp)
                ) {
                    IconButton(
                        onClick = onOpenCalculators,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("open_calculators_shortcut")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Calculate,
                            contentDescription = "Open Bio & Flow Calculators",
                            tint = NeuroFlowThemeV2Colors.BioMint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Line 2: Single shared collapsible coaching action slot
            AnimatedVisibility(visible = topCoachingAction != null) {
                topCoachingAction?.let { action ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider(
                            color = NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.45f),
                            thickness = 0.75.dp
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = action.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = action.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { onExecuteCoachingAction(action) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("wave_card_coaching_cta")
                            ) {
                                Text(
                                    text = action.ctaLabel,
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
