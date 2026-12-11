package com.neuroflow.app.presentation.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.service.DailyCircadianSummary
import com.neuroflow.app.presentation.common.EnergyInsight
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun SettingsEnergySubPage(
    prefs: UserPreferences,
    circadianSummary: DailyCircadianSummary?,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onNavigateToMEQQuiz: () -> Unit,
    onNavigateToSleepLogs: () -> Unit,
    onRequestClearTelemetry: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Quick Destinations
        SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
            SettingsQuickLinkRow(
                icon = Icons.Filled.Bedtime,
                iconTint = NeuroFlowThemeV2Colors.BioMint,
                title = "Sleep Logs & Recovery",
                subtitle = "Log sleep, edit history & view circadian sleep debt",
                testTag = "energy_open_sleep_logs",
                onClick = onNavigateToSleepLogs
            )
            SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
            SettingsQuickLinkRow(
                icon = Icons.Filled.Psychology,
                iconTint = NeuroFlowThemeV2Colors.ElectricIndigo,
                title = if (prefs.quizChronotype != null) "Retake MEQ Chronotype Quiz" else "Take MEQ Chronotype Quiz",
                subtitle = prefs.quizChronotype?.let { "Current result: $it" }
                    ?: "Discover your biological peak and afternoon dip windows",
                testTag = "energy_open_meq_quiz",
                onClick = onNavigateToMEQQuiz
            )
        }

        // Circadian Readout & Peak Source
        SettingsSection(
            title = "Circadian Peak Model",
            subtitle = if (prefs.quizPeakEnabled) {
                "Scoring source: MEQ quiz peak when available"
            } else {
                "Scoring source: manual peak window"
            }
        ) {
            SettingsToggleRow(
                label = "Use MEQ quiz peak",
                description = "When off, manual Peak Energy Start/End are used even if quiz results exist",
                checked = prefs.quizPeakEnabled,
                onCheckedChange = { enabled ->
                    onUpdatePreferences { p -> p.copy(quizPeakEnabled = enabled) }
                }
            )
            Spacer(modifier = Modifier.height(8.dp))

            val peakStart = circadianSummary?.peakWindowStartHour ?: prefs.peakEnergyStart
            val peakEnd = circadianSummary?.peakWindowEndHour ?: prefs.peakEnergyEnd
            val dipStart = circadianSummary?.dipWindowStartHour ?: 14
            val dipEnd = circadianSummary?.dipWindowEndHour ?: 16
            val peakScore = circadianSummary?.peakEnergyScore ?: 80
            val deepWorkMins = circadianSummary?.recommendedDeepWorkMinutes ?: 180

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.8f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Effective peak: ${EnergyInsight.minuteLabel(peakStart * 60)} – ${EnergyInsight.minuteLabel(peakEnd * 60)} ($peakScore score)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Afternoon dip: ${EnergyInsight.minuteLabel(dipStart * 60)} – ${EnergyInsight.minuteLabel(dipEnd * 60)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    Text(
                        text = "Recommended deep work capacity: ${deepWorkMins}m",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.BioMint,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (!prefs.quizPeakEnabled) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Tip: turn quiz peak on to use personalized morning adjustments from sleep behavior.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        // Sleep & Peak Anchors
        SettingsSection(
            title = "Sleep & Peak Anchors",
            subtitle = "Default circadian anchor hours used when no manual sleep log exists"
        ) {
            SettingsNumberRow("Default Wake Hour", prefs.wakeUpHour, 0, 23, formatHour = true) {
                onUpdatePreferences { p -> p.copy(wakeUpHour = it) }
            }
            SettingsNumberRow("Default Sleep Hour", prefs.sleepHour, 0, 23, formatHour = true) {
                onUpdatePreferences { p -> p.copy(sleepHour = it) }
            }
            SettingsToggleRow(
                label = "Usage-aware smart sleep",
                description = "Detect real overnight phone rest (ignoring quick <5m checks) to pre-fill morning sleep popups and upgrade auto sleep",
                checked = prefs.usageSmartSleepEnabled,
                onCheckedChange = { enabled ->
                    onUpdatePreferences { p -> p.copy(usageSmartSleepEnabled = enabled) }
                }
            )
            SettingsNumberRow("Peak Energy Start", prefs.peakEnergyStart, 0, 23, formatHour = true) {
                onUpdatePreferences { p ->
                    val newStart = it
                    val newEnd = if (p.peakEnergyEnd != 0 && p.peakEnergyEnd <= newStart) minOf(23, newStart + 1) else p.peakEnergyEnd
                    val syncEffective = !p.quizPeakEnabled
                    p.copy(
                        peakEnergyStart = newStart,
                        peakEnergyEnd = newEnd,
                        effectivePeakStart = if (syncEffective) newStart else p.effectivePeakStart,
                        effectivePeakEnd = if (syncEffective) newEnd else p.effectivePeakEnd
                    )
                }
            }
            SettingsNumberRow("Peak Energy End", prefs.peakEnergyEnd, 0, 23, formatHour = true) {
                onUpdatePreferences { p ->
                    val newEnd = if (it == 0) 0 else if (p.peakEnergyStart < 23) maxOf(it, p.peakEnergyStart + 1) else it
                    val syncEffective = !p.quizPeakEnabled
                    p.copy(
                        peakEnergyEnd = newEnd,
                        effectivePeakEnd = if (syncEffective) newEnd else p.effectivePeakEnd
                    )
                }
            }
            if (prefs.peakEnergyEnd != 0 && prefs.peakEnergyEnd <= prefs.peakEnergyStart) {
                Text(
                    text = "Peak end must be after peak start",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp
                )
            }
        }

        // Advanced Collapsible Calibration Controls
        SettingsV2GroupHeader("Advanced Calibration")

        SettingsCompactBox(title = "Manual Profile Controls", collapsedByDefault = true) {
            SettingsToggleRow(
                label = "Manual profile override",
                description = "Replace adaptive profile with your custom anchor, windows, and amplitudes",
                checked = prefs.manualPeakProfileEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(manualPeakProfileEnabled = it) }
                }
            )
            Text("Profile type", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("AUTO", "WORKDAY", "WEEKEND").forEach { mode ->
                    FilterChip(
                        selected = prefs.manualPeakProfileType == mode,
                        enabled = prefs.manualPeakProfileEnabled,
                        onClick = { onUpdatePreferences { p -> p.copy(manualPeakProfileType = mode) } },
                        label = { Text(mode.lowercase().replaceFirstChar { c -> c.uppercase() }) }
                    )
                }
            }

            val selectedChronotype = prefs.quizChronotype ?: prefs.manualChronotype
            val chronotypePreset = manualProfilePresetForChronotype(
                chronotype = selectedChronotype,
                wakeUpHour = prefs.wakeUpHour
            )
            Text("Chronotype presets", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextSecondary)
            Text(
                text = "Current preset: ${chronotypePreset.label}",
                fontSize = 12.sp,
                color = NeuroFlowThemeV2Colors.ElectricIndigo
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = prefs.manualPeakProfileEnabled,
                    onClick = {
                        val preset = manualProfilePresetForChronotype("INTERMEDIATE", prefs.wakeUpHour)
                        onUpdatePreferences { p -> p.applyManualPreset(preset) }
                    }
                ) {
                    Text("Apply Intermediate", fontSize = 12.sp)
                }
                OutlinedButton(
                    enabled = prefs.manualPeakProfileEnabled,
                    onClick = {
                        val preset = manualProfilePresetForChronotype("DEFINITE_EVENING", prefs.wakeUpHour)
                        onUpdatePreferences { p -> p.applyManualPreset(preset) }
                    }
                ) {
                    Text("Apply Night Owl", fontSize = 12.sp)
                }
            }
            Text(
                text = "Presets use wake-up anchored peaks. You can edit each window start offset below.",
                fontSize = 11.sp,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )

            val anchorHour = (prefs.manualPeakAnchorMinuteOfDay / 60).coerceIn(0, 23)
            val anchorMinute = (prefs.manualPeakAnchorMinuteOfDay % 60).coerceIn(0, 59)
            SettingsNumberRow("Anchor Hour", anchorHour, 0, 23, formatHour = true, enabled = prefs.manualPeakProfileEnabled) { hour ->
                onUpdatePreferences { p -> p.copy(manualPeakAnchorMinuteOfDay = hour * 60 + anchorMinute) }
            }
            SettingsNumberRow("Anchor Minute", anchorMinute, 0, 59, enabled = prefs.manualPeakProfileEnabled) { minute ->
                onUpdatePreferences { p -> p.copy(manualPeakAnchorMinuteOfDay = anchorHour * 60 + minute) }
            }
            SettingsNumberRow("Window 1 Offset (min)", prefs.manualPeakWindow1StartOffsetMinutes, 0, 1439, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow1StartOffsetMinutes = it) }
            }
            SettingsNumberRow("Window 2 Offset (min)", prefs.manualPeakWindow2StartOffsetMinutes, 0, 1439, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow2StartOffsetMinutes = it) }
            }
            SettingsNumberRow("Window 3 Offset (min)", prefs.manualPeakWindow3StartOffsetMinutes, 0, 1439, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow3StartOffsetMinutes = it) }
            }
            SettingsNumberRow("Window 1 Duration (min)", prefs.manualPeakWindow1DurationMinutes, 30, 360, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow1DurationMinutes = it) }
            }
            SettingsNumberRow("Window 2 Duration (min)", prefs.manualPeakWindow2DurationMinutes, 30, 360, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow2DurationMinutes = it) }
            }
            SettingsNumberRow("Window 3 Duration (min)", prefs.manualPeakWindow3DurationMinutes, 30, 360, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow3DurationMinutes = it) }
            }
            SettingsFloatSliderRow("Window 1 Amplitude", prefs.manualPeakWindow1Amplitude, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow1Amplitude = it) }
            }
            SettingsFloatSliderRow("Window 2 Amplitude", prefs.manualPeakWindow2Amplitude, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow2Amplitude = it) }
            }
            SettingsFloatSliderRow("Window 3 Amplitude", prefs.manualPeakWindow3Amplitude, enabled = prefs.manualPeakProfileEnabled) {
                onUpdatePreferences { p -> p.copy(manualPeakWindow3Amplitude = it) }
            }
            Text("Profile shape preview", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextSecondary)
            ProfileWindowPreviewRow("W1", prefs.manualPeakWindow1StartOffsetMinutes, prefs.manualPeakWindow1DurationMinutes, prefs.manualPeakWindow1Amplitude)
            ProfileWindowPreviewRow("W2", prefs.manualPeakWindow2StartOffsetMinutes, prefs.manualPeakWindow2DurationMinutes, prefs.manualPeakWindow2Amplitude)
            ProfileWindowPreviewRow("W3", prefs.manualPeakWindow3StartOffsetMinutes, prefs.manualPeakWindow3DurationMinutes, prefs.manualPeakWindow3Amplitude)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = prefs.manualPeakProfileEnabled,
                    onClick = {
                        val preset = manualProfilePresetForChronotype(selectedChronotype, prefs.wakeUpHour)
                        onUpdatePreferences { p -> p.applyManualPreset(preset) }
                    }
                ) {
                    Text("Reset preset", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        onUpdatePreferences { p ->
                            p.copy(
                                morningTuneSleepWeight = 0.30f,
                                morningTuneWakeWeight = 0.25f,
                                morningTuneBehaviorWeight = 0.25f,
                                morningTuneBaseWeight = 0.20f,
                                morningTuneUpdatedAtMillis = 0L
                            )
                        }
                    }
                ) {
                    Text("Reset auto-tune", fontSize = 12.sp)
                }
            }
        }

        SettingsCompactBox(title = "Moment Sensitivity", collapsedByDefault = true) {
            Text(
                "Tune how strongly live context signals affect moment energy adjustments.",
                fontSize = 12.sp,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
            SettingsFloatSliderRow("Interruption sensitivity", prefs.momentInterruptionSensitivity, minValue = 0.5f, maxValue = 2.0f) {
                onUpdatePreferences { p -> p.copy(momentInterruptionSensitivity = it) }
            }
            SettingsFloatSliderRow("Notification sensitivity", prefs.momentNotificationSensitivity, minValue = 0.5f, maxValue = 2.0f) {
                onUpdatePreferences { p -> p.copy(momentNotificationSensitivity = it) }
            }
            SettingsFloatSliderRow("Task pressure sensitivity", prefs.momentTaskPressureSensitivity, minValue = 0.5f, maxValue = 2.0f) {
                onUpdatePreferences { p -> p.copy(momentTaskPressureSensitivity = it) }
            }
        }

        SettingsCompactBox(title = "Energy Telemetry & Privacy", collapsedByDefault = true) {
            SettingsToggleRow(
                label = "Energy telemetry (local only)",
                description = "Store prediction snapshots on-device for calibration and diagnostics",
                checked = prefs.energyTelemetryEnabled,
                onCheckedChange = {
                    onUpdatePreferences { p -> p.copy(energyTelemetryEnabled = it) }
                }
            )
            if (prefs.energyTelemetryEnabled) {
                Text("Retention (days)", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 14, 30, 60, 90).forEach { days ->
                        FilterChip(
                            selected = prefs.energyTelemetryRetentionDays == days,
                            onClick = { onUpdatePreferences { p -> p.copy(energyTelemetryRetentionDays = days) } },
                            label = { Text("$days") }
                        )
                    }
                }
            }
            Text(
                "Telemetry remains on this device. It is never required for live scoring.",
                fontSize = 12.sp,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
            OutlinedButton(
                onClick = onRequestClearTelemetry,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.RoseCoral)
            ) {
                Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clear Energy Telemetry")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsFocusSubPage(
    prefs: UserPreferences,
    snackbarHostState: SnackbarHostState,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onNavigateToPriorityWeights: () -> Unit,
    onNavigateToHyperFocusAllowlist: () -> Unit,
    onNavigateToLogTime: () -> Unit,
    onOpenDistractingAppsDialog: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Quick Destinations
        SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
            SettingsQuickLinkRow(
                icon = Icons.Filled.Tune,
                iconTint = NeuroFlowThemeV2Colors.ElectricIndigo,
                title = "Priority Engine Weights",
                subtitle = "Tune urgency, deadlines, frog bonus & circadian matching",
                testTag = "focus_open_priority_weights",
                onClick = onNavigateToPriorityWeights
            )
            SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
            SettingsQuickLinkRow(
                icon = Icons.Filled.Shield,
                iconTint = NeuroFlowThemeV2Colors.DeepViolet,
                title = "HyperFocus & App Allowlist",
                subtitle = "App blocking, emergency exits & session rewards",
                testTag = "focus_open_hyperfocus_allowlist",
                onClick = onNavigateToHyperFocusAllowlist
            )
            SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
            SettingsQuickLinkRow(
                icon = Icons.Filled.History,
                iconTint = NeuroFlowThemeV2Colors.BioMint,
                title = "Manual Time Logging",
                subtitle = "Log past offline sessions and deep work time",
                testTag = "focus_open_manual_log_time",
                onClick = onNavigateToLogTime
            )
        }

        // Focus Behaviour
        SettingsSection(
            title = "Focus Session Behaviour",
            subtitle = "Automations and distractions guardrails during sprints"
        ) {
            SettingsToggleRow(
                label = "WOOP planning tool",
                description = "Keep the WOOP obstacle planner available in the Focus bar",
                checked = prefs.woopEnabled,
                onCheckedChange = { onUpdatePreferences { p -> p.copy(woopEnabled = it) } }
            )
            if (prefs.woopEnabled) {
                SettingsV2Divider()
                SettingsToggleRow(
                    label = "Auto-prompt WOOP on task start",
                    description = "Automatically open WOOP before starting a task (off = pull-only chip)",
                    checked = prefs.woopAutoPromptOnStart,
                    onCheckedChange = { onUpdatePreferences { p -> p.copy(woopAutoPromptOnStart = it) } }
                )
            }
            SettingsV2Divider()
            SettingsToggleRow(
                label = "Flow Chain auto-continue",
                description = "Offer a 5-second inline Flow Glide into your next task when finishing inside a wave",
                checked = prefs.flowChainAutoContinueEnabled,
                onCheckedChange = { onUpdatePreferences { p -> p.copy(flowChainAutoContinueEnabled = it) } }
            )
            SettingsV2Divider()
            SettingsToggleRow(
                label = "Auto-start tracker",
                description = "Automatically starts tracking after 8 seconds on the focus screen",
                checked = prefs.autoTrackerEnabled,
                onCheckedChange = { onUpdatePreferences { p -> p.copy(autoTrackerEnabled = it) } }
            )
            SettingsV2Divider()
            SettingsToggleRow(
                label = "Do Not Disturb (DND) during focus",
                description = "Automatically mute notifications during active focus sprints",
                checked = prefs.dndEnabled,
                onCheckedChange = { isChecked ->
                    onUpdatePreferences { p -> p.copy(dndEnabled = isChecked) }
                    if (isChecked) {
                        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        if (nm?.isNotificationPolicyAccessGranted != true) {
                            runCatching {
                                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(intent)
                            }
                            val dndMessage = "Do Not Disturb access is required for automatic muting during focus sessions"
                            Toast.makeText(context, dndMessage, Toast.LENGTH_LONG).show()
                            coroutineScope.launch { snackbarHostState.showSnackbar(dndMessage) }
                        }
                    }
                }
            )

            val notificationManager = remember(context) {
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            }
            var isDndAccessGranted by remember {
                mutableStateOf(notificationManager?.isNotificationPolicyAccessGranted == true)
            }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, context) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        isDndAccessGranted = notificationManager?.isNotificationPolicyAccessGranted == true
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }
            if (prefs.dndEnabled && !isDndAccessGranted) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "DND permission required for automatic muting",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                }
                                val dndMessage = "Do Not Disturb access is required for automatic muting during focus sessions"
                                Toast.makeText(context, dndMessage, Toast.LENGTH_LONG).show()
                                coroutineScope.launch { snackbarHostState.showSnackbar(dndMessage) }
                            }
                        ) {
                            Text("Grant", fontSize = 12.sp)
                        }
                    }
                }
            }

            SettingsV2Divider()
            SettingsDeepWorkTargetRow(
                minutes = prefs.dailyDeepWorkTargetMinutes,
                onChange = { target ->
                    onUpdatePreferences { p -> p.copy(dailyDeepWorkTargetMinutes = target) }
                }
            )
        }

        // Work Schedule & Timers
        SettingsSection(
            title = "Work Schedule & Sprint Timers",
            subtitle = "Active scheduling window and default Pomodoro durations"
        ) {
            SettingsNumberRow("Work Day Start", prefs.workDayStart, 0, 23, formatHour = true) {
                onUpdatePreferences { p ->
                    val newStart = it
                    val newEnd = if (p.workDayEnd != 0 && p.workDayEnd <= newStart) minOf(23, newStart + 1) else p.workDayEnd
                    p.copy(workDayStart = newStart, workDayEnd = newEnd)
                }
            }
            SettingsNumberRow("Work Day End", prefs.workDayEnd, 0, 23, formatHour = true) {
                onUpdatePreferences { p ->
                    val newEnd = if (it == 0) 0 else maxOf(it, p.workDayStart + 1)
                    p.copy(workDayEnd = newEnd)
                }
            }
            if (prefs.workDayEnd != 0 && prefs.workDayEnd <= prefs.workDayStart) {
                Text("Work end must be after work start", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            } else {
                val endLabel = if (prefs.workDayEnd == 0) "12:00 AM (midnight)" else settingsHourLabel(prefs.workDayEnd)
                Text(
                    "Work window: ${settingsHourLabel(prefs.workDayStart)} – $endLabel",
                    fontSize = 12.sp,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            SettingsNumberRow("Pomodoro (minutes)", prefs.defaultPomodoroMinutes, 5, 60) {
                onUpdatePreferences { p -> p.copy(defaultPomodoroMinutes = it) }
            }
            SettingsNumberRow("Break (minutes)", prefs.defaultBreakMinutes, 1, 30) {
                onUpdatePreferences { p -> p.copy(defaultBreakMinutes = it) }
            }
        }

        // Distraction Tracking
        SettingsSection(
            title = "Distraction Tracking",
            subtitle = "Apps flagged here are weighed against your deep-work time on the Today screen"
        ) {
            DistractionPermissionRow()
            SettingsV2Divider()
            DistractingAppsRow(
                count = prefs.distractingPackages.size,
                onOpen = onOpenDistractingAppsDialog
            )
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                onClick = {
                    onUpdatePreferences { p ->
                        p.copy(distractingPackages = BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES)
                    }
                }
            ) {
                Text("Reset to default list", fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsDeepWorkTargetRow(minutes: Int, onChange: (Int) -> Unit) {
    val presets = listOf(
        60 to "1 h",
        90 to "1.5 h",
        120 to "2 h",
        180 to "3 h",
        240 to "4 h",
        300 to "5 h",
        360 to "6 h"
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Daily deep-work target (Cognitive Budget)",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = NeuroFlowThemeV2Colors.TextPrimary
        )
        Text(
            text = "Sets your daily cognitive budget across the Plan timeline and Flow circadian hero barometer.",
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            presets.forEach { (value, label) ->
                FilterChip(
                    selected = minutes == value,
                    onClick = { onChange(value) },
                    label = { Text(label, fontSize = 12.sp) },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                )
            }
        }
    }
}

@Composable
private fun DistractionPermissionRow() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(BehavioralSupportService.hasUsagePermission(context)) }

    LaunchedEffect(granted) {
        while (!granted) {
            delay(1000)
            granted = BehavioralSupportService.hasUsagePermission(context)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Usage access",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = if (granted) "Granted — today's screen time is readable"
                else "Not granted — distraction readings stay empty",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
        if (granted) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Usage access granted",
                tint = NeuroFlowThemeV2Colors.BioMint,
                modifier = Modifier.size(22.dp)
            )
        } else {
            Button(
                onClick = { BehavioralSupportService.openUsagePermissionSettings(context) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text("Grant", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun DistractingAppsRow(count: Int, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpen)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Distracting apps",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Text(
                text = "$count flagged",
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = "Edit distracting apps",
            tint = NeuroFlowThemeV2Colors.TextTertiary
        )
    }
}

private data class ManualProfilePreset(
    val label: String,
    val anchorMinuteOfDay: Int,
    val window1StartOffsetMinutes: Int,
    val window2StartOffsetMinutes: Int,
    val window3StartOffsetMinutes: Int,
    val window1DurationMinutes: Int,
    val window2DurationMinutes: Int,
    val window3DurationMinutes: Int,
    val window1Amplitude: Float,
    val window2Amplitude: Float,
    val window3Amplitude: Float
)

private fun UserPreferences.applyManualPreset(preset: ManualProfilePreset): UserPreferences = copy(
    manualPeakProfileType = "AUTO",
    manualPeakAnchorMinuteOfDay = preset.anchorMinuteOfDay,
    manualPeakWindow1StartOffsetMinutes = preset.window1StartOffsetMinutes,
    manualPeakWindow2StartOffsetMinutes = preset.window2StartOffsetMinutes,
    manualPeakWindow3StartOffsetMinutes = preset.window3StartOffsetMinutes,
    manualPeakWindow1DurationMinutes = preset.window1DurationMinutes,
    manualPeakWindow2DurationMinutes = preset.window2DurationMinutes,
    manualPeakWindow3DurationMinutes = preset.window3DurationMinutes,
    manualPeakWindow1Amplitude = preset.window1Amplitude,
    manualPeakWindow2Amplitude = preset.window2Amplitude,
    manualPeakWindow3Amplitude = preset.window3Amplitude
)

private fun manualProfilePresetForChronotype(
    chronotype: String?,
    wakeUpHour: Int
): ManualProfilePreset {
    val wakeMinute = wakeUpHour.coerceIn(0, 23) * 60
    fun anchored(offsetMinutes: Int): Int = (wakeMinute + offsetMinutes).mod(24 * 60)

    return when (chronotype) {
        "INTERMEDIATE" -> ManualProfilePreset(
            label = "Intermediate",
            anchorMinuteOfDay = anchored(150),
            window1StartOffsetMinutes = 0,
            window2StartOffsetMinutes = 480,
            window3StartOffsetMinutes = 720,
            window1DurationMinutes = 210,
            window2DurationMinutes = 150,
            window3DurationMinutes = 60,
            window1Amplitude = 1.0f,
            window2Amplitude = 0.78f,
            window3Amplitude = 0.58f
        )

        "MODERATE_EVENING", "DEFINITE_EVENING" -> ManualProfilePreset(
            label = "Night Owl",
            anchorMinuteOfDay = anchored(330),
            window1StartOffsetMinutes = 0,
            window2StartOffsetMinutes = 330,
            window3StartOffsetMinutes = 600,
            window1DurationMinutes = 180,
            window2DurationMinutes = 240,
            window3DurationMinutes = 60,
            window1Amplitude = 1.0f,
            window2Amplitude = 0.85f,
            window3Amplitude = 0.6f
        )

        else -> ManualProfilePreset(
            label = "Morning",
            anchorMinuteOfDay = anchored(0),
            window1StartOffsetMinutes = 0,
            window2StartOffsetMinutes = 570,
            window3StartOffsetMinutes = 810,
            window1DurationMinutes = 210,
            window2DurationMinutes = 150,
            window3DurationMinutes = 60,
            window1Amplitude = 1.0f,
            window2Amplitude = 0.8f,
            window3Amplitude = 0.6f
        )
    }
}
