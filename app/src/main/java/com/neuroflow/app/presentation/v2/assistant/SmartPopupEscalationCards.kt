package com.neuroflow.app.presentation.v2.assistant

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.neuroflow.app.domain.assistant.DeferredPopupAlert
import com.neuroflow.app.domain.assistant.PopupCategory
import com.neuroflow.app.domain.assistant.PopupEscalationTier
import com.neuroflow.app.domain.assistant.PopupUrgencyAssessment
import com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal
import com.neuroflow.app.domain.assistant.UrgentTaskPopupReason
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.worker.NotificationSoundManager
import com.neuroflow.app.worker.NotificationVibrationMode

/**
 * 3-tier escalation wrapper for all in-app NeuroFlow popups:
 * - Tier 1 ([PopupEscalationTier.INLINE_CARD]): Clean bottom-anchored inline card.
 * - Tier 2 ([PopupEscalationTier.ELEVATED_BANNER]): Breathing accent aura + smart urgency header strip + haptic cue.
 * - Tier 3 ([PopupEscalationTier.MODAL_TAKEOVER]): Full-attention dimmed Compose [Dialog] that cannot be
 *   casually tapped away — requires an explicit action, reschedule, or compressed snooze.
 */
@Composable
internal fun EscalatingPopupContainer(
    assessment: PopupUrgencyAssessment?,
    queuedCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tier = assessment?.tier ?: PopupEscalationTier.INLINE_CARD
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    LaunchedEffect(tier, assessment?.retryCount, assessment?.primaryReasonTag) {
        if (assessment == null) return@LaunchedEffect
        when (tier) {
            PopupEscalationTier.INLINE_CARD -> Unit
            PopupEscalationTier.ELEVATED_BANNER -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            PopupEscalationTier.MODAL_TAKEOVER -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                runCatching {
                    NotificationSoundManager.triggerPreviewVibration(
                        context = context,
                        vibrationMode = NotificationVibrationMode.STRONG
                    )
                }
            }
        }
    }

    when (tier) {
        PopupEscalationTier.INLINE_CARD -> {
            Box(modifier = modifier.fillMaxWidth()) {
                content()
            }
        }

        PopupEscalationTier.ELEVATED_BANNER -> {
            val infiniteTransition = rememberInfiniteTransition(label = "tier2_pulse")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.35f,
                targetValue = 0.85f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "tier2_border_alpha"
            )
            val accent = when {
                assessment?.isStaleDecayed == true -> NeuroFlowPaletteV2.ReboundCyan
                (assessment?.score ?: 0) >= 65 -> NeuroFlowThemeV2Colors.RoseCoral
                else -> NeuroFlowThemeV2Colors.WarmAmber
            }
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("escalated_popup_tier2"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EscalationStatusStrip(
                    assessment = assessment,
                    queuedCount = queuedCount,
                    accentColor = accent,
                    pulseAlpha = pulseAlpha,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                )
                content()
            }
        }

        PopupEscalationTier.MODAL_TAKEOVER -> {
            val infiniteTransition = rememberInfiniteTransition(label = "tier3_pulse")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.45f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "tier3_border_alpha"
            )
            val criticalAccent = NeuroFlowThemeV2Colors.RoseCoral

            Dialog(
                onDismissRequest = { /* Intentionally non-dismissible: user must act or explicitly snooze */ },
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                    usePlatformDefaultWidth = false
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    NeuroFlowThemeV2Colors.Obsidian.copy(alpha = 0.84f),
                                    NeuroFlowThemeV2Colors.Obsidian.copy(alpha = 0.92f)
                                )
                            )
                        )
                        .safeDrawingPadding()
                        .padding(horizontal = 12.dp, vertical = 20.dp)
                        .testTag("escalated_popup_tier3_modal"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModalTakeoverUrgencyHeader(
                            assessment = assessment,
                            queuedCount = queuedCount,
                            accentColor = criticalAccent,
                            pulseAlpha = pulseAlpha
                        )
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Color.Transparent,
                            border = BorderStroke(
                                width = 2.dp,
                                color = criticalAccent.copy(alpha = pulseAlpha)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EscalationStatusStrip(
    assessment: PopupUrgencyAssessment?,
    queuedCount: Int,
    accentColor: Color,
    pulseAlpha: Float,
    modifier: Modifier = Modifier
) {
    if (assessment == null) return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
        color = accentColor.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = pulseAlpha * 0.7f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Bolt,
                    contentDescription = "Urgent alert",
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = buildString {
                        append(assessment.tier.badgeLabel)
                        append(" · ")
                        append(assessment.primaryReasonTag.uppercase())
                        if (assessment.retryCount > 0) {
                            append(" · ATTEMPT ${assessment.retryCount + 1}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        letterSpacing = 0.6.sp
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (queuedCount > 0) {
                    Text(
                        text = "+$queuedCount queued",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
                Text(
                    text = "${assessment.score}/100",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.ExtraBold,
                    color = accentColor
                )
            }
        }
    }
}

@Composable
private fun ModalTakeoverUrgencyHeader(
    assessment: PopupUrgencyAssessment?,
    queuedCount: Int,
    accentColor: Color,
    pulseAlpha: Float
) {
    if (assessment == null) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.96f),
        border = BorderStroke(1.25.dp, accentColor.copy(alpha = pulseAlpha * 0.8f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                        imageVector = Icons.Filled.Warning,
                        contentDescription = "Critical intervention",
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = buildString {
                            append("CRITICAL INTERVENTION · ")
                            append(assessment.primaryReasonTag.uppercase())
                        },
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            letterSpacing = 0.7.sp
                        ),
                        fontWeight = FontWeight.ExtraBold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentColor.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = buildString {
                            append("URGENCY ${assessment.score}")
                            if (queuedCount > 0) append(" · +$queuedCount")
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            LinearProgressIndicator(
                progress = { (assessment.score / 100f).coerceIn(0.1f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = accentColor,
                trackColor = accentColor.copy(alpha = 0.18f)
            )
            if (assessment.retryCount > 0) {
                Text(
                    text = "Escalated after ${assessment.retryCount} snooze/dismiss — choose an action below to unlock.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }
    }
}

/**
 * High-conversion popup card/modal for overdue tasks, imminent deadlines, avoided Frogs,
 * and evening streak-at-risk alerts with 1-tap action chaining.
 */
@Composable
internal fun UrgentTaskTakeoverCard(
    proposal: UrgentTaskPopupProposal,
    onStartFocus: () -> Unit,
    onCompleteTask: (() -> Unit)?,
    onRescheduleOneHour: (() -> Unit)?,
    onSnooze: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = when (proposal.reason) {
        UrgentTaskPopupReason.OVERDUE_TASK -> NeuroFlowThemeV2Colors.RoseCoral
        UrgentTaskPopupReason.DEADLINE_IMMINENT -> NeuroFlowThemeV2Colors.WarmAmber
        UrgentTaskPopupReason.AVOIDED_FROG -> NeuroFlowThemeV2Colors.DeepViolet
        UrgentTaskPopupReason.STREAK_AT_RISK -> NeuroFlowThemeV2Colors.RoseCoral
    }
    val eyebrow = when (proposal.reason) {
        UrgentTaskPopupReason.OVERDUE_TASK -> "OVERDUE DEADLINE"
        UrgentTaskPopupReason.DEADLINE_IMMINENT -> "DEADLINE IMMINENT"
        UrgentTaskPopupReason.AVOIDED_FROG -> "AVOIDANCE INTERCEPT"
        UrgentTaskPopupReason.STREAK_AT_RISK -> "STREAK AT RISK"
    }
    val badgeIcon = when (proposal.reason) {
        UrgentTaskPopupReason.OVERDUE_TASK -> Icons.Filled.Warning
        UrgentTaskPopupReason.DEADLINE_IMMINENT -> Icons.Filled.Schedule
        UrgentTaskPopupReason.AVOIDED_FROG -> Icons.Filled.Bolt
        UrgentTaskPopupReason.STREAK_AT_RISK -> Icons.Filled.LocalFireDepartment
    }
    val snoozeMins = proposal.assessment.suggestedSnoozeMinutes

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("urgent_task_popup_card"),
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 10.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.25.dp, accentColor.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(accentColor)
            )
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.16f))
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = eyebrow,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = eyebrow,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor,
                                letterSpacing = 0.8.sp
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accentColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = proposal.contextPill,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFeatureSettings = "tnum",
                                        fontSize = 10.sp
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = proposal.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = proposal.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    lineHeight = 19.sp
                )

                // Primary 1-tap action chain CTA
                Button(
                    onClick = onStartFocus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("urgent_popup_primary_cta"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = proposal.primaryActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Secondary 1-tap action row: Done, Shift +1h, Escalated Snooze
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onCompleteTask != null) {
                        OutlinedButton(
                            onClick = onCompleteTask,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("urgent_popup_done_btn"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = NeuroFlowThemeV2Colors.BioMint
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "Mark done",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Done",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    if (onRescheduleOneHour != null) {
                        OutlinedButton(
                            onClick = onRescheduleOneHour,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("urgent_popup_reschedule_btn"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = NeuroFlowThemeV2Colors.TextPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = "Shift 1 hour",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "+1h",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onSnooze,
                        modifier = Modifier
                            .weight(1.1f)
                            .heightIn(min = 48.dp)
                            .testTag("urgent_popup_snooze_btn"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Snooze,
                            contentDescription = "Snooze popup",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${snoozeMins}m",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Post-Focus deferred queue flush card: fires immediately when a Focus session finishes
 * if alerts were protected and queued during active Focus.
 */
@Composable
internal fun PostFocusQueueFlushCard(
    alert: DeferredPopupAlert,
    totalQueuedCount: Int,
    onActPrimary: () -> Unit,
    onDismissNext: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = when (alert.category) {
        PopupCategory.TASK_DEADLINE, PopupCategory.STREAK_RISK -> NeuroFlowThemeV2Colors.RoseCoral
        PopupCategory.BURNOUT_REST -> NeuroFlowThemeV2Colors.WarmAmber
        PopupCategory.AUTONOMY_AVOIDANCE -> NeuroFlowThemeV2Colors.DeepViolet
        PopupCategory.EVENT_REMINDER -> NeuroFlowThemeV2Colors.ElectricIndigo
        else -> NeuroFlowPaletteV2.ReboundCyan
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("deferred_focus_popup_card"),
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 10.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.25.dp, accentColor.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(accentColor)
            )
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.16f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = "Deferred focus alert",
                                tint = accentColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "HELD DURING FOCUS",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = accentColor,
                                    letterSpacing = 0.8.sp
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = accentColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = if (totalQueuedCount > 1) "1 OF $totalQueuedCount" else "SCORE ${alert.urgencyScore}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFeatureSettings = "tnum",
                                            fontSize = 10.sp
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = alert.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismissNext,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("deferred_popup_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss deferred alert",
                            tint = NeuroFlowThemeV2Colors.TextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (alert.message.isNotBlank()) {
                    Text(
                        text = alert.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        lineHeight = 18.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onActPrimary,
                        modifier = Modifier
                            .weight(1.3f)
                            .heightIn(min = 48.dp)
                            .testTag("deferred_popup_primary_cta"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = Color.White
                        )
                    ) {
                        Text(
                            text = alert.primaryActionLabel.ifBlank { "Act Now" },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onDismissNext,
                        modifier = Modifier
                            .weight(0.7f)
                            .heightIn(min = 48.dp)
                            .testTag("deferred_popup_next_btn"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder)
                    ) {
                        Text(
                            text = if (totalQueuedCount > 1) "Next" else "Later",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                }

                if (totalQueuedCount > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onClearAll,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("deferred_popup_clear_all_btn")
                        ) {
                            Text(
                                text = "Clear all $totalQueuedCount held alerts",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextTertiary
                            )
                        }
                    }
                }
            }
        }
    }
}
