package com.neuroflow.app.presentation.v2.flow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.service.TaskScoreBreakdown
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskScoreBreakdownSheet(
    task: TaskEntity,
    breakdown: TaskScoreBreakdown,
    onResetMl: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalScore = breakdown.totalScore.roundToInt().coerceIn(0, 100)
    val scoreAccent = when {
        totalScore >= 80 -> NeuroFlowPaletteV2.RecoveryRose
        totalScore >= 55 -> NeuroFlowPaletteV2.PeakAmber
        else -> NeuroFlowPaletteV2.ReboundCyan
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("score_breakdown_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PRIORITY SCORE BREAKDOWN",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.9.sp
                        ),
                        color = scoreAccent
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("score_breakdown_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close score breakdown",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(1.dp, scoreAccent.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Composite Priority",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                        Text(
                            text = "Planned block · ${breakdown.bufferedDurationMinutes}m",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowPaletteV2.TextTertiary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scoreAccent.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = "$totalScore / 100",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = scoreAccent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ScoreFactorRow(
                    label = "Deadline Urgency",
                    score = breakdown.urgencyScore,
                    accent = NeuroFlowPaletteV2.RecoveryRose
                )
                ScoreFactorRow(
                    label = "Strategic Impact",
                    score = breakdown.impactScore,
                    accent = NeuroFlowPaletteV2.PeakAmber
                )
                ScoreFactorRow(
                    label = "Circadian Energy Fit",
                    score = breakdown.energyFitScore,
                    accent = NeuroFlowPaletteV2.ReboundCyan
                )
                ScoreFactorRow(
                    label = "Low-Friction Momentum",
                    score = breakdown.momentumScore,
                    accent = NeuroFlowPaletteV2.OptimalEmerald
                )
            }

            val mlDeltaRounded = breakdown.mlAdjustmentPoints.roundToInt()
            val contextBadge = breakdown.mlContextBadge?.takeIf { it.isNotBlank() }
            val hasAdjustments = breakdown.fatigueAdjustment != 0.0 ||
                breakdown.scheduleCommitmentDelta != 0.0 ||
                mlDeltaRounded != 0 ||
                contextBadge != null
            if (hasAdjustments) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (breakdown.fatigueAdjustment != 0.0) {
                        val delta = breakdown.fatigueAdjustment.roundToInt()
                        val sign = if (delta >= 0) "+" else ""
                        AdjustmentChip(
                            text = "Fatigue $sign$delta",
                            accent = if (delta < 0) NeuroFlowPaletteV2.RecoveryRose else NeuroFlowPaletteV2.OptimalEmerald
                        )
                    }
                    if (breakdown.scheduleCommitmentDelta != 0.0) {
                        val delta = breakdown.scheduleCommitmentDelta.roundToInt()
                        val sign = if (delta >= 0) "+" else ""
                        AdjustmentChip(
                            text = "Schedule $sign$delta",
                            accent = NeuroFlowPaletteV2.ReboundCyan
                        )
                    }
                    if (mlDeltaRounded != 0) {
                        val sign = if (mlDeltaRounded >= 0) "+" else ""
                        AdjustmentChip(
                            text = "ML Fit $sign$mlDeltaRounded",
                            accent = if (mlDeltaRounded >= 0) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.PeakAmber
                        )
                    }
                    if (contextBadge != null) {
                        AdjustmentChip(
                            text = contextBadge,
                            accent = NeuroFlowPaletteV2.ReboundCyan
                        )
                    }
                }
            }

            val reasonSummary = breakdown.mlReasonSummary?.takeIf { it.isNotBlank() }
            val crossSummary = breakdown.mlCrossSummary?.takeIf { it.isNotBlank() }
            if (reasonSummary != null || crossSummary != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceCard,
                    border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("score_breakdown_ml_summary")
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
                                text = "ADAPTIVE NEXT UP INSIGHT",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.6.sp
                                ),
                                color = NeuroFlowPaletteV2.ReboundCyan
                            )
                            if (reasonSummary != null) {
                                Text(
                                    text = reasonSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                            }
                            if (crossSummary != null && crossSummary != reasonSummary) {
                                Text(
                                    text = "Pattern: $crossSummary",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary,
                                    modifier = Modifier.testTag("score_breakdown_ml_cross_summary")
                                )
                            }
                        }
                        if (onResetMl != null) {
                            TextButton(
                                onClick = onResetMl,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(
                                    text = "Reset",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun ScoreFactorRow(
    label: String,
    score: Double,
    accent: Color
) {
    val clamped = score.roundToInt().coerceIn(0, 100)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = "$clamped",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontFeatureSettings = "tnum"
                ),
                color = accent
            )
        }
        LinearProgressIndicator(
            progress = { (clamped / 100f).coerceIn(0f, 1f) },
            color = accent,
            trackColor = NeuroFlowPaletteV2.SurfaceElevated,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

@Composable
private fun AdjustmentChip(
    text: String,
    accent: Color
) {
    Box(
        modifier = Modifier
            .heightIn(min = 28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = accent
        )
    }
}
