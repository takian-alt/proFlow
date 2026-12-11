package com.neuroflow.app.presentation.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.worker.NotificationCategory
import com.neuroflow.app.worker.NotificationSoundManager
import com.neuroflow.app.worker.NotificationSoundProfile
import com.neuroflow.app.worker.NotificationVibrationMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsNotificationsSubPage(
    prefs: UserPreferences,
    notificationTestStatus: String?,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onPreviewSound: (NotificationSoundProfile) -> Unit,
    onPreviewVibration: (NotificationVibrationMode) -> Unit,
    onSendTestNotification: (NotificationCategory) -> Boolean,
    onSendEscalatedTestNotification: () -> Boolean = { false },
    onSendDuolingoPreviewNotification: (com.neuroflow.app.domain.assistant.DuolingoEscalationStage) -> Boolean = { false },
    onPauseDistractionGuardOffDuty2h: () -> Unit = {},
    onResetDistractionGuardBackoff: () -> Unit = {},
    onOpenDistractingApps: () -> Unit = {},
    onClearTestStatus: () -> Unit
) {
    val context = LocalContext.current
    var selectedTestCategory by remember { mutableStateOf(NotificationCategory.DEADLINES) }
    var pendingTestAfterGrant by remember { mutableStateOf(false) }
    var pendingEscalatedTestAfterGrant by remember { mutableStateOf(false) }
    var pendingDuolingoStageAfterGrant by remember {
        mutableStateOf<com.neuroflow.app.domain.assistant.DuolingoEscalationStage?>(null)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val duolingoStage = pendingDuolingoStageAfterGrant
            if (duolingoStage != null) {
                onSendDuolingoPreviewNotification(duolingoStage)
            } else if (pendingEscalatedTestAfterGrant) {
                onSendEscalatedTestNotification()
            } else if (pendingTestAfterGrant) {
                onSendTestNotification(selectedTestCategory)
            }
        }
        pendingTestAfterGrant = false
        pendingEscalatedTestAfterGrant = false
        pendingDuolingoStageAfterGrant = null
    }

    val activeVibration = NotificationSoundManager.resolveVibrationMode(prefs)
    val deadlinesProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.DEADLINES)
    val focusProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.FOCUS)
    val checkInsProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.CHECK_INS)
    val activePopupMode = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.resolveMode(prefs)
    val habitInsight = remember(prefs.popupHabitTelemetryJson) {
        com.neuroflow.app.domain.assistant.PopupHabitTracker.buildInsightSummary(prefs.popupHabitTelemetryJson)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 0A. Android Signal Readiness (Usage Access, Notifications, Optional Accessibility Boost)
        AndroidSignalReadinessCard(
            onRequestNotificationPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        )

        // 0B. Track 1 — Zero-Nag Distraction Guard (Anti-Anger Safety)
        DistractionGuardSettingsCard(
            prefs = prefs,
            onUpdatePreferences = onUpdatePreferences,
            onPauseOffDuty2h = onPauseDistractionGuardOffDuty2h,
            onResetBackoffAndOffDuty = onResetDistractionGuardBackoff,
            onOpenDistractingApps = onOpenDistractingApps
        )

        // 0C. Track 2 — Duolingo Max Mode for Urgent & Important Tasks
        DuolingoMaxUrgentCard(
            prefs = prefs,
            onUpdatePreferences = onUpdatePreferences,
            onSendDuolingoPreviewNotification = { stage ->
                if (!NotificationSoundManager.hasNotificationPermission(context) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ) {
                    pendingDuolingoStageAfterGrant = stage
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    false
                } else {
                    onSendDuolingoPreviewNotification(stage)
                }
            }
        )

        // 0D. Smart Popup Aggressiveness & Escalation Card
        SettingsV2Card {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.RoseCoral,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Smart Popup Aggressiveness",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = activePopupMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.neuroflow.app.domain.assistant.PopupAggressivenessMode.entries.forEach { mode ->
                    val selected = activePopupMode == mode
                    val modeAccent = when (mode) {
                        com.neuroflow.app.domain.assistant.PopupAggressivenessMode.BALANCED ->
                            NeuroFlowThemeV2Colors.ElectricIndigo
                        com.neuroflow.app.domain.assistant.PopupAggressivenessMode.ASSERTIVE ->
                            NeuroFlowThemeV2Colors.WarmAmber
                        com.neuroflow.app.domain.assistant.PopupAggressivenessMode.RELENTLESS ->
                            NeuroFlowThemeV2Colors.RoseCoral
                    }
                    OutlinedButton(
                        onClick = {
                            onUpdatePreferences { it.copy(popupAggressivenessMode = mode.key) }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("popup_mode_${mode.key.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) modeAccent.copy(alpha = 0.18f) else Color.Transparent,
                            contentColor = if (selected) modeAccent else NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) modeAccent else NeuroFlowThemeV2Colors.SlateBorder
                        )
                    ) {
                        Text(
                            text = mode.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            SettingsV2Divider()

            SettingsToggleRow(
                label = "Modal takeovers",
                description = "Lock critical deadlines, avoided Frogs & repeatedly ignored popups into full-attention modals",
                checked = prefs.popupModalTakeoverEnabled,
                testTag = "toggle_popup_modal_takeover",
                onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(popupModalTakeoverEnabled = enabled) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Sticky critical notifications",
                description = "Pin overdue, streak-at-risk & high-burnout alerts in the shade until acted on or acknowledged",
                checked = prefs.popupStickyCriticalNotificationsEnabled,
                testTag = "toggle_popup_sticky_critical",
                onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(popupStickyCriticalNotificationsEnabled = enabled) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Habit-aware smart timing",
                description = "Learn your response hours to boost timely nudges and silence low-priority noise",
                checked = prefs.popupHabitLearningEnabled,
                testTag = "toggle_popup_habit_learning",
                onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(popupHabitLearningEnabled = enabled) }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoGraph,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = habitInsight,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !NotificationSoundManager.hasNotificationPermission(context)
                    ) {
                        pendingEscalatedTestAfterGrant = true
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onSendEscalatedTestNotification()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("send_escalated_test_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = NeuroFlowThemeV2Colors.RoseCoral
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.NotificationImportant,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Test Escalated Sticky Alert",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 0b. Customizable Stale Alert Decay Rules Card
        val activeFloorPolicy = com.neuroflow.app.domain.assistant.PopupStaleFloorPolicy.fromKey(
            prefs.popupStaleFloorPolicy
        )
        val decayPreview = remember(
            prefs.popupAggressivenessMode,
            prefs.popupStaleDecayEnabled,
            prefs.popupStaleThresholdMinutes,
            prefs.popupStaleDecayRatePerHour,
            prefs.popupStaleFloorPolicy
        ) {
            com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.previewDecayTrajectory(prefs)
        }
        val thresholdPresets = remember { listOf(30, 60, 90, 180, 360) }

        SettingsV2Card {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.TrendingDown,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Stale Alert Decay Rules",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Automatically lower priority for unresolved alerts past your threshold",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SettingsToggleRow(
                label = "Auto-decay stale alerts",
                description = "Drop urgency score & step down escalation tiers once an alert goes stale",
                checked = prefs.popupStaleDecayEnabled,
                testTag = "toggle_popup_stale_decay",
                onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(popupStaleDecayEnabled = enabled) }
                }
            )

            if (prefs.popupStaleDecayEnabled) {
                SettingsV2Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Stale threshold",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "After ${
                                com.neuroflow.app.domain.assistant.PopupIntelligenceEngine
                                    .formatDurationCompactMinutes(prefs.popupStaleThresholdMinutes)
                            }",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.WarmAmber,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("popup_decay_threshold_value")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    thresholdPresets.forEach { presetMins ->
                        val selected = prefs.popupStaleThresholdMinutes == presetMins
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(popupStaleThresholdMinutes = presetMins) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("popup_decay_threshold_$presetMins"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.18f)
                                } else {
                                    Color.Transparent
                                },
                                contentColor = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                } else {
                                    NeuroFlowThemeV2Colors.TextPrimary
                                }
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                } else {
                                    NeuroFlowThemeV2Colors.SlateBorder
                                }
                            )
                        ) {
                            Text(
                                text = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine
                                    .formatDurationCompactMinutes(presetMins),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                Slider(
                    value = prefs.popupStaleThresholdMinutes.coerceIn(15, 360).toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 15f).toInt() * 15).coerceIn(15, 360)
                        onUpdatePreferences { it.copy(popupStaleThresholdMinutes = snapped) }
                    },
                    valueRange = 15f..360f,
                    steps = 22,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("popup_decay_threshold_slider")
                )

                SettingsV2Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Priority decay speed",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "-${prefs.popupStaleDecayRatePerHour} pts/hr",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.ElectricIndigo
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.neuroflow.app.domain.assistant.PopupDecayRatePreset.entries.forEach { preset ->
                        val selected = prefs.popupStaleDecayRatePerHour == preset.pointsPerHour
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences {
                                    it.copy(popupStaleDecayRatePerHour = preset.pointsPerHour)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("popup_decay_rate_${preset.name.lowercase()}"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) {
                                    NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f)
                                } else {
                                    Color.Transparent
                                },
                                contentColor = if (selected) {
                                    NeuroFlowThemeV2Colors.ElectricIndigo
                                } else {
                                    NeuroFlowThemeV2Colors.TextPrimary
                                }
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    NeuroFlowThemeV2Colors.ElectricIndigo
                                } else {
                                    NeuroFlowThemeV2Colors.SlateBorder
                                }
                            )
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = preset.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "-${preset.pointsPerHour}/h",
                                    fontSize = 10.sp,
                                    color = if (selected) {
                                        NeuroFlowThemeV2Colors.ElectricIndigo
                                    } else {
                                        NeuroFlowThemeV2Colors.TextTertiary
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SettingsV2Divider()

                Text(
                    text = "When stale, drop priority to",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = activeFloorPolicy.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    com.neuroflow.app.domain.assistant.PopupStaleFloorPolicy.entries.forEach { policy ->
                        val selected = activeFloorPolicy == policy
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(popupStaleFloorPolicy = policy.key) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("popup_decay_floor_${policy.key.lowercase()}"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.18f)
                                } else {
                                    Color.Transparent
                                },
                                contentColor = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                } else {
                                    NeuroFlowThemeV2Colors.TextPrimary
                                }
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) {
                                    NeuroFlowThemeV2Colors.WarmAmber
                                } else {
                                    NeuroFlowThemeV2Colors.SlateBorder
                                }
                            )
                        ) {
                            Text(
                                text = policy.label,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SettingsV2Divider()

                SettingsToggleRow(
                    label = "Exempt critical deadlines & streaks",
                    description = "Keep overdue deadlines and streak-at-risk alerts at full priority even when stale",
                    checked = prefs.popupStaleDecayExemptCritical,
                    testTag = "toggle_popup_decay_exempt_critical",
                    onCheckedChange = { exempt ->
                        onUpdatePreferences { it.copy(popupStaleDecayExemptCritical = exempt) }
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = decayPreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("popup_decay_preview_text")
                    )
                }
            }
        }

        // 1. Alert Strength, Heads-Up & Live Test Card
        SettingsV2Card {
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
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Alert Strength & Delivery",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "High-loudness chimes, haptics & live test",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsToggleRow(
                label = "Heads-up banners",
                description = "Pop high-priority alerts on screen so deadlines & sprint completions stand out",
                checked = prefs.notificationHeadsUpEnabled,
                testTag = "toggle_notification_heads_up",
                onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(notificationHeadsUpEnabled = enabled) }
                }
            )

            SettingsV2Divider()

            Text(
                text = "Vibration pattern",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = "${activeVibration.label} — ${activeVibration.subtitle}",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NotificationVibrationMode.entries.forEach { mode ->
                    val selected = activeVibration == mode
                    OutlinedButton(
                        onClick = {
                            onUpdatePreferences { it.copy(notificationVibrationMode = mode.key) }
                            onPreviewVibration(mode)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vibration_mode_${mode.key.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selected) {
                                NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f)
                            } else {
                                Color.Transparent
                            },
                            contentColor = if (selected) {
                                NeuroFlowThemeV2Colors.ElectricIndigo
                            } else {
                                NeuroFlowThemeV2Colors.TextPrimary
                            }
                        ),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) {
                                NeuroFlowThemeV2Colors.ElectricIndigo
                            } else {
                                NeuroFlowThemeV2Colors.SlateBorder
                            }
                        )
                    ) {
                        Text(
                            text = mode.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Live Test Notification Panel
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Test real notification",
                        style = MaterialTheme.typography.labelLarge,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Sends a real system alert using the selected channel, chime & vibration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NotificationCategory.entries.forEach { category ->
                            val isSelected = selectedTestCategory == category
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedTestCategory = category
                                    onClearTestStatus()
                                },
                                label = {
                                    Text(
                                        text = category.shortLabel,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .testTag("test_category_${category.key}")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !NotificationSoundManager.hasNotificationPermission(context)
                            ) {
                                pendingTestAfterGrant = true
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                onSendTestNotification(selectedTestCategory)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("send_test_notification_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Campaign,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Send ${selectedTestCategory.shortLabel} Test Notification",
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (!notificationTestStatus.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = notificationTestStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.BioMint,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. Per-Category Sound Pickers
        SettingsV2GroupHeader("Category Sound Profiles · Tap to Preview")

        CategorySoundPickerCard(
            category = NotificationCategory.DEADLINES,
            icon = Icons.Filled.Alarm,
            accentColor = NeuroFlowThemeV2Colors.PulseCoral,
            selectedProfile = deadlinesProfile,
            onSelectAndPreview = { profile ->
                onUpdatePreferences { it.copy(deadlinesSoundProfile = profile.key) }
                onPreviewSound(profile)
            },
            onPreviewCurrent = { onPreviewSound(deadlinesProfile) }
        )

        CategorySoundPickerCard(
            category = NotificationCategory.FOCUS,
            icon = Icons.Filled.Timer,
            accentColor = NeuroFlowThemeV2Colors.ElectricIndigo,
            selectedProfile = focusProfile,
            onSelectAndPreview = { profile ->
                onUpdatePreferences { it.copy(focusSoundProfile = profile.key) }
                onPreviewSound(profile)
            },
            onPreviewCurrent = { onPreviewSound(focusProfile) }
        )

        CategorySoundPickerCard(
            category = NotificationCategory.CHECK_INS,
            icon = Icons.Filled.SelfImprovement,
            accentColor = NeuroFlowThemeV2Colors.BioMint,
            selectedProfile = checkInsProfile,
            onSelectAndPreview = { profile ->
                onUpdatePreferences { it.copy(checkInsSoundProfile = profile.key) }
                onPreviewSound(profile)
            },
            onPreviewCurrent = { onPreviewSound(checkInsProfile) }
        )

        // System Notification Channel Settings link
        SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
            SettingsQuickLinkRow(
                icon = Icons.Filled.Tune,
                iconTint = NeuroFlowThemeV2Colors.SolarAmber,
                title = "Android Notification Settings",
                subtitle = "Inspect system volume, Do Not Disturb bypass & channels",
                testTag = "open_android_notification_settings",
                onClick = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        context.startActivity(intent)
                    }
                }
            )
        }

        // 3. Explicit User Deadlines Only (fixed-time routine nags retired)
        SettingsV2GroupHeader("Explicit Deadlines")

        SettingsSection(
            title = "User-Set Deadlines Only",
            subtitle = "Fixed-time 7 AM / 9 PM and periodic routine nags are retired so alerts stay high-signal"
        ) {
            SettingsToggleRow(
                label = "Deadline reminder notifications",
                description = "Fire explicit 15m/30m/1h/1d reminders you set on tasks & events",
                checked = prefs.deadlineReminderNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(deadlineReminderNotificationsEnabled = it) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Deadline escalation alerts",
                description = "Escalate approaching hard deadlines (uses Duolingo Max tone for Urgent & Important tasks)",
                checked = prefs.deadlineEscalationNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(deadlineEscalationNotificationsEnabled = it) }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategorySoundPickerCard(
    category: NotificationCategory,
    icon: ImageVector,
    accentColor: Color,
    selectedProfile: NotificationSoundProfile,
    onSelectAndPreview: (NotificationSoundProfile) -> Unit,
    onPreviewCurrent: () -> Unit
) {
    SettingsV2Card {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(accentColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = "${selectedProfile.label} · ${selectedProfile.subtitle}",
                    style = MaterialTheme.typography.bodySmall,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onPreviewCurrent,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("preview_sound_${category.key}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = "Preview ${category.displayName} sound",
                    tint = accentColor
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = category.description,
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
        Spacer(modifier = Modifier.height(10.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NotificationSoundProfile.entries.forEach { profile ->
                val isSelected = profile == selectedProfile
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectAndPreview(profile) },
                    label = {
                        Text(
                            text = profile.label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accentColor.copy(alpha = 0.2f),
                        selectedLabelColor = accentColor,
                        selectedLeadingIconColor = accentColor
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = NeuroFlowThemeV2Colors.SlateBorder,
                        selectedBorderColor = accentColor.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("sound_${category.key}_${profile.key.lowercase()}")
                )
            }
        }
    }
}
