package com.neuroflow.app.presentation.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.assistant.DistractionGuardEngine
import com.neuroflow.app.domain.assistant.DistractionTriggerMode
import com.neuroflow.app.domain.assistant.DuolingoEscalationStage
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.feature.hyperfocus.util.AccessibilityUtil
import com.neuroflow.app.feature.hyperfocus.util.HomeRoleUtil
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.worker.EcosystemReliabilityHelper
import com.neuroflow.app.worker.NotificationSoundManager

/**
 * Live Android 12-16+ ecosystem reliability & signal readiness panel:
 * refreshes automatically on ON_RESUME after visiting system permission/role screens.
 */
@Composable
internal fun AndroidSignalReadinessCard(
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasUsageAccess by remember { mutableStateOf(BehavioralSupportService.hasUsagePermission(context)) }
    var hasNotifications by remember { mutableStateOf(NotificationSoundManager.hasNotificationPermission(context)) }
    var hasExactAlarms by remember { mutableStateOf(EcosystemReliabilityHelper.canScheduleExactAlarms(context)) }
    var hasUnrestrictedBattery by remember { mutableStateOf(EcosystemReliabilityHelper.isIgnoringBatteryOptimizations(context)) }
    var hasHomeRole by remember { mutableStateOf(HomeRoleUtil.holdsHomeRole(context)) }
    var hasAccessibility by remember { mutableStateOf(AccessibilityUtil.isAppBlockingServiceEnabled(context)) }

    val homeRoleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasHomeRole = HomeRoleUtil.holdsHomeRole(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsageAccess = BehavioralSupportService.hasUsagePermission(context)
                hasNotifications = NotificationSoundManager.hasNotificationPermission(context)
                hasExactAlarms = EcosystemReliabilityHelper.canScheduleExactAlarms(context)
                hasUnrestrictedBattery = EcosystemReliabilityHelper.isIgnoringBatteryOptimizations(context)
                hasHomeRole = HomeRoleUtil.holdsHomeRole(context)
                hasAccessibility = AccessibilityUtil.isAppBlockingServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val coreReady = hasUsageAccess && hasNotifications && hasExactAlarms && hasUnrestrictedBattery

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
                    .background(
                        (if (coreReady) NeuroFlowThemeV2Colors.BioMint
                        else NeuroFlowThemeV2Colors.WarmAmber).copy(alpha = 0.16f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Radar,
                    contentDescription = null,
                    tint = if (coreReady) NeuroFlowThemeV2Colors.BioMint
                    else NeuroFlowThemeV2Colors.WarmAmber,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Android Ecosystem Readiness",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = "Keeps reminders exact, focus sessions alive & Android 16+ Doze from delaying alerts",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SignalPermissionRow(
            icon = Icons.Filled.QueryStats,
            title = "Usage Access",
            subtitle = if (hasUsageAccess) "Active · Detects distracting app dwell & app-hopping"
            else "Required · Grant Usage Access so NeuroFlow stays silent until distracted",
            isGranted = hasUsageAccess,
            actionLabel = if (hasUsageAccess) "Active" else "Grant",
            testTag = "signal_usage_access_button",
            onAction = { BehavioralSupportService.openUsagePermissionSettings(context) }
        )

        SettingsV2Divider()

        SignalPermissionRow(
            icon = Icons.Filled.NotificationsActive,
            title = "Notifications",
            subtitle = if (hasNotifications) "Active · Delivers distraction taps & urgent deadlines"
            else "Required · Allow notifications to receive rare wake-up alerts",
            isGranted = hasNotifications,
            actionLabel = if (hasNotifications) "Active" else "Allow",
            testTag = "signal_notifications_button",
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    onRequestNotificationPermission()
                } else {
                    runCatching {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        context.startActivity(intent)
                    }
                }
            }
        )

        SettingsV2Divider()

        SignalPermissionRow(
            icon = Icons.Filled.Alarm,
            title = "Exact Alarms",
            subtitle = if (hasExactAlarms) "Active · Fires task, event & focus alerts to the second in Doze"
            else "Recommended · Prevents Android 16 from delaying reminders by 15–45m",
            isGranted = hasExactAlarms,
            actionLabel = if (hasExactAlarms) "Active" else "Allow",
            testTag = "signal_exact_alarms_button",
            onAction = { EcosystemReliabilityHelper.openExactAlarmSettings(context) }
        )

        SettingsV2Divider()

        SignalPermissionRow(
            icon = Icons.Filled.BatteryChargingFull,
            title = "Unrestricted Battery",
            subtitle = if (hasUnrestrictedBattery) "Active · OS will not throttle background timers & workers"
            else "Recommended · Set battery usage to Unrestricted for reliable always-on alerts",
            isGranted = hasUnrestrictedBattery,
            actionLabel = if (hasUnrestrictedBattery) "Active" else "Set",
            testTag = "signal_battery_unrestricted_button",
            onAction = { EcosystemReliabilityHelper.openBatteryOptimizationSettings(context) }
        )

        SettingsV2Divider()

        SignalPermissionRow(
            icon = Icons.Filled.Home,
            title = "HyperFocus Home Role (Optional)",
            subtitle = if (hasHomeRole) "Active · Calm focus home appears when pressing Home in focus mode"
            else "Optional · Uses Android 16 Home Role prompt for the distraction-free launcher",
            isGranted = hasHomeRole,
            actionLabel = if (hasHomeRole) "Active" else "Set",
            testTag = "signal_home_role_button",
            onAction = {
                val intent = HomeRoleUtil.createHomeRoleIntent(context)
                val launched = runCatching { homeRoleLauncher.launch(intent) }.isSuccess
                if (!launched) {
                    HomeRoleUtil.openHomeSettingsSafely(context)
                }
            }
        )

        SettingsV2Divider()

        SignalPermissionRow(
            icon = Icons.Filled.FlashOn,
            title = "Accessibility Boost (Optional)",
            subtitle = if (hasAccessibility) "Active · Sub-second instant intercept & OS-bound persistence"
            else "Optional · Enables instant detection without waiting for UsageStats polling",
            isGranted = hasAccessibility,
            actionLabel = if (hasAccessibility) "Active" else "Boost",
            testTag = "signal_accessibility_boost_button",
            onAction = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(8.dp))

        TextButton(
            onClick = { EcosystemReliabilityHelper.openAppInfoSettings(context) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("signal_open_app_info_button")
        ) {
            Text(
                text = "Open App Info (OEM Auto-start & Unused App pause)",
                style = MaterialTheme.typography.labelMedium,
                color = NeuroFlowThemeV2Colors.ElectricIndigo
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.8f),
            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = NeuroFlowPaletteV2.ReboundCyan,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Android 16 doesn't allow hidden 24/7 services. Exact Alarms + Unrestricted Battery keeps the ecosystem instant with near-zero battery drain.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SignalPermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isGranted) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.WarmAmber,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
        if (isGranted) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.16f)
            ) {
                Text(
                    text = actionLabel.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = NeuroFlowThemeV2Colors.BioMint,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        } else {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(testTag),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.WarmAmber),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.WarmAmber)
            ) {
                Text(
                    text = actionLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * Track 1 Control Center: Zero-Nag Distraction Guard + Anti-Anger Safety System
 * (Smart Hybrid trigger, dwell threshold, 2-strike hard ceiling, daily budget, Off-Duty 2h).
 */
@Composable
internal fun DistractionGuardSettingsCard(
    prefs: UserPreferences,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onPauseOffDuty2h: () -> Unit,
    onResetBackoffAndOffDuty: () -> Unit,
    onOpenDistractingApps: () -> Unit
) {
    val context = LocalContext.current
    val hasUsageAccess = remember(prefs.distractionGuardEnabled, prefs.distractionGuardStateJson) {
        BehavioralSupportService.hasUsagePermission(context)
    }
    val statusSummary = remember(
        prefs.distractionGuardEnabled,
        prefs.distractionTriggerMode,
        prefs.distractionDwellThresholdMinutes,
        prefs.distractionDailyBudgetCap,
        prefs.distractionOffDutyUntilMillis,
        prefs.duolingoMaxUrgentEnabled,
        prefs.distractionGuardStateJson,
        hasUsageAccess
    ) {
        DistractionGuardEngine.buildStatusSummary(prefs, hasUsageAccess)
    }
    val activeTriggerMode = DistractionTriggerMode.fromKey(prefs.distractionTriggerMode)
    val dwellPresets = remember { listOf(2, 4, 6, 10) }
    val budgetPresets = remember { listOf(2, 4, 6, 8) }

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
                    .background(NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Psychology,
                    contentDescription = null,
                    tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Distraction-Only Guard",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = "Anti-anger reminders for normal tasks · Silent until distracted",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = (if (statusSummary.isQuietOrBackedOff) NeuroFlowPaletteV2.ReboundCyan
                else NeuroFlowThemeV2Colors.BioMint).copy(alpha = 0.16f)
            ) {
                Text(
                    text = statusSummary.badge,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = if (statusSummary.isQuietOrBackedOff) NeuroFlowPaletteV2.ReboundCyan
                    else NeuroFlowThemeV2Colors.BioMint,
                    modifier = Modifier
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("distraction_guard_status_badge")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SettingsToggleRow(
            label = "Enable Distraction Guard",
            description = "Replace 7 AM / 9 PM routine nags with rare, distraction-triggered taps",
            checked = prefs.distractionGuardEnabled,
            testTag = "toggle_distraction_guard",
            onCheckedChange = { enabled ->
                onUpdatePreferences { it.copy(distractionGuardEnabled = enabled) }
            }
        )

        AnimatedVisibility(visible = prefs.distractionGuardEnabled) {
            Column {
                SettingsV2Divider()

                Text(
                    text = "Trigger strategy",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = activeTriggerMode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DistractionTriggerMode.entries.forEach { mode ->
                        val selected = activeTriggerMode == mode
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(distractionTriggerMode = mode.key) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("distraction_trigger_${mode.key.lowercase()}"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f)
                                else Color.Transparent,
                                contentColor = if (selected) NeuroFlowThemeV2Colors.ElectricIndigo
                                else NeuroFlowThemeV2Colors.TextPrimary
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) NeuroFlowThemeV2Colors.ElectricIndigo
                                else NeuroFlowThemeV2Colors.SlateBorder
                            )
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SettingsV2Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sustained dwell threshold",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "${prefs.distractionDwellThresholdMinutes} min",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.WarmAmber
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    dwellPresets.forEach { mins ->
                        val selected = prefs.distractionDwellThresholdMinutes == mins
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(distractionDwellThresholdMinutes = mins) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("distraction_dwell_$mins"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.18f)
                                else Color.Transparent,
                                contentColor = if (selected) NeuroFlowThemeV2Colors.WarmAmber
                                else NeuroFlowThemeV2Colors.TextPrimary
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) NeuroFlowThemeV2Colors.WarmAmber
                                else NeuroFlowThemeV2Colors.SlateBorder
                            )
                        ) {
                            Text(
                                text = "${mins}m",
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SettingsV2Divider()

                // Anti-Anger Safety Controls
                Text(
                    text = "Anti-Anger Safety (Normal Tasks)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowPaletteV2.ReboundCyan
                )
                Text(
                    text = "Swiping away or ignoring past max strikes automatically backs off (20m → 45m → 2h → 4h).",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(1 to "1 Tap Only", 2 to "2 Strikes Max").forEach { (strikes, label) ->
                        val selected = prefs.distractionMaxStrikesPerEpisode == strikes
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(distractionMaxStrikesPerEpisode = strikes) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("distraction_max_strikes_$strikes"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.16f)
                                else Color.Transparent,
                                contentColor = if (selected) NeuroFlowPaletteV2.ReboundCyan
                                else NeuroFlowThemeV2Colors.TextPrimary
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) NeuroFlowPaletteV2.ReboundCyan
                                else NeuroFlowThemeV2Colors.SlateBorder
                            )
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Daily normal reminder budget",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "${statusSummary.dailyUsed} / ${statusSummary.dailyCap} today",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowPaletteV2.ReboundCyan
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    budgetPresets.forEach { cap ->
                        val selected = prefs.distractionDailyBudgetCap == cap
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(distractionDailyBudgetCap = cap) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("distraction_budget_$cap"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.16f)
                                else Color.Transparent,
                                contentColor = if (selected) NeuroFlowPaletteV2.ReboundCyan
                                else NeuroFlowThemeV2Colors.TextPrimary
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) NeuroFlowPaletteV2.ReboundCyan
                                else NeuroFlowThemeV2Colors.SlateBorder
                            )
                        ) {
                            Text(
                                text = "$cap/day",
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Live status & quick actions
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = statusSummary.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.testTag("distraction_guard_status_detail")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onPauseOffDuty2h,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("distraction_off_duty_2h_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bedtime,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Off-Duty 2h",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                            if (statusSummary.isQuietOrBackedOff) {
                                Button(
                                    onClick = onResetBackoffAndOffDuty,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("distraction_reset_backoff_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Resume Now",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onOpenDistractingApps,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("distraction_manage_apps_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Apps (${prefs.distractingPackages.size})",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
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

/**
 * Track 2 Control Center: Duolingo-Style Max Escalation exclusively for Urgent & Important tasks
 * (Do First + High Priority / Eat-the-Frog / Overdue or Due <= 60m) with live 5-stage preview.
 */
@Composable
internal fun DuolingoMaxUrgentCard(
    prefs: UserPreferences,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSendDuolingoPreviewNotification: (DuolingoEscalationStage) -> Boolean
) {
    var previewStageIndex by remember { mutableIntStateOf(0) }
    val previewStage = DuolingoEscalationStage.entries[previewStageIndex]
    val sampleCopy = remember(previewStage) {
        DistractionGuardEngine.buildDuolingoCopy(
            stage = previewStage,
            taskTitle = "Ship Q2 Launch Plan",
            appLabel = "Instagram",
            elapsedMinutes = previewStage.stage * 3
        )
    }
    val snoozeCaps = remember { listOf(10, 20, 30) }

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
                    .background(NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Whatshot,
                    contentDescription = null,
                    tint = NeuroFlowThemeV2Colors.RoseCoral,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Duolingo Max Mode · Urgent & Important",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Text(
                    text = "Immediate intercept & 5-stage escalation for Do First, Frogs & imminent deadlines",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SettingsToggleRow(
            label = "Enable Duolingo Max escalation",
            description = "Bypasses daily cap & 2-strike ceiling for Urgent & Important tasks until acted on or rescheduled",
            checked = prefs.duolingoMaxUrgentEnabled,
            testTag = "toggle_duolingo_max_urgent",
            onCheckedChange = { enabled ->
                onUpdatePreferences { it.copy(duolingoMaxUrgentEnabled = enabled) }
            }
        )

        AnimatedVisibility(visible = prefs.duolingoMaxUrgentEnabled) {
            Column {
                SettingsV2Divider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Max snooze breather cap",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "10m → ${prefs.duolingoMaxSnoozeCapMinutes}m max",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.RoseCoral
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    snoozeCaps.forEach { cap ->
                        val selected = prefs.duolingoMaxSnoozeCapMinutes == cap
                        OutlinedButton(
                            onClick = {
                                onUpdatePreferences { it.copy(duolingoMaxSnoozeCapMinutes = cap) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("duolingo_snooze_cap_$cap"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.18f)
                                else Color.Transparent,
                                contentColor = if (selected) NeuroFlowThemeV2Colors.RoseCoral
                                else NeuroFlowThemeV2Colors.TextPrimary
                            ),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) NeuroFlowThemeV2Colors.RoseCoral
                                else NeuroFlowThemeV2Colors.SlateBorder
                            )
                        ) {
                            Text(
                                text = "${cap}m cap",
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Interactive 5-Stage Personality Ladder Preview
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.9f),
                    border = BorderStroke(
                        width = if (previewStage.stickyPin) 1.5.dp else 1.dp,
                        color = (if (previewStage.stickyPin) NeuroFlowThemeV2Colors.RoseCoral
                        else NeuroFlowThemeV2Colors.WarmAmber).copy(alpha = 0.7f)
                    ),
                    modifier = Modifier.fillMaxWidth()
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
                            Text(
                                text = sampleCopy.badge,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.ExtraBold,
                                color = if (previewStage.stickyPin) NeuroFlowThemeV2Colors.RoseCoral
                                else NeuroFlowThemeV2Colors.WarmAmber,
                                modifier = Modifier.testTag("duolingo_preview_stage_badge")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                DuolingoEscalationStage.entries.forEachIndexed { idx, _ ->
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (idx <= previewStageIndex) {
                                                    if (previewStage.stickyPin) NeuroFlowThemeV2Colors.RoseCoral
                                                    else NeuroFlowThemeV2Colors.WarmAmber
                                                } else {
                                                    NeuroFlowThemeV2Colors.SlateBorder
                                                }
                                            )
                                    )
                                }
                            }
                        }

                        Text(
                            text = sampleCopy.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = sampleCopy.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    previewStageIndex = (previewStageIndex + 1) % DuolingoEscalationStage.entries.size
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("duolingo_cycle_stage_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Next Stage (${((previewStageIndex + 1) % 5) + 1}/5)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                            Button(
                                onClick = { onSendDuolingoPreviewNotification(previewStage) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("duolingo_send_preview_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NeuroFlowThemeV2Colors.RoseCoral,
                                    contentColor = Color.White
                                )
                            ) {
                                Text(
                                    text = "Send Live Preview",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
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
