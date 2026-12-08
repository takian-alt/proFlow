package com.neuroflow.app.presentation.v2.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShieldMoon
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WarningAmber
import java.util.Locale
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.engine.FreshStartEngine
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.scheduler.DueSlot
import com.neuroflow.app.domain.scheduler.SlotPhase
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.remember
import com.neuroflow.app.domain.assistant.ActiveBreakTimerState
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.model.StepByStepPlanStep
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.CognitiveBlockCategory
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.FatigueWarningLevel
import com.neuroflow.app.domain.service.TaskFatigueScoreUi
import com.neuroflow.app.presentation.v2.common.FatigueAwareScoreBadge
import com.neuroflow.app.presentation.v2.common.FatigueBurnoutWarningBanner
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import kotlin.math.roundToInt

@Composable
fun FlowSpotlightHeroCard(
    activeTakeoverSlot: DueSlot?,
    topTaskId: String?,
    topTaskTitle: String?,
    topTaskFirstMicroStep: String?,
    topTaskDurationMinutes: Int,
    topTaskEnergyLevel: EnergyLevel,
    isTopTaskFrog: Boolean,
    currentPhase: EnergyPhase,
    onStartFocusClick: (String) -> Unit,
    onCompleteQuickClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    approachingSlot: DueSlot? = null,
    topTaskMicroSteps: List<StepByStepPlanStep> = emptyList(),
    onQuickFocusClick: (() -> Unit)? = null,
    onShutdownClick: (() -> Unit)? = null,
    onToggleMicroStep: ((Int) -> Unit)? = null,
    onDoorway2mStart: ((String) -> Unit)? = null,
    onEasyWinClick: (() -> Unit)? = null,
    isLowBatterySuggested: Boolean = false,
    topTaskFatigueScore: TaskFatigueScoreUi? = null,
    isOvertimeActive: Boolean = false,
    onEnableOvertimeClick: (() -> Unit)? = null,
    burnoutRiskState: BurnoutRiskState = BurnoutRiskState(),
    activeBreakTimer: ActiveBreakTimerState = ActiveBreakTimerState(),
    onStartBreakTimer: ((Int) -> Unit)? = null,
    onLogRestBreak: ((Int) -> Unit)? = null,
    topTaskPriorityScore: Int? = null,
    onInspectTopTaskScore: (() -> Unit)? = null,
    heroSyncStatus: FlowHeroSyncStatus = FlowHeroSyncStatus.UNIFIED_RANK,
    heroScheduledWindowLabel: String? = null,
    activeFocusRemainingSeconds: Long? = null,
    onSkipTask: ((String) -> Unit)? = null,
    is2mStarterRecommended: Boolean = false,
    heroTimeWindowBadge: String? = null,
    heroMlReasonSummary: String? = null
) {
    val phaseAccent = NeuroFlowPaletteV2.accentForPhase(currentPhase)
    val heroAccent = when (heroSyncStatus) {
        FlowHeroSyncStatus.IN_FOCUS -> NeuroFlowPaletteV2.OptimalEmerald
        FlowHeroSyncStatus.FOCUS_PAUSED -> NeuroFlowPaletteV2.PeakAmber
        FlowHeroSyncStatus.SCHEDULED_NOW -> NeuroFlowPaletteV2.ReboundCyan
        FlowHeroSyncStatus.UNIFIED_RANK -> phaseAccent
    }
    val cardShape = RoundedCornerShape(20.dp)

    if (activeTakeoverSlot != null) {
        Surface(
            color = NeuroFlowPaletteV2.SurfaceCard,
            shape = cardShape,
            modifier = modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    brush = NeuroFlowPaletteV2.specularBorderBrush(NeuroFlowPaletteV2.OptimalEmerald, 0.9f),
                    shape = cardShape
                )
        ) {
            Column(
                modifier = Modifier
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.12f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SelfImprovement,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (activeTakeoverSlot.phase == SlotPhase.RUNNING) "PROTECTED RECOVERY" else "WRAPPING SLOT",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                            color = NeuroFlowPaletteV2.OptimalEmerald,
                            letterSpacing = 0.8.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${activeTakeoverSlot.minutesLeft}m left",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = activeTakeoverSlot.slot.label,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = NeuroFlowPaletteV2.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Suggested ${activeTakeoverSlot.slot.category.name.lowercase()} recovery window — rest now or keep going.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowPaletteV2.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (topTaskId != null && !topTaskTitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val mins = activeTakeoverSlot.minutesLeft.coerceIn(5, 30)
                                if (onStartBreakTimer != null) onStartBreakTimer(mins) else onLogRestBreak?.invoke(mins)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeuroFlowPaletteV2.OptimalEmerald,
                                contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.OptimalEmerald)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("recovery_slot_rest_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.SelfImprovement,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Take Rest",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { onStartFocusClick(topTaskId) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, phaseAccent.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowPaletteV2.TextPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("recovery_slot_continue_task_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = phaseAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Work Anyway",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        return
    }

    if (topTaskId == null || topTaskTitle.isNullOrBlank()) {
        if (currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH) {
            Surface(
                color = NeuroFlowPaletteV2.SurfaceCard,
                shape = cardShape,
                tonalElevation = 2.dp,
                modifier = modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        brush = NeuroFlowPaletteV2.specularBorderBrush(phaseAccent, 0.85f),
                        shape = cardShape
                    )
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(phaseAccent.copy(alpha = 0.10f), Color.Transparent)
                            )
                        )
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ShieldMoon,
                            contentDescription = null,
                            tint = phaseAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isOvertimeActive) "OVERTIME READY" else "WIND-DOWN ACTIVE",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                            color = phaseAccent,
                            letterSpacing = 0.8.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isOvertimeActive) "Overtime unlocked for urgent tasks" else "No tasks remaining tonight",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = NeuroFlowPaletteV2.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Wrap up cleanly for tomorrow or turn on Overtime for urgent work.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onEnableOvertimeClick != null) {
                            OutlinedButton(
                                onClick = onEnableOvertimeClick,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.65f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowPaletteV2.PeakAmber),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = if (isOvertimeActive) "Overtime On ✓" else "Overtime",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1
                                )
                            }
                        }
                        if (onShutdownClick != null) {
                            Button(
                                onClick = { onShutdownClick() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = phaseAccent,
                                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(phaseAccent)
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = "Wrap Up",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold)
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Surface(
        color = NeuroFlowPaletteV2.SurfaceCard,
        shape = cardShape,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = NeuroFlowPaletteV2.specularBorderBrush(heroAccent, 0.85f),
                shape = cardShape
            )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(heroAccent.copy(alpha = 0.10f), Color.Transparent)
                    )
                )
                .padding(16.dp)
        ) {
            if (approachingSlot != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = NeuroFlowPaletteV2.PeakAmber,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${approachingSlot.slot.label} in ${approachingSlot.minutesLeft}m",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowPaletteV2.PeakAmber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Compact eyebrow row: Label on left + single Duration/Energy metadata pill on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val focusTimeText = activeFocusRemainingSeconds?.let { secs ->
                        val clamped = secs.coerceAtLeast(0L)
                        val hrs = clamped / 3600L
                        val mins = (clamped % 3600L) / 60L
                        val remSecs = clamped % 60L
                        if (hrs > 0L) {
                            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, remSecs)
                        } else {
                            String.format(Locale.US, "%02d:%02d", mins, remSecs)
                        }
                    }
                    val (heroIcon, heroLabel) = when (heroSyncStatus) {
                        FlowHeroSyncStatus.IN_FOCUS ->
                            Icons.Default.Timer to (if (focusTimeText != null) "IN FOCUS · $focusTimeText" else "IN FOCUS")
                        FlowHeroSyncStatus.FOCUS_PAUSED ->
                            Icons.Default.Timer to (if (focusTimeText != null) "FOCUS PAUSED · $focusTimeText" else "FOCUS PAUSED")
                        FlowHeroSyncStatus.SCHEDULED_NOW ->
                            Icons.Default.Schedule to (if (!heroScheduledWindowLabel.isNullOrBlank()) "SCHEDULED NOW · $heroScheduledWindowLabel" else "SCHEDULED NOW")
                        FlowHeroSyncStatus.UNIFIED_RANK -> when {
                            currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH ->
                                Icons.Default.ShieldMoon to "WIND-DOWN"
                            isTopTaskFrog ->
                                Icons.Default.Bolt to "DAILY FROG"
                            else ->
                                Icons.Default.AutoAwesome to "NEXT UP"
                        }
                    }
                    Icon(
                        imageVector = heroIcon,
                        contentDescription = null,
                        tint = heroAccent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = heroLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = heroAccent,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (topTaskPriorityScore != null && onInspectTopTaskScore != null) {
                        val scoreColor = when {
                            topTaskPriorityScore >= 80 -> NeuroFlowPaletteV2.RecoveryRose
                            topTaskPriorityScore >= 55 -> NeuroFlowPaletteV2.PeakAmber
                            else -> NeuroFlowPaletteV2.ReboundCyan
                        }
                        Surface(
                            onClick = onInspectTopTaskScore,
                            shape = RoundedCornerShape(8.dp),
                            color = scoreColor.copy(alpha = 0.16f),
                            border = BorderStroke(0.75.dp, scoreColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("spotlight_score_badge")
                        ) {
                            Text(
                                text = "P $topTaskPriorityScore",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = scoreColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    val energyShort = when (topTaskEnergyLevel) {
                        EnergyLevel.HIGH -> "High"
                        EnergyLevel.MEDIUM -> "Mod"
                        EnergyLevel.LOW -> "Low"
                    }
                    Text(
                        text = if (currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH) {
                            "${formatDurationChip(topTaskDurationMinutes)} · Wrap-Up"
                        } else {
                            "${formatDurationChip(topTaskDurationMinutes)} · $energyShort"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowPaletteV2.TextSecondary,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = topTaskTitle,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = NeuroFlowPaletteV2.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (!heroTimeWindowBadge.isNullOrBlank() || !heroMlReasonSummary.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!heroTimeWindowBadge.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = heroTimeWindowBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = NeuroFlowPaletteV2.PeakAmber,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (!heroMlReasonSummary.isNullOrBlank()) {
                        Text(
                            text = heroMlReasonSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }

            val showRestCompanion = burnoutRiskState.isElevated ||
                topTaskFatigueScore?.warningLevel == FatigueWarningLevel.HIGH_BURNOUT_RISK
            val recommendedRestMins = burnoutRiskState.recommendedRestMinutes.coerceIn(10, 20)
            var showInlineRestLogChips by remember(topTaskId, burnoutRiskState.lastRestAtMillis) {
                mutableStateOf(false)
            }

            if (showRestCompanion) {
                val burnoutAccent = if (burnoutRiskState.riskLevel == BurnoutRiskLevel.HIGH ||
                    topTaskFatigueScore?.warningLevel == FatigueWarningLevel.HIGH_BURNOUT_RISK
                ) {
                    NeuroFlowPaletteV2.RecoveryRose
                } else {
                    NeuroFlowPaletteV2.PeakAmber
                }
                val summaryText = burnoutRiskState.reasonSummary.ifBlank {
                    topTaskFatigueScore?.warningReason ?: "Strain rising · ${recommendedRestMins}m reset suggested"
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(burnoutAccent.copy(alpha = 0.10f))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                        .testTag("flow_burnout_companion_strip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SelfImprovement,
                        contentDescription = null,
                        tint = burnoutAccent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelSmall,
                        color = burnoutAccent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Slim 1-line doorway micro-step cue (only when steps exist)
            if (topTaskMicroSteps.isNotEmpty()) {
                val completedCount = topTaskMicroSteps.count { it.completed }
                val totalCount = topTaskMicroSteps.size
                val currentStepIndex = topTaskMicroSteps.indexOfFirst { !it.completed }.let { if (it >= 0) it else topTaskMicroSteps.lastIndex }
                val currentStep = topTaskMicroSteps[currentStepIndex]
                var localFallbackChecked by remember(topTaskId, currentStepIndex) { mutableStateOf(currentStep.completed) }
                val isStepChecked = if (onToggleMicroStep != null) currentStep.completed else localFallbackChecked

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(NeuroFlowPaletteV2.SurfaceElevated.copy(alpha = 0.75f))
                        .minimumInteractiveComponentSize()
                        .clickable {
                            if (onToggleMicroStep != null) {
                                onToggleMicroStep(currentStepIndex)
                            } else {
                                localFallbackChecked = !localFallbackChecked
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isStepChecked) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                        contentDescription = "Complete micro-step",
                        tint = if (isStepChecked) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.ReboundCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = currentStep.text,
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDecoration = if (isStepChecked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                        ),
                        color = if (isStepChecked) NeuroFlowPaletteV2.TextTertiary else NeuroFlowPaletteV2.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${completedCount.coerceAtMost(totalCount)}/$totalCount",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold
                        ),
                        color = NeuroFlowPaletteV2.ReboundCyan
                    )
                }
            } else if (!topTaskFirstMicroStep.isNullOrBlank()) {
                var isStepChecked by remember(topTaskId, topTaskFirstMicroStep) { mutableStateOf(false) }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(NeuroFlowPaletteV2.SurfaceElevated.copy(alpha = 0.75f))
                        .minimumInteractiveComponentSize()
                        .clickable {
                            isStepChecked = !isStepChecked
                            onToggleMicroStep?.invoke(0)
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isStepChecked) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                        contentDescription = "Complete micro-step",
                        tint = if (isStepChecked) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.ReboundCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = topTaskFirstMicroStep,
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDecoration = if (isStepChecked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                        ),
                        color = if (isStepChecked) NeuroFlowPaletteV2.TextTertiary else NeuroFlowPaletteV2.TextPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (showRestCompanion) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val compactPrimaryLabel = when (heroSyncStatus) {
                        FlowHeroSyncStatus.IN_FOCUS -> "Open Focus"
                        FlowHeroSyncStatus.FOCUS_PAUSED -> "Resume"
                        FlowHeroSyncStatus.SCHEDULED_NOW,
                        FlowHeroSyncStatus.UNIFIED_RANK ->
                            if (currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH) "Wrap-Up" else "Focus"
                    }
                    Button(
                        onClick = { onStartFocusClick(topTaskId) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = heroAccent,
                            contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(heroAccent)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("flow_launch_focus_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = compactPrimaryLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = {
                            if (onStartBreakTimer != null) {
                                onStartBreakTimer(recommendedRestMins)
                            } else {
                                showInlineRestLogChips = !showInlineRestLogChips
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeuroFlowPaletteV2.OptimalEmerald,
                            contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.OptimalEmerald)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("flow_take_rest_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SelfImprovement,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (activeBreakTimer.isActive) "Resting…" else "${recommendedRestMins}m Rest",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (onSkipTask != null && heroSyncStatus != FlowHeroSyncStatus.IN_FOCUS) {
                        Surface(
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("flow_skip_hero_button")
                                .clickable { onSkipTask(topTaskId) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Skip task and give feedback",
                                    tint = NeuroFlowPaletteV2.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onCompleteQuickClick(topTaskId) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CheckCircleOutline,
                                contentDescription = "Complete Task",
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (onLogRestBreak != null || onDoorway2mStart != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onLogRestBreak != null) {
                            TextButton(
                                onClick = { showInlineRestLogChips = !showInlineRestLogChips },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("flow_log_rest_toggle")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocalCafe,
                                    contentDescription = null,
                                    tint = NeuroFlowPaletteV2.OptimalEmerald,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Already rested? Log",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = NeuroFlowPaletteV2.OptimalEmerald
                                )
                            }
                        }
                        if (onDoorway2mStart != null) {
                            TextButton(
                                onClick = { onDoorway2mStart(topTaskId) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("doorway_2m_start_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = NeuroFlowPaletteV2.ReboundCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "2m Start",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = NeuroFlowPaletteV2.ReboundCyan
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = showInlineRestLogChips && onLogRestBreak != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(5, 10, 15, 20, 30).forEach { mins ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .testTag("flow_rest_chip_$mins")
                                    .clickable {
                                        showInlineRestLogChips = false
                                        onLogRestBreak?.invoke(mins)
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "${mins}m",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = NeuroFlowPaletteV2.OptimalEmerald
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val fullPrimaryLabel = when (heroSyncStatus) {
                        FlowHeroSyncStatus.IN_FOCUS -> "Open Focus"
                        FlowHeroSyncStatus.FOCUS_PAUSED -> "Resume Focus"
                        FlowHeroSyncStatus.SCHEDULED_NOW,
                        FlowHeroSyncStatus.UNIFIED_RANK ->
                            if (currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH) "Wrap-Up" else "Start Focus"
                    }
                    Button(
                        onClick = { onStartFocusClick(topTaskId) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = heroAccent,
                            contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(heroAccent)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("flow_launch_focus_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = fullPrimaryLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1
                        )
                    }
                    if ((currentPhase == EnergyPhase.WIND_DOWN || currentPhase == EnergyPhase.TROUGH) && onShutdownClick != null) {
                        Surface(
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.75.dp, phaseAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onShutdownClick() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ShieldMoon,
                                    contentDescription = "Shutdown",
                                    tint = phaseAccent,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Shutdown",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = NeuroFlowPaletteV2.TextPrimary
                                )
                            }
                        }
                    } else if (onDoorway2mStart != null) {
                        val doorwayAccent = if (is2mStarterRecommended) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.ReboundCyan
                        Surface(
                            color = if (is2mStarterRecommended) doorwayAccent.copy(alpha = 0.18f) else NeuroFlowPaletteV2.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(if (is2mStarterRecommended) 1.dp else 0.75.dp, doorwayAccent.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("doorway_2m_start_button")
                                .clickable { onDoorway2mStart(topTaskId) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = "2-minute doorway focus start",
                                    tint = doorwayAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (is2mStarterRecommended) "2m Start" else "2m",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = doorwayAccent
                                )
                            }
                        }
                    } else if (onQuickFocusClick != null) {
                        Surface(
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onQuickFocusClick() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Bolt,
                                    contentDescription = "Quick Focus",
                                    tint = phaseAccent,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                    if (onSkipTask != null && heroSyncStatus != FlowHeroSyncStatus.IN_FOCUS) {
                        Surface(
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("flow_skip_hero_button")
                                .clickable { onSkipTask(topTaskId) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.SkipNext,
                                    contentDescription = "Skip task and give feedback",
                                    tint = NeuroFlowPaletteV2.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    Surface(
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onCompleteQuickClick(topTaskId) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CheckCircleOutline,
                                contentDescription = "Complete Task",
                                tint = NeuroFlowPaletteV2.OptimalEmerald,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            if (onEasyWinClick != null && isLowBatterySuggested) {
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = onEasyWinClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .align(Alignment.End)
                        .minimumInteractiveComponentSize()
                        .testTag("easier_win_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = NeuroFlowPaletteV2.OptimalEmerald,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Low battery · Pick an Easier Win",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowPaletteV2.OptimalEmerald
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EasyWinPickerSheet(
    easyWinTasks: List<TaskEntity>,
    onStartTask: (String) -> Unit,
    onDoorwayStartTask: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden }
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .padding(bottom = 20.dp)
                .testTag("easy_win_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Low-Friction Wins",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = NeuroFlowPaletteV2.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("easy_win_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close low-friction wins",
                        tint = NeuroFlowPaletteV2.TextSecondary
                    )
                }
            }
            Text(
                text = "Start small when executive friction is high. Any forward motion restores dopamine.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowPaletteV2.TextSecondary
            )

            if (easyWinTasks.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "No short low-energy tasks queued right now.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowPaletteV2.TextPrimary
                        )
                        Text(
                            text = "Try a 2-minute doorway sprint on Free Flow or park a 5-minute quick win.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowPaletteV2.TextSecondary
                        )
                    }
                }
            } else {
                easyWinTasks.take(5).forEach { task ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeuroFlowPaletteV2.SurfaceElevated,
                        border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatDurationChip(TaskBlockPlan.plannedMinutes(task))} · ${task.energyLevel.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.OptimalEmerald
                                )
                            }
                            TextButton(
                                onClick = {
                                    onDismiss()
                                    onDoorwayStartTask(task.id)
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("2m", fontWeight = FontWeight.Bold, color = NeuroFlowPaletteV2.ReboundCyan)
                            }
                            Button(
                                onClick = {
                                    onDismiss()
                                    onStartTask(task.id)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeuroFlowPaletteV2.OptimalEmerald,
                                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.OptimalEmerald)
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Start", fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FreeFlowHeroCard(
    onStartFocus: () -> Unit,
    onPlanMyDay: (() -> Unit)? = null,
    onApplyBioBooster: (() -> Unit)? = null,
    onAddFirstTask: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(20.dp)
    val accentColor = NeuroFlowPaletteV2.ReboundCyan
    Surface(
        color = NeuroFlowPaletteV2.SurfaceCard,
        shape = cardShape,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = NeuroFlowPaletteV2.specularBorderBrush(accentColor, 0.85f),
                shape = cardShape
            )
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(accentColor.copy(alpha = 0.10f), Color.Transparent)
                    )
                )
                .padding(16.dp)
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
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "FLOW ZONE READY",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = accentColor,
                        letterSpacing = 0.9.sp
                    )
                }
                Text(
                    text = "Quick Start",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = NeuroFlowPaletteV2.TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Start With Zero Friction",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = NeuroFlowPaletteV2.TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Jump into a 2-minute focus wave, boost your energy, or capture your first task.",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowPaletteV2.TextSecondary,
                maxLines = 2
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onStartFocus,
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("free_flow_start_untracked_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Start 2m Quick Flow",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onApplyBioBooster != null) {
                    OutlinedButton(
                        onClick = onApplyBioBooster,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("free_flow_bio_booster_button")
                    ) {
                        Text(
                            text = "Bio Booster",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (onAddFirstTask != null) {
                    OutlinedButton(
                        onClick = onAddFirstTask,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("free_flow_add_task_button")
                    ) {
                        Text(
                            text = "Add 1 Task",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowPaletteV2.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else if (onPlanMyDay != null) {
                    OutlinedButton(
                        onClick = onPlanMyDay,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("free_flow_plan_day_button")
                    ) {
                        Text(
                            text = "Plan My Day",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowPaletteV2.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FreshStartRecoveryBanner(
    visible: Boolean,
    resetPlan: FreshStartEngine.EmergencyResetPlan?,
    onApplyEmergencyReset: () -> Unit,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible && resetPlan != null && resetPlan.tasksPushedToBacklog.isNotEmpty(),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val plan = resetPlan ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(14.dp)
        Surface(
            color = NeuroFlowPaletteV2.SurfaceCard,
            shape = shape,
            border = BorderStroke(0.85.dp, NeuroFlowPaletteV2.specularBorderBrush(NeuroFlowPaletteV2.DipIndigo, 0.8f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NeuroFlowPaletteV2.DipIndigo.copy(alpha = 0.08f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.ShieldMoon,
                        contentDescription = null,
                        tint = NeuroFlowPaletteV2.ReboundCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = "Schedule Heavy?",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowPaletteV2.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Keep ${plan.tasksToReschedule.size} today · park ${plan.tasksPushedToBacklog.size} to backlog",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.TextSecondary
                        )
                    }
                    Surface(
                        color = NeuroFlowPaletteV2.ReboundCyan,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onApplyEmergencyReset() }
                    ) {
                        val resetContentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.ReboundCyan)
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoFixHigh,
                                contentDescription = null,
                                tint = resetContentColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = resetContentColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TaskSlotEnergyFitBadge(
    taskScheduledMillis: Long,
    taskEnergyDemand: EnergyLevel,
    timeline: List<CircadianSnapshot>,
    onShiftToPeakClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (timeline.isEmpty()) return
    val slotSnapshot = timeline.minByOrNull { kotlin.math.abs(it.timestampMillis - taskScheduledMillis) } ?: return
    val isMismatch = taskEnergyDemand == EnergyLevel.HIGH && slotSnapshot.usableEnergy < 52
    val isOptimalFit = (taskEnergyDemand == EnergyLevel.HIGH && slotSnapshot.usableEnergy >= 70) ||
        (taskEnergyDemand == EnergyLevel.LOW && (slotSnapshot.phase == EnergyPhase.DIP || slotSnapshot.phase == EnergyPhase.INERTIA || slotSnapshot.phase == EnergyPhase.CRASH))
    val badgeColor = when {
        isMismatch -> NeuroFlowPaletteV2.RecoveryRose
        isOptimalFit -> NeuroFlowPaletteV2.OptimalEmerald
        else -> NeuroFlowPaletteV2.ReboundCyan
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(badgeColor.copy(alpha = 0.12f))
                .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${slotSnapshot.usableEnergy}%",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = badgeColor
            )
            if (slotSnapshot.focusDepletionPenalty >= 0.04) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "(Load -${(slotSnapshot.focusDepletionPenalty * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = NeuroFlowPaletteV2.PeakAmber
                )
            }
        }
        if (isMismatch && onShiftToPeakClick != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.16f))
                    .border(1.dp, NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .clickable { onShiftToPeakClick() }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = NeuroFlowPaletteV2.PeakAmber,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "Dip Mismatch • Shift to Peak",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = NeuroFlowPaletteV2.PeakAmber
                )
            }
        }
    }
}

@Composable
fun UltradianRecoveryDivider(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.LocalCafe,
                    contentDescription = null,
                    tint = NeuroFlowPaletteV2.OptimalEmerald,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "15m Ultradian Rest Buffer",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = NeuroFlowPaletteV2.OptimalEmerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Replenish Prefrontal Glucose",
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowPaletteV2.TextSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ActiveBiophysicalImpulseStrip(
    cognitiveBlocks: List<CognitiveBlockWindow>,
    activePlasmaMg: Double,
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis()
) {
    val activeBlocks = remember(cognitiveBlocks, nowMillis) {
        cognitiveBlocks.filter { block ->
            val start = block.explicitStartMillis ?: return@filter false
            val end = block.explicitEndMillis ?: return@filter false
            nowMillis in start..end
        }
    }
    val hasActiveImpulse = activeBlocks.isNotEmpty() || activePlasmaMg > 0.05
    if (!hasActiveImpulse) return

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        color = NeuroFlowPaletteV2.SurfaceElevated.copy(alpha = 0.8f),
        border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = NeuroFlowPaletteV2.ReboundCyan,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "Active Impulses:",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = NeuroFlowPaletteV2.TextSecondary
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (activePlasmaMg > 0.05) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "Stimulant PK (~${activePlasmaMg.roundToInt().coerceAtLeast(1)}mg)",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowPaletteV2.OptimalEmerald,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                activeBlocks.forEach { block ->
                    val (label: String, color: Color) = when (block.category) {
                        CognitiveBlockCategory.MEAL -> "Postprandial Dip" to NeuroFlowPaletteV2.PeakAmber
                        CognitiveBlockCategory.EXERCISE -> "Post-Exercise BDNF" to NeuroFlowPaletteV2.ReboundCyan
                        CognitiveBlockCategory.SLEEP -> "Rest Recovery" to NeuroFlowPaletteV2.OptimalEmerald
                        else -> block.category.name to NeuroFlowPaletteV2.TextSecondary
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = color.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}



