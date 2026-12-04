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
    onClearTestStatus: () -> Unit
) {
    val context = LocalContext.current
    var selectedTestCategory by remember { mutableStateOf(NotificationCategory.DEADLINES) }
    var pendingTestAfterGrant by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingTestAfterGrant) {
            onSendTestNotification(selectedTestCategory)
        }
        pendingTestAfterGrant = false
    }

    val activeVibration = NotificationSoundManager.resolveVibrationMode(prefs)
    val deadlinesProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.DEADLINES)
    val focusProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.FOCUS)
    val checkInsProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.CHECK_INS)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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

        // 3. Notification Schedules & Alert Toggles
        SettingsV2GroupHeader("Schedules & Triggers")

        SettingsSection(
            title = "Scheduled Alerts",
            subtitle = "Choose which automated reminders neuroFlow sends"
        ) {
            SettingsToggleRow(
                label = "Daily plan notification",
                description = "Send your top-3 planning notification each morning",
                checked = prefs.dailyPlanNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(dailyPlanNotificationsEnabled = it) }
                }
            )
            if (prefs.dailyPlanNotificationsEnabled) {
                SettingsNumberRow(
                    label = "Daily plan hour",
                    value = prefs.dailyPlanNotificationHour,
                    min = 0,
                    max = 23,
                    formatHour = true
                ) {
                    onUpdatePreferences { p -> p.copy(dailyPlanNotificationHour = it) }
                }
            }

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Streak check notification",
                description = "Warn when your streak is at risk in the evening",
                checked = prefs.streakNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(streakNotificationsEnabled = it) }
                }
            )
            if (prefs.streakNotificationsEnabled) {
                SettingsNumberRow(
                    label = "Streak check hour",
                    value = prefs.streakCheckNotificationHour,
                    min = 0,
                    max = 23,
                    formatHour = true
                ) {
                    onUpdatePreferences { p -> p.copy(streakCheckNotificationHour = it) }
                }
            }

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Autonomy nudge notifications",
                description = "Allow 2-hour nudges for untouched tasks",
                checked = prefs.autonomyNudgeNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(autonomyNudgeNotificationsEnabled = it) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Deadline reminder notifications",
                description = "Allow 15m/30m/1h/1d deadline reminders",
                checked = prefs.deadlineReminderNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(deadlineReminderNotificationsEnabled = it) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Deadline escalation alerts",
                description = "Allow schedule-to-do-first escalation notifications",
                checked = prefs.deadlineEscalationNotificationsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(deadlineEscalationNotificationsEnabled = it) }
                }
            )

            SettingsV2Divider()

            SettingsToggleRow(
                label = "Energy recovery break alerts",
                description = "Notify with a short break suggestion when your predicted energy drops below threshold",
                checked = prefs.energyRecoveryAlertsEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(energyRecoveryAlertsEnabled = it) }
                }
            )
            if (prefs.energyRecoveryAlertsEnabled) {
                Spacer(modifier = Modifier.height(4.dp))
                SettingsToggleRow(
                    label = "Auto-personalize recovery threshold",
                    description = "Adapt the break threshold using your circadian dip floor, sleep pressure, and completion history",
                    checked = prefs.recoveryThresholdAutoPersonalized,
                    onCheckedChange = {
                        onUpdatePreferences { p -> p.copy(recoveryThresholdAutoPersonalized = it) }
                    }
                )
                SettingsNumberRow(
                    label = if (prefs.recoveryThresholdAutoPersonalized) {
                        "Baseline recovery threshold (%)"
                    } else {
                        "Recovery threshold (%)"
                    },
                    value = prefs.recoveryThresholdBasePercent,
                    min = 25,
                    max = 75
                ) {
                    onUpdatePreferences { p -> p.copy(recoveryThresholdBasePercent = it) }
                }
            }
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
