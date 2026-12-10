package com.neuroflow.app.presentation.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.data.calendar.AvailableCalendar
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.presentation.common.TaskTagViewModel
import com.neuroflow.app.presentation.v2.theme.LocalNeuroFlowPalette
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.resolveThemePalettes

@Composable
internal fun SettingsSmartAssistantSubPage(
    prefs: UserPreferences,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onSendTestWellnessNudge: () -> Unit
) {
    SettingsSection(
        title = "Smart Assistant & Check-Ins",
        subtitle = "Proactive check-ins, meal & sleep prompts, hydration cadence & break nudges"
    ) {
        SmartAssistantCheckInSettingsSection(
            prefs = prefs,
            onUpdatePreferences = onUpdatePreferences,
            onSendTestWellnessNudge = onSendTestWellnessNudge
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAppearanceAndIdentitySubPage(
    prefs: UserPreferences,
    onSetTheme: (AppTheme) -> Unit,
    onSetColorScheme: (AppColorScheme) -> Unit,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Appearance
        SettingsSection(
            title = "Appearance & Theme",
            subtitle = "Choose your color scheme, theme mode, and OLED dark surface"
        ) {
            Text(
                text = "Color Scheme",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            val isDarkMode = LocalNeuroFlowPalette.current.isDark
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppColorScheme.entries.forEach { scheme ->
                    val isSelected = prefs.colorScheme == scheme
                    val (previewPalette, _) = resolveThemePalettes(
                        colorScheme = scheme,
                        darkTheme = isDarkMode,
                        amoledDark = prefs.amoledDarkEnabled
                    )
                    val swatches = listOf(
                        previewPalette.background,
                        previewPalette.surface,
                        previewPalette.primaryIndigo,
                        previewPalette.energyPeakMint
                    )
                    Surface(
                        selected = isSelected,
                        onClick = { onSetColorScheme(scheme) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .testTag("color_scheme_${scheme.name}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) {
                            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f)
                        } else {
                            NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) {
                                NeuroFlowThemeV2Colors.ElectricIndigo
                            } else {
                                NeuroFlowThemeV2Colors.SlateBorder
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                swatches.forEach { swatchColor ->
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(swatchColor)
                                            .border(1.dp, previewPalette.border, CircleShape)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = scheme.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = scheme.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Theme Mode",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val themes = listOf(
                    AppTheme.SYSTEM to "System",
                    AppTheme.LIGHT to "Light",
                    AppTheme.DARK to "Dark"
                )
                themes.forEach { (themeOption, label) ->
                    val isSelected = prefs.theme == themeOption
                    OutlinedButton(
                        onClick = { onSetTheme(themeOption) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f) else Color.Transparent,
                            contentColor = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo else NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo else NeuroFlowThemeV2Colors.SlateBorder
                        )
                    ) {
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            SettingsToggleRow(
                label = "Pure Black AMOLED",
                description = "Use pitch-black backgrounds for OLED battery savings",
                checked = prefs.amoledDarkEnabled,
                onCheckedChange = { onUpdatePreferences { p -> p.copy(amoledDarkEnabled = it) } }
            )
        }

        // Profile & Identity
        SettingsSection(
            title = "Profile & Identity",
            subtitle = "Anchor your daily focus around who you're becoming"
        ) {
            var identityLabel by remember { mutableStateOf(prefs.identityLabel) }
            LaunchedEffect(prefs.identityLabel) { identityLabel = prefs.identityLabel }
            OutlinedTextField(
                value = identityLabel,
                onValueChange = {
                    identityLabel = it
                    onUpdatePreferences { p -> p.copy(identityLabel = it) }
                },
                label = { Text("I am a...") },
                placeholder = { Text("e.g. Deep Worker, Consistent Learner") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            var topGoal by remember { mutableStateOf(prefs.topGoal) }
            LaunchedEffect(prefs.topGoal) { topGoal = prefs.topGoal }
            OutlinedTextField(
                value = topGoal,
                onValueChange = {
                    topGoal = it
                    onUpdatePreferences { p -> p.copy(topGoal = it) }
                },
                label = { Text("My top goal") },
                placeholder = { Text("What are you working towards?") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )
        }

        // Task Tags Catalog
        SettingsSection(
            title = "Task Tags Catalog",
            subtitle = "Manage custom task tags and labels used across planning filters"
        ) {
            val tagViewModel: TaskTagViewModel = hiltViewModel()
            val tags by tagViewModel.tags.collectAsStateWithLifecycle()
            var newTagInput by remember { mutableStateOf("") }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newTagInput,
                    onValueChange = { newTagInput = it },
                    placeholder = { Text("Add tag (e.g. #deepwork)", fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                )
                Button(
                    onClick = {
                        if (newTagInput.isNotBlank()) {
                            tagViewModel.addTags(listOf(newTagInput.trim()))
                            newTagInput = ""
                        }
                    },
                    enabled = newTagInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 52.dp)
                ) {
                    Text("Add")
                }
            }

            if (tags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tags.forEach { tag ->
                        InputChip(
                            selected = false,
                            onClick = {},
                            label = { Text(tag, fontSize = 12.sp) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove tag $tag",
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { tagViewModel.removeTag(tag) }
                                )
                            },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsAiAndSyncSubPage(
    prefs: UserPreferences,
    aiTestStatus: String?,
    isTestingAi: Boolean,
    calendarSyncScope: String,
    calendarSyncTargetId: Long?,
    availableCalendars: List<AvailableCalendar>,
    calendarSyncStatus: String?,
    onUpdatePreferences: ((UserPreferences) -> UserPreferences) -> Unit,
    onTestGeminiConnection: () -> Unit,
    onSetCalendarSyncScope: (String) -> Unit,
    onLoadAvailableCalendars: () -> Unit,
    onSetTargetCalendar: (Long?) -> Unit,
    onSyncCalendarNow: () -> Unit,
    onNavigateToAccountSync: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Cloud Account Sync Quick Link
        SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
            SettingsQuickLinkRow(
                icon = Icons.Filled.CloudSync,
                iconTint = NeuroFlowThemeV2Colors.BioMint,
                title = "Cloud Account & Backup Sync",
                subtitle = "Manage account sign-in and cross-device backup",
                testTag = "ai_open_account_sync",
                onClick = onNavigateToAccountSync
            )
        }

        // Gemini Flash AI Engine
        SettingsSection(
            title = "Gemini Flash AI Engine",
            subtitle = "Personal BYOK key for task enrichment, slot matching & weekly audits"
        ) {
            SettingsToggleRow(
                label = "Gemini Flash AI Services",
                description = "Uses gemini-flash-latest for task enrichment, circadian slot matching, and weekly avoidance audits",
                checked = prefs.geminiAiEnabled,
                onCheckedChange = { onUpdatePreferences { p -> p.copy(geminiAiEnabled = it) } }
            )
            if (prefs.geminiAiEnabled) {
                Spacer(modifier = Modifier.height(10.dp))
                val isKeyConfigured = prefs.geminiApiKey.isNotBlank()
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isKeyConfigured) {
                        NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
                    } else {
                        NeuroFlowThemeV2Colors.SlateSurfaceAlt
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isKeyConfigured) {
                            "● Active: gemini-flash-latest (Personal BYOK Key)"
                        } else {
                            "○ Offline Mode: Built-in Neuroscience Heuristics Active"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isKeyConfigured) NeuroFlowThemeV2Colors.ElectricIndigo else NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                var apiKey by rememberSaveable(prefs.geminiApiKey) { mutableStateOf(prefs.geminiApiKey) }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        onUpdatePreferences { p -> p.copy(geminiApiKey = it.trim()) }
                    },
                    label = { Text("Gemini API Key (BYOK)") },
                    placeholder = { Text("Enter your Gemini API key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    supportingText = {
                        Text(
                            "Stored 100% privately on-device. Uses gemini-flash-latest with single-call enrichment and 20-min TTL caching.",
                            fontSize = 11.sp,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = onTestGeminiConnection,
                        enabled = !isTestingAi && prefs.geminiApiKey.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        if (isTestingAi) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Testing...", fontSize = 12.sp)
                        } else {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Test AI Connection", fontSize = 12.sp)
                        }
                    }
                }

                if (!aiTestStatus.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val isSuccess = aiTestStatus.startsWith("✅")
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSuccess) {
                            NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = aiTestStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSuccess) NeuroFlowThemeV2Colors.BioMint else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (prefs.adaptiveSystemDirective.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Calibrated Adaptive Directive",
                                style = MaterialTheme.typography.labelMedium,
                                color = NeuroFlowThemeV2Colors.ElectricIndigo,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = prefs.adaptiveSystemDirective,
                                style = MaterialTheme.typography.bodySmall,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Google & Android Calendar Sync
        SettingsSection(
            title = "Google & Android Calendar Sync",
            subtitle = "Sync neuroFlow tasks bidirectionally with your device calendars"
        ) {
            Text(
                text = "Sync Scope",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            val scopes = listOf(
                "ALL_SCHEDULED" to "All Tasks",
                "FROGS_AND_LOCKED" to "Frogs & Locked",
                "DISABLED" to "Disabled"
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                scopes.forEach { (scopeValue, label) ->
                    val isSelected = calendarSyncScope == scopeValue
                    OutlinedButton(
                        onClick = { onSetCalendarSyncScope(scopeValue) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f) else Color.Transparent,
                            contentColor = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo else NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo else NeuroFlowThemeV2Colors.SlateBorder
                        )
                    ) {
                        Text(
                            label,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Target Calendar",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))

            var calendarMenuExpanded by remember { mutableStateOf(false) }
            val targetName = if (calendarSyncTargetId == null) {
                "Primary Calendar (Default)"
            } else {
                availableCalendars.firstOrNull { it.id == calendarSyncTargetId }?.let {
                    "${it.displayName} (${it.accountName})"
                } ?: "Primary Calendar (Default)"
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        onLoadAvailableCalendars()
                        calendarMenuExpanded = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        targetName,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                }

                DropdownMenu(
                    expanded = calendarMenuExpanded,
                    onDismissRequest = { calendarMenuExpanded = false },
                    modifier = Modifier.fillMaxWidth(0.85f)
                ) {
                    DropdownMenuItem(
                        text = { Text("Primary Calendar (Default)") },
                        onClick = {
                            onSetTargetCalendar(null)
                            calendarMenuExpanded = false
                        }
                    )
                    availableCalendars.forEach { cal ->
                        DropdownMenuItem(
                            text = { Text("${cal.displayName} (${cal.accountName})") },
                            onClick = {
                                onSetTargetCalendar(cal.id)
                                calendarMenuExpanded = false
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            OutlinedButton(
                onClick = onSyncCalendarNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sync Now")
            }

            if (prefs.lastCalendarInboundSyncAt > 0L) {
                Spacer(modifier = Modifier.height(6.dp))
                val syncDate = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(prefs.lastCalendarInboundSyncAt))
                Text(
                    text = "Last synced: $syncDate",
                    fontSize = 12.sp,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }

            calendarSyncStatus?.let { status ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = status,
                    fontSize = 12.sp,
                    color = NeuroFlowThemeV2Colors.ElectricIndigo
                )
            }
        }
    }
}

@Composable
internal fun SettingsDataAndAboutSubPage(
    onNavigateToAppGuide: () -> Unit,
    onNavigateToPrivacyPermissions: () -> Unit,
    onSeedSystemsRoadmap: () -> Unit,
    onRequestClearAllData: () -> Unit,
    mlDecisionLogCount: Int = 0,
    onExportMlDecisionLogs: () -> Unit = {},
    onClearMlDecisionLogs: () -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Guides & Permissions
        SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
            SettingsQuickLinkRow(
                icon = Icons.AutoMirrored.Filled.MenuBook,
                iconTint = NeuroFlowThemeV2Colors.ElectricIndigo,
                title = "neuroFlow V2 Operating Manual",
                subtitle = "Circadian biophysics, auto-scheduling & executive protocols",
                testTag = "data_open_app_guide",
                onClick = onNavigateToAppGuide
            )
            SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
            SettingsQuickLinkRow(
                icon = Icons.Filled.VerifiedUser,
                iconTint = NeuroFlowThemeV2Colors.BioMint,
                title = "Privacy & Permissions",
                subtitle = "Why the app asks for powerful Android permissions",
                testTag = "data_open_privacy_permissions",
                onClick = onNavigateToPrivacyPermissions
            )
        }

        // Data Management
        SettingsSection(
            title = "Data Management",
            subtitle = "Seed sample roadmap data or wipe local storage"
        ) {
            OutlinedButton(
                onClick = onSeedSystemsRoadmap,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Filled.AccountTree, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Seed 24-Month Systems Roadmap")
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = onExportMlDecisionLogs,
                enabled = mlDecisionLogCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Export ML Decision Logs ($mlDecisionLogCount)")
            }

            if (mlDecisionLogCount > 0) {
                TextButton(
                    onClick = onClearMlDecisionLogs,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Clear ML Logs",
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = onRequestClearAllData,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.RoseCoral),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.55f))
            ) {
                Icon(Icons.Filled.DeleteForever, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clear All Data")
            }
        }

        // About
        SettingsSection(title = "About neuroFlow") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "neuroFlow v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Circadian productivity & executive focus engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "V2",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeuroFlowThemeV2Colors.ElectricIndigo,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
