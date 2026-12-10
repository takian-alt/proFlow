package com.neuroflow.app.presentation.v2.flow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LowPriority
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.ml.SkipReason
import com.neuroflow.app.domain.ml.SkipReasonGroup
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowQuickSkipSheet(
    task: TaskEntity,
    mlSignalCount: Int,
    mlConfidencePercent: Int,
    taskFitPercent: Int? = null,
    onSelectReason: (SkipReason, Boolean) -> Unit,
    onDoorway2mStart: ((TaskEntity) -> Unit)? = null,
    onResetMl: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmReset by remember { mutableStateOf(false) }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .testTag("flow_quick_skip_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SKIP & TEACH NEXT UP",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        ),
                        color = NeuroFlowPaletteV2.ReboundCyan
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
                        .testTag("skip_sheet_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close skip feedback",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.14f),
                    border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = if (taskFitPercent != null) {
                            "$mlSignalCount signals · $taskFitPercent% task fit · $mlConfidencePercent% trained"
                        } else {
                            "$mlSignalCount signals · $mlConfidencePercent% trained"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowPaletteV2.ReboundCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                if (onResetMl != null && mlSignalCount > 0) {
                    TextButton(
                        onClick = {
                            if (confirmReset) {
                                confirmReset = false
                                onResetMl()
                            } else {
                                confirmReset = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("skip_sheet_reset_ml_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = null,
                            tint = if (confirmReset) NeuroFlowPaletteV2.RecoveryRose else NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (confirmReset) "Tap again to reset" else "Reset ML",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (confirmReset) NeuroFlowPaletteV2.RecoveryRose else NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
            }

            if (onDoorway2mStart != null) {
                Surface(
                    onClick = {
                        onDoorway2mStart(task)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("skip_sheet_overwhelmed_2m_btn")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Try a zero-pressure 2m micro-start instead",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = NeuroFlowPaletteV2.OptimalEmerald
                            )
                            Text(
                                text = "Just open the task for 2 minutes — builds momentum fast",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                    }
                }
            }

            SkipReasonGroup.entries.forEach { group ->
                val reasonsInGroup = SkipReason.entries.filter {
                    it.group == group && it != SkipReason.QUICK_SKIP
                }
                if (reasonsInGroup.isNotEmpty()) {
                    val groupAccent = when (group) {
                        SkipReasonGroup.MIND_AND_ENERGY -> NeuroFlowPaletteV2.PeakAmber
                        SkipReasonGroup.TIME_AND_PLACE -> NeuroFlowPaletteV2.ReboundCyan
                        SkipReasonGroup.PRIORITY_AND_DAY -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = group.title.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.7.sp
                            ),
                            color = groupAccent
                        )
                        reasonsInGroup.forEach { reason ->
                            SkipReasonOptionRow(
                                reason = reason,
                                accent = groupAccent,
                                icon = iconForSkipReason(reason),
                                onClick = {
                                    onSelectReason(reason, reason == SkipReason.TOO_BIG_OVERWHELMED)
                                }
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { onSelectReason(SkipReason.QUICK_SKIP, false) },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = NeuroFlowThemeV2Colors.TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("skip_reason_quick_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = SkipReason.QUICK_SKIP.label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@Composable
private fun SkipReasonOptionRow(
    reason: SkipReason,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("skip_reason_${reason.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = reason.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = reason.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun iconForSkipReason(reason: SkipReason): ImageVector = when (reason) {
    SkipReason.FEELING_LAZY -> Icons.Default.Psychology
    SkipReason.TOO_DRAINING -> Icons.Default.BatteryAlert
    SkipReason.TOO_BIG_OVERWHELMED -> Icons.Default.Psychology
    SkipReason.BEFORE_EVENING_ONLY -> Icons.Default.WbSunny
    SkipReason.EVENING_ONLY -> Icons.Default.Bedtime
    SkipReason.WRONG_TIME_OF_DAY -> Icons.Default.Schedule
    SkipReason.WRONG_CONTEXT -> Icons.Default.LocationOff
    SkipReason.LOWER_PRIORITY -> Icons.Default.LowPriority
    SkipReason.MOVE_TO_TOMORROW -> Icons.Default.Today
    SkipReason.QUICK_SKIP -> Icons.Default.SkipNext
}
