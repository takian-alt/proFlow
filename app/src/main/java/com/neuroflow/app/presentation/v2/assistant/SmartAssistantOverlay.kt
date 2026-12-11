package com.neuroflow.app.presentation.v2.assistant

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbSunny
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
import com.neuroflow.app.data.sleep.DetectedOvernightSleep
import com.neuroflow.app.data.sleep.SleepScheduleShiftProposal
import com.neuroflow.app.domain.assistant.ActiveBreakTimerState
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.DueCheckInProposal
import com.neuroflow.app.domain.assistant.MissedCheckInItem
import com.neuroflow.app.domain.assistant.MissedCheckInsProposal
import com.neuroflow.app.domain.assistant.ProactiveCheckInCoordinator
import com.neuroflow.app.domain.assistant.RestCheckInProposal
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.assistant.WellnessNudgeProposal
import com.neuroflow.app.domain.assistant.WellnessNudgeType
import com.neuroflow.app.domain.repository.SleepPressureRepository
import com.neuroflow.app.domain.timeusage.PendingProtectedSlotItem
import com.neuroflow.app.domain.timeusage.SmartGapGuess
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class CheckInPromptStep {
    ASK,
    PICK_PAST_TIME,
    PICK_FUTURE_TIME
}

private enum class SleepTimePickerTarget {
    BEDTIME,
    WAKE_TIME
}

@Composable
private fun checkInSemanticAccent(type: CheckInLogType): Color = when (type) {
    CheckInLogType.SLEEP_RECAP -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
    CheckInLogType.BREAKFAST,
    CheckInLogType.LUNCH,
    CheckInLogType.SNACKS,
    CheckInLogType.DINNER -> NeuroFlowThemeV2Colors.WarmAmber
    CheckInLogType.CAFFEINE -> NeuroFlowPaletteV2.ReboundCyan
    CheckInLogType.NAP,
    CheckInLogType.WORKOUT -> NeuroFlowPaletteV2.OptimalEmerald
}

/**
 * Unified visual shell shared by all 4 proactive assistant popup cards (Smart Check-In,
 * Burnout Guard Rest Check-In, Energy Coach Booster Nudge, and Wellness Care Nudge) for
 * consistent shape, semantic accent bar, circular icon badge, tabular metadata pill, and
 * accessible 48dp dismiss control.
 */
@Composable
private fun UnifiedAssistantPopupCard(
    eyebrow: String,
    title: String,
    accentColor: Color,
    onClose: () -> Unit,
    closeContentDescription: String,
    cardTestTag: String,
    modifier: Modifier = Modifier,
    badgeEmoji: String? = null,
    badgeIcon: ImageVector? = null,
    contextPillText: String? = null,
    subtitle: String? = null,
    closeTestTag: String? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(cardTestTag),
        shape = RoundedCornerShape(20.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 8.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Subtle semantic top accent strip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(accentColor.copy(alpha = 0.85f))
            )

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
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (leadingAction != null) {
                            leadingAction()
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = 0.14f))
                            ) {
                                when {
                                    badgeIcon != null -> Icon(
                                        imageVector = badgeIcon,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    badgeEmoji != null -> Text(
                                        text = badgeEmoji,
                                        fontSize = 19.sp
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = eyebrow,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = accentColor,
                                    letterSpacing = 0.8.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!contextPillText.isNullOrBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = accentColor.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = contextPillText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFeatureSettings = "tnum",
                                                fontSize = 10.sp
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = accentColor,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .then(if (closeTestTag != null) Modifier.testTag(closeTestTag) else Modifier)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = closeContentDescription,
                            tint = NeuroFlowThemeV2Colors.TextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        lineHeight = 18.sp
                    )
                }

                content()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SmartCheckInPopupCard(
    type: CheckInLogType,
    onLogAtTime: (occurredAtMillis: Long, detail: String, durationMinutes: Int?) -> Unit,
    onSnoozeUntil: (targetMillis: Long) -> Unit,
    onSkipToday: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onLogSleep: (bedtimeMillis: Long, wakeMillis: Long) -> Unit = { _, _ -> },
    defaultBedHour: Int = 23,
    defaultWakeHour: Int = 7,
    initialStep: Int = 0, // 0 = ASK, 1 = PICK_PAST_TIME (used when editing from Vault Logbook)
    proposal: DueCheckInProposal? = null,
    existingLoggedMillis: Long? = null,
    onRemoveLog: (() -> Unit)? = null,
    detectedSleep: DetectedOvernightSleep? = null,
    sleepScheduleShiftProposal: SleepScheduleShiftProposal? = null,
    onAcceptSleepScheduleShift: (SleepScheduleShiftProposal) -> Unit = {},
    onDismissSleepScheduleShift: () -> Unit = {}
) {
    var step by remember(type, initialStep) {
        mutableStateOf(if (initialStep == 1) CheckInPromptStep.PICK_PAST_TIME else CheckInPromptStep.ASK)
    }
    var selectedDetail by remember(type) {
        mutableStateOf(
            when {
                type.supportsStimulantSubtype -> "Coffee"
                type.supportsIntensity -> "Normal"
                else -> "Normal"
            }
        )
    }
    var selectedDurationMinutes by remember(type) {
        mutableIntStateOf(
            when (type) {
                CheckInLogType.NAP -> 20
                CheckInLogType.WORKOUT -> 30
                else -> 30
            }
        )
    }

    val zoneId = remember { ZoneId.systemDefault() }
    val activeDetectedSleep = if (type == CheckInLogType.SLEEP_RECAP) detectedSleep else null
    // Sleep bedtime & wake time state: prefer overnight Usage Access detection, else user schedule defaults
    var bedHour by remember(type, defaultBedHour, activeDetectedSleep?.detectedBedtimeMillis) {
        mutableIntStateOf(
            (activeDetectedSleep?.bedtimeHour(zoneId) ?: defaultBedHour).coerceIn(0, 23)
        )
    }
    var bedMinute by remember(type, activeDetectedSleep?.detectedBedtimeMillis) {
        mutableIntStateOf(
            (activeDetectedSleep?.bedtimeMinute(zoneId) ?: 0).coerceIn(0, 59)
        )
    }
    var wakeHour by remember(type, defaultWakeHour, activeDetectedSleep?.detectedWakeMillis) {
        mutableIntStateOf(
            (activeDetectedSleep?.wakeHour(zoneId) ?: defaultWakeHour).coerceIn(0, 23)
        )
    }
    var wakeMinute by remember(type, activeDetectedSleep?.detectedWakeMillis) {
        mutableIntStateOf(
            (activeDetectedSleep?.wakeMinute(zoneId) ?: 0).coerceIn(0, 59)
        )
    }
    var activeSleepPicker by remember(type) { mutableStateOf<SleepTimePickerTarget?>(null) }

    // Non-sleep explicit past timestamp & validation state (never frozen stale; pre-seeded when editing)
    var selectedPastMillis by remember(type, existingLoggedMillis) {
        mutableLongStateOf(existingLoggedMillis ?: System.currentTimeMillis())
    }
    var selectedPastChipIndex by remember(type, existingLoggedMillis) {
        mutableIntStateOf(if (existingLoggedMillis != null) -1 else 0) // 0=Just now, 1..4=offsets, -1=custom
    }
    var timeValidationError by remember(type, step) { mutableStateOf<String?>(null) }

    var showExactTimePicker by remember { mutableStateOf(false) }
    var exactPickerIsFuture by remember { mutableStateOf(false) }

    val accent = checkInSemanticAccent(type)
    val onAccent = NeuroFlowPaletteV2.onAccentColor(accent)
    val quickSnoozeMins = proposal?.suggestedSnoozeMinutes ?: ProactiveCheckInCoordinator.DEFAULT_QUICK_SNOOZE_MINUTES

    val headerTitle = when (step) {
        CheckInPromptStep.ASK -> type.promptQuestion
        CheckInPromptStep.PICK_PAST_TIME -> type.pastTimeQuestion
        CheckInPromptStep.PICK_FUTURE_TIME -> "Remind me later"
    }
    val headerSubtitle = when (step) {
        CheckInPromptStep.ASK -> proposal?.reasonSubtitle ?: type.impactHint
        else -> null
    }
    val showBackButton = initialStep == 0 && step != CheckInPromptStep.ASK

    UnifiedAssistantPopupCard(
        eyebrow = type.displayName.uppercase(Locale.US),
        title = headerTitle,
        accentColor = accent,
        badgeEmoji = type.emoji,
        contextPillText = proposal?.contextBadge,
        subtitle = headerSubtitle,
        onClose = onDismiss,
        closeContentDescription = "Dismiss check-in",
        cardTestTag = "smart_checkin_popup_card",
        closeTestTag = "checkin_dismiss_btn",
        leadingAction = if (showBackButton) {
            {
                IconButton(
                    onClick = {
                        timeValidationError = null
                        step = CheckInPromptStep.ASK
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("checkin_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to quick check-in",
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            null
        },
        modifier = modifier
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                    fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
            },
            label = "checkin_step_transition"
        ) { currentStep ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (currentStep) {
                    CheckInPromptStep.ASK -> {
                        if (type == CheckInLogType.SLEEP_RECAP) {
                            // 1-tap direct Sleep confirmation right on the first screen
                            val freshNow = System.currentTimeMillis()
                            val (bedMillis, wakeMillis) = SmartAssistantCodecs.resolveLastNightSleepInterval(
                                bedHour = bedHour,
                                bedMinute = bedMinute,
                                wakeHour = wakeHour,
                                wakeMinute = wakeMinute,
                                nowMillis = freshNow,
                                zoneId = zoneId
                            )
                            val durationMinutes = ((wakeMillis - bedMillis) / 60_000L).toInt()
                            val isValidSleep = durationMinutes in 15..SleepPressureRepository.MAX_SLEEP_LOG_DURATION_MINUTES
                            val compactDur = SmartAssistantCodecs.formatDurationCompact(durationMinutes)

                            if (activeDetectedSleep != null) {
                                SleepDetectionEvidencePill(detectedSleep = activeDetectedSleep)
                            }

                            SleepIntervalEditorBlock(
                                bedHour = bedHour,
                                bedMinute = bedMinute,
                                wakeHour = wakeHour,
                                wakeMinute = wakeMinute,
                                bedMillis = bedMillis,
                                wakeMillis = wakeMillis,
                                durationMinutes = durationMinutes,
                                isValidSleep = isValidSleep,
                                zoneId = zoneId,
                                onPickBedtime = { activeSleepPicker = SleepTimePickerTarget.BEDTIME },
                                onPickWakeTime = { activeSleepPicker = SleepTimePickerTarget.WAKE_TIME }
                            )

                            if (sleepScheduleShiftProposal != null) {
                                SleepScheduleShiftBanner(
                                    proposal = sleepScheduleShiftProposal,
                                    onAccept = { onAcceptSleepScheduleShift(sleepScheduleShiftProposal) },
                                    onDismiss = onDismissSleepScheduleShift
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val (finalBed, finalWake) = SmartAssistantCodecs.resolveLastNightSleepInterval(
                                            bedHour = bedHour,
                                            bedMinute = bedMinute,
                                            wakeHour = wakeHour,
                                            wakeMinute = wakeMinute,
                                            nowMillis = System.currentTimeMillis(),
                                            zoneId = zoneId
                                        )
                                        onLogSleep(finalBed, finalWake)
                                    },
                                    enabled = isValidSleep,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = onAccent
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_save_sleep_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isValidSleep) "Confirm $compactDur" else "Confirm Sleep",
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        maxLines = 1
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSnoozeUntil(System.currentTimeMillis() + quickSnoozeMins * 60_000L)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_not_yet_btn")
                                ) {
                                    Text(
                                        text = "Later · ${quickSnoozeMins}m",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = NeuroFlowThemeV2Colors.TextPrimary,
                                        maxLines = 1
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        timeValidationError = null
                                        step = CheckInPromptStep.PICK_FUTURE_TIME
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_remind_later_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = null,
                                        tint = NeuroFlowThemeV2Colors.TextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Remind later",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                                TextButton(
                                    onClick = onSkipToday,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_skip_btn")
                                ) {
                                    Text(
                                        text = type.skipLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                            }
                        } else {
                            // Step 1: Clear Yes (opens past-time chips: Just now, 15m, 30m, 1h, 2h, Exact time) vs Not yet snooze
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        selectedPastMillis = System.currentTimeMillis()
                                        selectedPastChipIndex = 0
                                        timeValidationError = null
                                        step = CheckInPromptStep.PICK_PAST_TIME
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = onAccent
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_yes_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = type.primaryYesLabel,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSnoozeUntil(System.currentTimeMillis() + quickSnoozeMins * 60_000L)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_not_yet_btn")
                                ) {
                                    Text(
                                        text = "Not yet · ${quickSnoozeMins}m",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = NeuroFlowThemeV2Colors.TextPrimary,
                                        maxLines = 1
                                    )
                                }
                            }

                            // Clean 2-action utility footer: Remind later · Skip
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        timeValidationError = null
                                        step = CheckInPromptStep.PICK_FUTURE_TIME
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_remind_later_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = null,
                                        tint = NeuroFlowThemeV2Colors.TextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Remind later",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                                TextButton(
                                    onClick = onSkipToday,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_skip_btn")
                                ) {
                                    Text(
                                        text = type.skipLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    CheckInPromptStep.PICK_PAST_TIME -> {
                        if (type == CheckInLogType.SLEEP_RECAP) {
                            val freshNow = System.currentTimeMillis()
                            val (bedMillis, wakeMillis) = SmartAssistantCodecs.resolveLastNightSleepInterval(
                                bedHour = bedHour,
                                bedMinute = bedMinute,
                                wakeHour = wakeHour,
                                wakeMinute = wakeMinute,
                                nowMillis = freshNow,
                                zoneId = zoneId
                            )
                            val durationMinutes = ((wakeMillis - bedMillis) / 60_000L).toInt()
                            val isValidSleep = durationMinutes in 15..SleepPressureRepository.MAX_SLEEP_LOG_DURATION_MINUTES

                            if (activeDetectedSleep != null) {
                                SleepDetectionEvidencePill(detectedSleep = activeDetectedSleep)
                            }

                            SleepIntervalEditorBlock(
                                bedHour = bedHour,
                                bedMinute = bedMinute,
                                wakeHour = wakeHour,
                                wakeMinute = wakeMinute,
                                bedMillis = bedMillis,
                                wakeMillis = wakeMillis,
                                durationMinutes = durationMinutes,
                                isValidSleep = isValidSleep,
                                zoneId = zoneId,
                                onPickBedtime = { activeSleepPicker = SleepTimePickerTarget.BEDTIME },
                                onPickWakeTime = { activeSleepPicker = SleepTimePickerTarget.WAKE_TIME }
                            )

                            if (sleepScheduleShiftProposal != null) {
                                SleepScheduleShiftBanner(
                                    proposal = sleepScheduleShiftProposal,
                                    onAccept = { onAcceptSleepScheduleShift(sleepScheduleShiftProposal) },
                                    onDismiss = onDismissSleepScheduleShift
                                )
                            }

                            Button(
                                onClick = {
                                    val (finalBed, finalWake) = SmartAssistantCodecs.resolveLastNightSleepInterval(
                                        bedHour = bedHour,
                                        bedMinute = bedMinute,
                                        wakeHour = wakeHour,
                                        wakeMinute = wakeMinute,
                                        nowMillis = System.currentTimeMillis(),
                                        zoneId = zoneId
                                    )
                                    onLogSleep(finalBed, finalWake)
                                },
                                enabled = isValidSleep,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = onAccent
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("checkin_save_sleep_btn")
                            ) {
                                Text(
                                    text = "Save Sleep Log",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            val chipColors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.22f),
                                selectedLabelColor = accent,
                                containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                labelColor = NeuroFlowThemeV2Colors.TextSecondary
                            )

                            // 1. Wrapping past-time chip grid: all options immediately visible (no hidden horizontal scroll)
                            Text(
                                text = "When?",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextSecondary
                            )
                            val timePresets = SmartAssistantCodecs.DEFAULT_PAST_TIME_PRESETS
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                timePresets.forEachIndexed { idx, preset ->
                                    val isChipSelected = selectedPastChipIndex == idx
                                    FilterChip(
                                        selected = isChipSelected,
                                        onClick = {
                                            selectedPastChipIndex = idx
                                            selectedPastMillis = System.currentTimeMillis() - preset.offsetMillis
                                            timeValidationError = null
                                        },
                                        label = {
                                            Text(
                                                text = preset.label,
                                                fontSize = 12.sp,
                                                fontWeight = if (isChipSelected) FontWeight.Bold else FontWeight.SemiBold
                                            )
                                        },
                                        colors = chipColors,
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isChipSelected,
                                            borderColor = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f),
                                            selectedBorderColor = accent
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("checkin_past_chip_$idx")
                                    )
                                }
                                val isExactSelected = selectedPastChipIndex == -1
                                OutlinedButton(
                                    onClick = {
                                        exactPickerIsFuture = false
                                        showExactTimePicker = true
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isExactSelected) accent else NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.75f)
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (isExactSelected) accent.copy(alpha = 0.16f) else Color.Transparent,
                                        contentColor = if (isExactSelected) accent else NeuroFlowThemeV2Colors.TextPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("checkin_pick_exact_time_btn")
                                ) {
                                    Icon(Icons.Default.AccessTime, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isExactSelected) {
                                            SmartAssistantCodecs.formatTimestampShort(selectedPastMillis, zoneId)
                                        } else {
                                            "Exact time"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = if (isExactSelected) FontWeight.Bold else FontWeight.SemiBold
                                    )
                                }
                            }

                            // 2. Optional intensity or stimulant subtype selector
                            if (type.supportsIntensity) {
                                val detailTitle = if (type == CheckInLogType.WORKOUT) "Intensity" else "Portion"
                                val options = if (type == CheckInLogType.WORKOUT) {
                                    listOf("Light", "Normal", "Intense")
                                } else {
                                    listOf("Light", "Normal", "Heavy")
                                }
                                Text(
                                    text = detailTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    options.forEach { opt ->
                                        val isOptSelected = selectedDetail == opt
                                        FilterChip(
                                            selected = isOptSelected,
                                            onClick = { selectedDetail = opt },
                                            label = {
                                                Text(
                                                    opt,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (isOptSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            },
                                            colors = chipColors,
                                            border = FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = isOptSelected,
                                                borderColor = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f),
                                                selectedBorderColor = accent
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            } else if (type.supportsStimulantSubtype) {
                                Text(
                                    text = "Type",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    listOf("Coffee", "Tea", "Med IR", "Med XR").forEach { opt ->
                                        val isOptSelected = selectedDetail == opt
                                        FilterChip(
                                            selected = isOptSelected,
                                            onClick = { selectedDetail = opt },
                                            label = {
                                                Text(
                                                    opt,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (isOptSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            },
                                            colors = chipColors,
                                            border = FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = isOptSelected,
                                                borderColor = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f),
                                                selectedBorderColor = accent
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            // 3. Optional duration selector for Nap & Workout
                            if (type.supportsDuration) {
                                val durationOptions = if (type == CheckInLogType.NAP) {
                                    listOf(15, 20, 30, 45, 60)
                                } else {
                                    listOf(20, 30, 45, 60)
                                }
                                Text(
                                    text = "Length",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    durationOptions.forEach { mins ->
                                        val isDurSelected = selectedDurationMinutes == mins
                                        FilterChip(
                                            selected = isDurSelected,
                                            onClick = { selectedDurationMinutes = mins },
                                            label = {
                                                Text(
                                                    "${mins}m",
                                                    fontSize = 12.sp,
                                                    fontWeight = if (isDurSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            },
                                            colors = chipColors,
                                            border = FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = isDurSelected,
                                                borderColor = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f),
                                                selectedBorderColor = accent
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            timeValidationError?.let { errorMsg ->
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.RoseCoral,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            val previewTimestampMillis = SmartAssistantCodecs.resolvePastCheckInTimestampMillis(
                                selectedChipIndex = selectedPastChipIndex,
                                customPastMillis = selectedPastMillis,
                                nowMillis = System.currentTimeMillis()
                            )
                            val confirmLabel = SmartAssistantCodecs.formatCheckInConfirmLabel(
                                type = type,
                                selectedChipIndex = selectedPastChipIndex,
                                resolvedMillis = previewTimestampMillis,
                                zoneId = zoneId
                            )
                            Button(
                                onClick = {
                                    val tsToSave = SmartAssistantCodecs.resolvePastCheckInTimestampMillis(
                                        selectedChipIndex = selectedPastChipIndex,
                                        customPastMillis = selectedPastMillis,
                                        nowMillis = System.currentTimeMillis()
                                    )
                                    onLogAtTime(
                                        tsToSave,
                                        selectedDetail,
                                        if (type.supportsDuration) selectedDurationMinutes else null
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = onAccent
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("checkin_confirm_log_btn")
                            ) {
                                Text(
                                    text = confirmLabel,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (initialStep == 1) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(
                                    onClick = {
                                        timeValidationError = null
                                        step = CheckInPromptStep.PICK_FUTURE_TIME
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Remind later", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextSecondary)
                                }
                                if (existingLoggedMillis != null && onRemoveLog != null) {
                                    TextButton(
                                        onClick = onRemoveLog,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("checkin_remove_log_btn")
                                    ) {
                                        Text(
                                            "Remove log",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = NeuroFlowThemeV2Colors.RoseCoral
                                        )
                                    }
                                } else {
                                    TextButton(
                                        onClick = onSkipToday,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text(type.skipLabel, fontSize = 12.sp, color = NeuroFlowThemeV2Colors.RoseCoral)
                                    }
                                }
                            }
                        }
                    }

                    CheckInPromptStep.PICK_FUTURE_TIME -> {
                        val snoozePills = listOf(
                            "In 15m" to 15 * 60_000L,
                            "In 30m" to 30 * 60_000L,
                            "In 1h" to 60 * 60_000L,
                            "In 2h" to 120 * 60_000L
                        )
                        Text(
                            text = "When should I check back in?",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            snoozePills.forEach { (label, delayMs) ->
                                FilledTonalButton(
                                    onClick = { onSnoozeUntil(System.currentTimeMillis() + delayMs) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = accent.copy(alpha = 0.16f),
                                        contentColor = accent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    exactPickerIsFuture = true
                                    showExactTimePicker = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.75f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("checkin_pick_future_time_btn")
                            ) {
                                Icon(Icons.Default.AccessTime, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Exact time", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        timeValidationError?.let { errorMsg ->
                            Text(
                                text = errorMsg,
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.RoseCoral,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    // Dedicated Bedtime / Wake Time M3 TimePicker dialog
    activeSleepPicker?.let { target ->
        val initialH = if (target == SleepTimePickerTarget.BEDTIME) bedHour else wakeHour
        val initialM = if (target == SleepTimePickerTarget.BEDTIME) bedMinute else wakeMinute
        val timePickerState = rememberTimePickerState(
            initialHour = initialH,
            initialMinute = initialM
        )
        AlertDialog(
            onDismissRequest = { activeSleepPicker = null },
            title = {
                Text(
                    text = if (target == SleepTimePickerTarget.BEDTIME) {
                        "When did you go to sleep?"
                    } else {
                        "When did you wake up?"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = timePickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (target == SleepTimePickerTarget.BEDTIME) {
                            bedHour = timePickerState.hour
                            bedMinute = timePickerState.minute
                        } else {
                            wakeHour = timePickerState.hour
                            wakeMinute = timePickerState.minute
                        }
                        activeSleepPicker = null
                    }
                ) {
                    Text("Set Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { activeSleepPicker = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Non-sleep exact clock TimePicker dialog (past log time or future reminder)
    if (showExactTimePicker) {
        val freshNowMillis = System.currentTimeMillis()
        val seedMillis = if (exactPickerIsFuture) {
            freshNowMillis + 60 * 60_000L
        } else {
            selectedPastMillis
        }
        val seedZdt = Instant.ofEpochMilli(seedMillis).atZone(zoneId)
        val timePickerState = rememberTimePickerState(
            initialHour = seedZdt.hour,
            initialMinute = seedZdt.minute
        )
        AlertDialog(
            onDismissRequest = { showExactTimePicker = false },
            title = {
                Text(
                    text = if (exactPickerIsFuture) "Remind me at..." else type.pastTimeQuestion,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TimePicker(state = timePickerState)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val confirmNow = System.currentTimeMillis()
                        val todayDate = Instant.ofEpochMilli(confirmNow).atZone(zoneId).toLocalDate()
                        val pickedTime = LocalTime.of(timePickerState.hour, timePickerState.minute)
                        val pickedMillis = todayDate.atTime(pickedTime).atZone(zoneId).toInstant().toEpochMilli()
                        showExactTimePicker = false
                        if (exactPickerIsFuture) {
                            if (pickedMillis <= confirmNow + 2 * 60_000L) {
                                timeValidationError = "Pick a time later today to set a reminder."
                            } else {
                                timeValidationError = null
                                onSnoozeUntil(pickedMillis)
                            }
                        } else {
                            if (pickedMillis > confirmNow + 60_000L) {
                                timeValidationError = "That time hasn't happened yet — pick an earlier time or go back to tap Remind later."
                            } else {
                                selectedPastMillis = pickedMillis
                                selectedPastChipIndex = -1
                                timeValidationError = null
                            }
                        }
                    }
                ) {
                    Text(if (exactPickerIsFuture) "Set Reminder" else "Use Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExactTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SleepDetectionEvidencePill(
    detectedSleep: DetectedOvernightSleep,
    modifier: Modifier = Modifier
) {
    val pillAccent = NeuroFlowThemeV2Colors.BioMint
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = pillAccent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("checkin_sleep_detected_pill")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PhoneAndroid,
                contentDescription = "Detected from phone rest",
                tint = pillAccent,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detectedSleep.evidencePill,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = pillAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = detectedSleep.evidenceSummary,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SleepScheduleShiftBanner(
    proposal: SleepScheduleShiftProposal,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bannerAccent = NeuroFlowPaletteV2.ReboundCyan
    val onBannerAccent = NeuroFlowPaletteV2.onAccentColor(bannerAccent)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bannerAccent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, bannerAccent.copy(alpha = 0.32f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("sleep_schedule_shift_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = "Sleep schedule shift suggestion",
                    tint = bannerAccent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "SCHEDULE DRIFT · ${proposal.shiftedNightCount} NIGHTS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = bannerAccent
                )
            }
            Text(
                text = proposal.summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onAccept,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = bannerAccent,
                        contentColor = onBannerAccent
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .heightIn(min = 48.dp)
                        .testTag("sleep_shift_accept_btn")
                ) {
                    Text(
                        text = "Update Schedule",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 48.dp)
                        .testTag("sleep_shift_dismiss_btn")
                ) {
                    Text(
                        text = "Keep Current",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SleepIntervalEditorBlock(
    bedHour: Int,
    bedMinute: Int,
    wakeHour: Int,
    wakeMinute: Int,
    bedMillis: Long,
    wakeMillis: Long,
    durationMinutes: Int,
    isValidSleep: Boolean,
    zoneId: ZoneId,
    onPickBedtime: () -> Unit,
    onPickWakeTime: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SleepTimeSelectorTile(
            label = "Bedtime",
            formattedTime = SmartAssistantCodecs.formatMinuteOfDay(bedHour * 60 + bedMinute),
            icon = Icons.Default.Bedtime,
            accentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
            onClick = onPickBedtime,
            modifier = Modifier
                .weight(1f)
                .testTag("checkin_sleep_bedtime_btn")
        )
        SleepTimeSelectorTile(
            label = "Wake Time",
            formattedTime = SmartAssistantCodecs.formatMinuteOfDay(wakeHour * 60 + wakeMinute),
            icon = Icons.Default.WbSunny,
            accentColor = NeuroFlowThemeV2Colors.WarmAmber,
            onClick = onPickWakeTime,
            modifier = Modifier
                .weight(1f)
                .testTag("checkin_sleep_waketime_btn")
        )
    }

    val bedLabel = SmartAssistantCodecs.formatTimestampShort(bedMillis, zoneId)
    val wakeLabel = SmartAssistantCodecs.formatTimestampShort(wakeMillis, zoneId)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (isValidSleep) {
            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.12f)
        } else {
            NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.14f)
        },
        border = BorderStroke(
            1.dp,
            if (isValidSleep) {
                NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.35f)
            } else {
                NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.45f)
            }
        )
    ) {
        Text(
            text = if (isValidSleep) {
                "Last night · $bedLabel → $wakeLabel (${SmartAssistantCodecs.formatDurationCompact(durationMinutes)})"
            } else {
                "Sleep duration must be between 15m and 16h — adjust bedtime or wake time."
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = if (isValidSleep) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.RoseCoral
        )
    }
}

@Composable
private fun SleepTimeSelectorTile(
    label: String,
    formattedTime: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
            Text(
                text = formattedTime,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
        }
    }
}

@Composable
fun WellnessNudgePopupCard(
    nudge: WellnessNudgeProposal,
    onDrinkWater: () -> Unit,
    onOpenEasyWins: () -> Unit,
    onDismissLater: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (nudge.type) {
        WellnessNudgeType.HYDRATION, WellnessNudgeType.LONG_FOCUS_BREAK -> NeuroFlowPaletteV2.ReboundCyan
        WellnessNudgeType.LOW_ENERGY_REST, WellnessNudgeType.CRASH_EASY_WIN -> NeuroFlowThemeV2Colors.WarmAmber
    }

    UnifiedAssistantPopupCard(
        eyebrow = "ENERGY & FOCUS CARE",
        title = nudge.title,
        accentColor = accent,
        badgeEmoji = nudge.emoji,
        subtitle = nudge.message,
        onClose = onDismissLater,
        closeContentDescription = "Dismiss wellness nudge",
        cardTestTag = "wellness_nudge_popup_card",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (nudge.type == WellnessNudgeType.CRASH_EASY_WIN) {
                        onOpenEasyWins()
                        onDismissLater()
                    } else {
                        onDrinkWater()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = NeuroFlowPaletteV2.onAccentColor(accent)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Text(nudge.primaryActionLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = {
                    when (nudge.type) {
                        WellnessNudgeType.CRASH_EASY_WIN -> onDrinkWater()
                        WellnessNudgeType.LOW_ENERGY_REST -> {
                            onOpenEasyWins()
                            onDismissLater()
                        }
                        else -> onDismissLater()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    nudge.secondaryActionLabel,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun BurnoutRestCheckInCard(
    proposal: RestCheckInProposal,
    onLogRestBreak: (Int) -> Unit,
    onStartBreakTimer: (Int) -> Unit,
    onNotYet: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDurationPicker by remember(proposal.title, proposal.riskState.unbrokenLoadMinutes) {
        mutableStateOf(false)
    }
    val accent = if (proposal.riskState.riskLevel == BurnoutRiskLevel.HIGH) {
        NeuroFlowPaletteV2.RecoveryRose
    } else {
        NeuroFlowThemeV2Colors.WarmAmber
    }
    val restAccent = NeuroFlowPaletteV2.OptimalEmerald
    val loadPill = if (proposal.riskState.unbrokenLoadMinutes > 0) {
        "${proposal.riskState.unbrokenLoadMinutes}M LOAD"
    } else {
        null
    }

    UnifiedAssistantPopupCard(
        eyebrow = "BURNOUT GUARD",
        title = proposal.title,
        accentColor = accent,
        badgeIcon = Icons.Default.SelfImprovement,
        contextPillText = loadPill,
        subtitle = proposal.message,
        onClose = onNotYet,
        closeContentDescription = "Ask again in ${proposal.followUpMinutes} minutes",
        cardTestTag = "burnout_rest_checkin_card",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { showDurationPicker = !showDurationPicker },
                colors = ButtonDefaults.buttonColors(
                    containerColor = restAccent,
                    contentColor = NeuroFlowPaletteV2.onAccentColor(restAccent)
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("rest_checkin_yes_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text("Yes, I rested", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
            }

            OutlinedButton(
                onClick = { onStartBreakTimer(proposal.recommendedRestMinutes) },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, restAccent.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = restAccent),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("rest_checkin_timer_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Timer,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    "Start ${proposal.recommendedRestMinutes}m Break",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1
                )
            }
        }

        AnimatedVisibility(visible = showDurationPicker) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Tap how long you rested to log & reset burnout load:",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5, 10, 15, 20, 30).forEach { mins ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = restAccent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, restAccent.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("rest_duration_chip_$mins")
                                .clickable { onLogRestBreak(mins) }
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
                                    color = restAccent
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = onNotYet,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("rest_checkin_not_yet_button")
            ) {
                Text(
                    text = "Not yet · ask in ${proposal.followUpMinutes}m",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
fun ActiveBreakTimerPill(
    timer: ActiveBreakTimerState,
    onTogglePause: () -> Unit,
    onFinishEarly: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val mins = timer.remainingSeconds / 60
    val secs = timer.remainingSeconds % 60
    val timeText = String.format(Locale.US, "%02d:%02d", mins, secs)
    val accent = NeuroFlowPaletteV2.OptimalEmerald

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .testTag("active_break_timer_pill"),
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        tonalElevation = 8.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.25.dp, accent.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(if (timer.isPaused) NeuroFlowThemeV2Colors.WarmAmber else accent, CircleShape)
                )
                Column {
                    Text(
                        text = if (timer.isPaused) "BREAK PAUSED" else "RECHARGE BREAK TIMER",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = accent,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = "$timeText remaining",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onTogglePause,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("break_timer_pause_button")
                ) {
                    Icon(
                        imageVector = if (timer.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (timer.isPaused) "Resume break timer" else "Pause break timer",
                        tint = accent
                    )
                }
                FilledTonalButton(
                    onClick = onFinishEarly,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = accent.copy(alpha = 0.2f),
                        contentColor = accent
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("break_timer_finish_button")
                ) {
                    Text("Log ✓", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("break_timer_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel break timer",
                        tint = NeuroFlowThemeV2Colors.TextTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun EnergyBoosterNudgeCard(
    proposal: com.neuroflow.app.domain.assistant.EnergyBoosterNudgeProposal,
    onCompleteBooster: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit,
    onStartTimer: (Int) -> Unit,
    onSnoozeLater: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rec = proposal.recommendation
    val emerald = NeuroFlowPaletteV2.OptimalEmerald

    UnifiedAssistantPopupCard(
        eyebrow = "ENERGY COACH",
        title = proposal.headline,
        accentColor = emerald,
        badgeEmoji = rec.emoji,
        contextPillText = rec.boostBadgeLabel,
        subtitle = proposal.body,
        onClose = onSnoozeLater,
        closeContentDescription = "Snooze energy suggestion",
        cardTestTag = "energy_booster_nudge_card",
        closeTestTag = "energy_booster_nudge_dismiss_btn",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { onCompleteBooster(rec) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = emerald,
                    contentColor = NeuroFlowPaletteV2.onAccentColor(emerald)
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("energy_booster_nudge_done_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Log ${rec.title}",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp,
                    maxLines = 1
                )
            }

            if (rec.supportsTimer) {
                FilledTonalButton(
                    onClick = { onStartTimer(rec.durationMinutes) },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = emerald.copy(alpha = 0.16f),
                        contentColor = emerald
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("energy_booster_nudge_timer_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("${rec.durationMinutes}m", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            } else {
                OutlinedButton(
                    onClick = onSnoozeLater,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("energy_booster_nudge_later_btn")
                ) {
                    Text(
                        text = "Later",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun ProtectedSlotConfirmationCard(
    item: PendingProtectedSlotItem,
    onConfirm: (PendingProtectedSlotItem) -> Unit,
    onAdjust: (PendingProtectedSlotItem) -> Unit,
    onSkip: (PendingProtectedSlotItem) -> Unit,
    onSnooze: (PendingProtectedSlotItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val zoneId = remember { ZoneId.systemDefault() }
    val fmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    val startStr = remember(item.startMillis) { Instant.ofEpochMilli(item.startMillis).atZone(zoneId).format(fmt) }
    val endStr = remember(item.endMillis) { Instant.ofEpochMilli(item.endMillis).atZone(zoneId).format(fmt) }
    val accent = when (item.mappedBucket) {
        TimeBucket.DEEP_FOCUS -> NeuroFlowThemeV2Colors.ElectricIndigo
        TimeBucket.SLEEP_RECOVERY -> NeuroFlowThemeV2Colors.DeepViolet
        TimeBucket.LIFE_ROUTINE -> NeuroFlowThemeV2Colors.BioMint
        TimeBucket.WASTED_LEAK -> NeuroFlowThemeV2Colors.PulseCoral
        TimeBucket.INVISIBLE -> NeuroFlowThemeV2Colors.TextSecondary
    }
    val slotTitle = item.slot.label.ifBlank { item.mappedBucket.displayName }

    UnifiedAssistantPopupCard(
        eyebrow = "PROTECTED SLOT",
        title = "Did you complete $slotTitle?",
        accentColor = accent,
        badgeIcon = Icons.Default.Schedule,
        contextPillText = formatDurationBrief(item.slot.durationMinutes),
        subtitle = "$startStr – $endStr · logs as ${item.mappedBucket.displayName}",
        onClose = { onSnooze(item) },
        closeContentDescription = "Dismiss slot confirmation",
        cardTestTag = "protected_slot_confirmation_card",
        closeTestTag = "protected_slot_dismiss_btn",
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onConfirm(item) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = NeuroFlowPaletteV2.onAccentColor(accent)
                ),
                modifier = Modifier
                    .weight(1.25f)
                    .heightIn(min = 48.dp)
                    .testTag("protected_slot_confirm_btn")
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Yes, Log It", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = { onAdjust(item) },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .weight(0.9f)
                    .heightIn(min = 48.dp)
                    .testTag("protected_slot_adjust_btn")
            ) {
                Text("Adjust", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = NeuroFlowThemeV2Colors.TextPrimary)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = { onSkip(item) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("protected_slot_skip_btn")
            ) {
                Text(
                    text = "Skip today",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartGapCatchUpCard(
    guess: SmartGapGuess,
    isEveningWrapUp: Boolean,
    onQuickLog: (SmartGapGuess, TimeBucket, String, String) -> Unit,
    onEditSplit: (SmartGapGuess) -> Unit,
    onLeaveInvisible: (SmartGapGuess) -> Unit,
    onDismiss: (SmartGapGuess) -> Unit,
    modifier: Modifier = Modifier
) {
    val zoneId = remember { ZoneId.systemDefault() }
    val fmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    val startStr = remember(guess.gapStartMillis) { Instant.ofEpochMilli(guess.gapStartMillis).atZone(zoneId).format(fmt) }
    val endStr = remember(guess.gapEndMillis) { Instant.ofEpochMilli(guess.gapEndMillis).atZone(zoneId).format(fmt) }
    val accent = when (guess.suggestedBucket) {
        TimeBucket.DEEP_FOCUS -> NeuroFlowThemeV2Colors.ElectricIndigo
        TimeBucket.SLEEP_RECOVERY -> NeuroFlowThemeV2Colors.DeepViolet
        TimeBucket.LIFE_ROUTINE -> NeuroFlowThemeV2Colors.BioMint
        TimeBucket.WASTED_LEAK -> NeuroFlowThemeV2Colors.PulseCoral
        TimeBucket.INVISIBLE -> NeuroFlowThemeV2Colors.ElectricIndigo
    }

    UnifiedAssistantPopupCard(
        eyebrow = if (isEveningWrapUp) "EVENING WRAP-UP" else "TIME CATCH-UP",
        title = if (isEveningWrapUp) {
            "Tag your ${formatDurationBrief(guess.durationMinutes)} unlogged gap?"
        } else {
            "You were away ${formatDurationBrief(guess.durationMinutes)} ($startStr – $endStr)"
        },
        accentColor = accent,
        badgeIcon = Icons.Default.AccessTime,
        contextPillText = formatDurationBrief(guess.durationMinutes),
        subtitle = guess.reason.ifBlank { "1-tap to keep your time ledger accurate, or leave invisible." },
        onClose = { onDismiss(guess) },
        closeContentDescription = "Dismiss gap catch-up",
        cardTestTag = "smart_gap_catchup_card",
        closeTestTag = "smart_gap_dismiss_btn",
        modifier = modifier
    ) {
        // Primary 1-tap smart suggestion
        Button(
            onClick = {
                onQuickLog(guess, guess.suggestedBucket, guess.suggestedLabel, guess.suggestedSubtype)
            },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = NeuroFlowPaletteV2.onAccentColor(accent)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("smart_gap_primary_btn")
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Log as ${guess.suggestedLabel}",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Quick alternative category chips
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (guess.suggestedBucket != TimeBucket.DEEP_FOCUS) {
                OutlinedButton(
                    onClick = { onQuickLog(guess, TimeBucket.DEEP_FOCUS, "Work / Study", "STANDALONE_FOCUS") },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Work / Study", fontSize = 12.sp) }
            }
            if (guess.suggestedBucket != TimeBucket.LIFE_ROUTINE) {
                OutlinedButton(
                    onClick = { onQuickLog(guess, TimeBucket.LIFE_ROUTINE, "Life & Routine", "CUSTOM") },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Life / Routine", fontSize = 12.sp) }
            }
            if (guess.suggestedBucket != TimeBucket.SLEEP_RECOVERY) {
                OutlinedButton(
                    onClick = { onQuickLog(guess, TimeBucket.SLEEP_RECOVERY, "Rest / Nap", "NAP") },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Rest / Nap", fontSize = 12.sp) }
            }
            if (guess.suggestedBucket != TimeBucket.WASTED_LEAK) {
                OutlinedButton(
                    onClick = { onQuickLog(guess, TimeBucket.WASTED_LEAK, "Leak / Off-Track", "SCROLLING") },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Leak", fontSize = 12.sp) }
            }
            OutlinedButton(
                onClick = { onEditSplit(guess) },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("smart_gap_edit_btn")
            ) { Text("Edit / Split…", fontSize = 12.sp) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = { onLeaveInvisible(guess) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("smart_gap_leave_invisible_btn")
            ) {
                Text(
                    text = if (isEveningWrapUp) "Done for today" else "Leave invisible",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }
    }
}

@Composable
fun MissedCheckInsCatchUpCard(
    proposal: MissedCheckInsProposal,
    onQuickLogItem: (MissedCheckInItem) -> Unit,
    onEditItemTime: (MissedCheckInItem) -> Unit,
    onSkipItem: (CheckInLogType) -> Unit,
    onSnoozeAll: (List<CheckInLogType>) -> Unit,
    onSkipAll: (List<CheckInLogType>) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = NeuroFlowThemeV2Colors.WarmAmber
    val count = proposal.items.size
    val title = if (count == 1) {
        "Did you log ${proposal.items.first().type.displayName.lowercase()}?"
    } else {
        "Forgot to log $count bio items earlier?"
    }
    val allTypes = remember(proposal) { proposal.items.map { it.type } }

    UnifiedAssistantPopupCard(
        eyebrow = "MISSED BIO LOGS",
        title = title,
        accentColor = accent,
        badgeIcon = Icons.Default.Schedule,
        contextPillText = if (proposal.isFollowUp) "FOLLOW-UP" else "$count PENDING",
        subtitle = "1 tap logs at its usual time, tap clock to adjust, or ✕ if skipped.",
        onClose = { onSnoozeAll(allTypes) },
        closeContentDescription = "Remind later about missed bio logs",
        cardTestTag = "missed_checkins_catchup_card",
        closeTestTag = "missed_checkins_dismiss_btn",
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 228.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            proposal.items.forEach { item ->
                val itemAccent = checkInSemanticAccent(item.type)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("missed_checkin_row_${item.type.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = item.type.emoji, fontSize = 18.sp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.type.displayName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = NeuroFlowThemeV2Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.scheduledTimeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowThemeV2Colors.TextTertiary,
                                    maxLines = 1
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { onQuickLogItem(item) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = itemAccent.copy(alpha = 0.16f),
                                    contentColor = itemAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("missed_checkin_log_${item.type.name.lowercase()}")
                            ) {
                                Text("Log", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            IconButton(
                                onClick = { onEditItemTime(item) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("missed_checkin_time_${item.type.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccessTime,
                                    contentDescription = "Adjust ${item.type.displayName} time",
                                    tint = NeuroFlowThemeV2Colors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onSkipItem(item.type) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("missed_checkin_skip_${item.type.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Skip ${item.type.displayName} today",
                                    tint = NeuroFlowThemeV2Colors.TextTertiary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { onSnoozeAll(allTypes) },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("missed_checkins_later_btn")
            ) {
                Text(
                    text = "Later · ${ProactiveCheckInCoordinator.CATCH_UP_SNOOZE_MINUTES}m",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1
                )
            }
            TextButton(
                onClick = { onSkipAll(allTypes) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("missed_checkins_skip_all_btn")
            ) {
                Text(
                    text = "Skip All",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }
    }
}

@Composable
fun SmartAssistantOverlayHost(
    state: SmartAssistantUiState,
    visible: Boolean,
    onLogCheckIn: (CheckInLogType, Long, String, Int?) -> Unit,
    onLogSleep: (bedtimeMillis: Long, wakeMillis: Long) -> Unit,
    onSnoozeCheckIn: (CheckInLogType, Long) -> Unit,
    onSkipCheckIn: (CheckInLogType) -> Unit,
    onDismissCheckIn: (CheckInLogType) -> Unit,
    onDrinkWater: () -> Unit,
    onOpenEasyWins: () -> Unit,
    onDismissWellnessNudge: () -> Unit,
    modifier: Modifier = Modifier,
    onQuickLogMissedCheckIn: (MissedCheckInItem) -> Unit = {},
    onLogMissedCheckInCustom: (CheckInLogType, Long, String, Int?) -> Unit = { _, _, _, _ -> },
    onLogMissedSleepCustom: (bedtimeMillis: Long, wakeMillis: Long) -> Unit = { _, _ -> },
    onSkipMissedCheckIn: (CheckInLogType) -> Unit = {},
    onSnoozeAllMissedCheckIns: (List<CheckInLogType>) -> Unit = {},
    onSkipAllMissedCheckIns: (List<CheckInLogType>) -> Unit = {},
    onLogRestBreak: (Int) -> Unit = {},
    onStartBreakTimer: (Int) -> Unit = {},
    onSnoozeRestCheckIn: () -> Unit = {},
    onTogglePauseBreakTimer: () -> Unit = {},
    onFinishBreakTimerEarly: () -> Unit = {},
    onCancelBreakTimer: () -> Unit = {},
    onCompleteEnergyBoosterNudge: (com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Unit = {},
    onSnoozeEnergyBoosterNudge: () -> Unit = {},
    onConfirmProtectedSlot: (PendingProtectedSlotItem) -> Unit = {},
    onAdjustProtectedSlot: (PendingProtectedSlotItem) -> Unit = {},
    onSkipProtectedSlot: (PendingProtectedSlotItem) -> Unit = {},
    onSnoozeProtectedSlot: (PendingProtectedSlotItem) -> Unit = {},
    onQuickLogGap: (SmartGapGuess, TimeBucket, String, String, Boolean) -> Unit = { _, _, _, _, _ -> },
    onEditSplitGap: (SmartGapGuess) -> Unit = {},
    onLeaveGapInvisible: (SmartGapGuess, Boolean) -> Unit = { _, _ -> },
    onDismissGapCatchUp: (SmartGapGuess, Boolean) -> Unit = { _, _ -> },
    onStartUrgentTaskFocus: (com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal) -> Unit = {},
    onCompleteUrgentTask: (String) -> Unit = {},
    onRescheduleUrgentTask: (String) -> Unit = {},
    onSnoozeUrgentTask: (com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal) -> Unit = {},
    onActDeferredAlert: (com.neuroflow.app.domain.assistant.DeferredPopupAlert) -> Unit = {},
    onDismissDeferredAlert: (com.neuroflow.app.domain.assistant.DeferredPopupAlert) -> Unit = {},
    onClearDeferredAlerts: () -> Unit = {},
    onAcceptSleepScheduleShift: (SleepScheduleShiftProposal) -> Unit = {},
    onDismissSleepScheduleShift: () -> Unit = {}
) {
    val deferredAlert = state.deferredFocusAlerts.firstOrNull()
    val urgentProposal = state.urgentTaskProposal
    val dueProposal = state.dueCheckInProposal
    val due = dueProposal?.config ?: state.dueCheckIn
    val missedProposal = state.missedCheckInsProposal
    val dueSlot = state.dueProtectedSlot
    val gapCatchUp = state.activeGapCatchUp
    val restCheckIn = state.activeRestCheckIn
    val boosterNudge = state.activeEnergyBoosterNudge
    val nudge = state.activeWellnessNudge
    val hasBreakTimer = state.breakTimer.isActive
    val hasPopupCard = deferredAlert != null || urgentProposal != null || due != null ||
        missedProposal != null || dueSlot != null || gapCatchUp != null ||
        restCheckIn != null || boosterNudge != null || nudge != null
    val hasCard = visible && (hasBreakTimer || hasPopupCard)

    var editingMissedItem by remember(missedProposal) { mutableStateOf<MissedCheckInItem?>(null) }

    AnimatedVisibility(
        visible = hasCard,
        enter = slideInVertically(
            initialOffsetY = { it / 2 },
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
        ) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (hasBreakTimer) {
                ActiveBreakTimerPill(
                    timer = state.breakTimer,
                    onTogglePause = onTogglePauseBreakTimer,
                    onFinishEarly = onFinishBreakTimerEarly,
                    onCancel = onCancelBreakTimer
                )
            }
            if (hasPopupCard) {
                EscalatingPopupContainer(
                    assessment = state.activePopupAssessment,
                    queuedCount = state.queuedPopupCount
                ) {
                    if (deferredAlert != null && !hasBreakTimer) {
                        PostFocusQueueFlushCard(
                            alert = deferredAlert,
                            totalQueuedCount = state.deferredFocusAlerts.size,
                            onActPrimary = { onActDeferredAlert(deferredAlert) },
                            onDismissNext = { onDismissDeferredAlert(deferredAlert) },
                            onClearAll = onClearDeferredAlerts
                        )
                    } else if (urgentProposal != null && !hasBreakTimer &&
                        urgentProposal.assessment.tier == com.neuroflow.app.domain.assistant.PopupEscalationTier.MODAL_TAKEOVER
                    ) {
                        UrgentTaskTakeoverCard(
                            proposal = urgentProposal,
                            onStartFocus = { onStartUrgentTaskFocus(urgentProposal) },
                            onCompleteTask = urgentProposal.task?.let { t -> { onCompleteUrgentTask(t.id) } },
                            onRescheduleOneHour = urgentProposal.task?.let { t -> { onRescheduleUrgentTask(t.id) } },
                            onSnooze = { onSnoozeUrgentTask(urgentProposal) }
                        )
                    } else if (due != null) {
                        SmartCheckInPopupCard(
                            type = due.type,
                            proposal = dueProposal,
                            onLogAtTime = { ts, detail, dur -> onLogCheckIn(due.type, ts, detail, dur) },
                            onLogSleep = onLogSleep,
                            onSnoozeUntil = { target -> onSnoozeCheckIn(due.type, target) },
                            onSkipToday = { onSkipCheckIn(due.type) },
                            onDismiss = { onDismissCheckIn(due.type) },
                            defaultBedHour = state.preferences.sleepHour,
                            defaultWakeHour = state.preferences.wakeUpHour,
                            detectedSleep = if (due.type == CheckInLogType.SLEEP_RECAP) state.detectedOvernightSleep else null,
                            sleepScheduleShiftProposal = if (due.type == CheckInLogType.SLEEP_RECAP) state.sleepScheduleShiftProposal else null,
                            onAcceptSleepScheduleShift = onAcceptSleepScheduleShift,
                            onDismissSleepScheduleShift = onDismissSleepScheduleShift
                        )
                    } else if (urgentProposal != null && !hasBreakTimer) {
                        UrgentTaskTakeoverCard(
                            proposal = urgentProposal,
                            onStartFocus = { onStartUrgentTaskFocus(urgentProposal) },
                            onCompleteTask = urgentProposal.task?.let { t -> { onCompleteUrgentTask(t.id) } },
                            onRescheduleOneHour = urgentProposal.task?.let { t -> { onRescheduleUrgentTask(t.id) } },
                            onSnooze = { onSnoozeUrgentTask(urgentProposal) }
                        )
                    } else if (missedProposal != null && !hasBreakTimer) {
                        val activeEdit = editingMissedItem
                        if (activeEdit != null) {
                            val zoneId = remember { ZoneId.systemDefault() }
                            val nowMs = remember { System.currentTimeMillis() }
                            val suggestedMs = remember(activeEdit, nowMs) {
                                if (activeEdit.type == CheckInLogType.SLEEP_RECAP) {
                                    null
                                } else {
                                    Instant.ofEpochMilli(nowMs)
                                        .atZone(zoneId)
                                        .toLocalDate()
                                        .atTime(
                                            (activeEdit.effectiveStartMinute / 60).coerceIn(0, 23),
                                            (activeEdit.effectiveStartMinute % 60).coerceIn(0, 59)
                                        )
                                        .atZone(zoneId)
                                        .toInstant()
                                        .toEpochMilli()
                                        .coerceAtMost(nowMs)
                                }
                            }
                            SmartCheckInPopupCard(
                                type = activeEdit.type,
                                initialStep = if (activeEdit.type == CheckInLogType.SLEEP_RECAP) 0 else 1,
                                existingLoggedMillis = suggestedMs,
                                onLogAtTime = { ts, detail, dur ->
                                    onLogMissedCheckInCustom(activeEdit.type, ts, detail, dur)
                                    editingMissedItem = null
                                },
                                onLogSleep = { bed, wake ->
                                    onLogMissedSleepCustom(bed, wake)
                                    editingMissedItem = null
                                },
                                onSnoozeUntil = { editingMissedItem = null },
                                onSkipToday = {
                                    onSkipMissedCheckIn(activeEdit.type)
                                    editingMissedItem = null
                                },
                                onDismiss = { editingMissedItem = null },
                                defaultBedHour = state.preferences.sleepHour,
                                defaultWakeHour = state.preferences.wakeUpHour,
                                detectedSleep = if (activeEdit.type == CheckInLogType.SLEEP_RECAP) state.detectedOvernightSleep else null,
                                sleepScheduleShiftProposal = if (activeEdit.type == CheckInLogType.SLEEP_RECAP) state.sleepScheduleShiftProposal else null,
                                onAcceptSleepScheduleShift = onAcceptSleepScheduleShift,
                                onDismissSleepScheduleShift = onDismissSleepScheduleShift
                            )
                        } else {
                            MissedCheckInsCatchUpCard(
                                proposal = missedProposal,
                                onQuickLogItem = onQuickLogMissedCheckIn,
                                onEditItemTime = { item -> editingMissedItem = item },
                                onSkipItem = onSkipMissedCheckIn,
                                onSnoozeAll = onSnoozeAllMissedCheckIns,
                                onSkipAll = onSkipAllMissedCheckIns
                            )
                        }
                    } else if (dueSlot != null && !hasBreakTimer) {
                        ProtectedSlotConfirmationCard(
                            item = dueSlot,
                            onConfirm = onConfirmProtectedSlot,
                            onAdjust = onAdjustProtectedSlot,
                            onSkip = onSkipProtectedSlot,
                            onSnooze = onSnoozeProtectedSlot
                        )
                    } else if (restCheckIn != null && !hasBreakTimer) {
                        BurnoutRestCheckInCard(
                            proposal = restCheckIn,
                            onLogRestBreak = onLogRestBreak,
                            onStartBreakTimer = onStartBreakTimer,
                            onNotYet = onSnoozeRestCheckIn
                        )
                    } else if (gapCatchUp != null && !hasBreakTimer) {
                        SmartGapCatchUpCard(
                            guess = gapCatchUp,
                            isEveningWrapUp = state.isEveningGapWrapUp,
                            onQuickLog = { g, bucket, label, subtype ->
                                onQuickLogGap(g, bucket, label, subtype, state.isEveningGapWrapUp)
                            },
                            onEditSplit = onEditSplitGap,
                            onLeaveInvisible = { g -> onLeaveGapInvisible(g, state.isEveningGapWrapUp) },
                            onDismiss = { g -> onDismissGapCatchUp(g, state.isEveningGapWrapUp) }
                        )
                    } else if (boosterNudge != null && !hasBreakTimer) {
                        EnergyBoosterNudgeCard(
                            proposal = boosterNudge,
                            onCompleteBooster = onCompleteEnergyBoosterNudge,
                            onStartTimer = onStartBreakTimer,
                            onSnoozeLater = onSnoozeEnergyBoosterNudge
                        )
                    } else if (nudge != null && !hasBreakTimer) {
                        WellnessNudgePopupCard(
                            nudge = nudge,
                            onDrinkWater = onDrinkWater,
                            onOpenEasyWins = onOpenEasyWins,
                            onDismissLater = onDismissWellnessNudge
                        )
                    }
                }
            }
        }
    }
}
