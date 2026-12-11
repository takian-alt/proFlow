package com.neuroflow.app.presentation.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.worker.NotificationCategory
import com.neuroflow.app.worker.NotificationSoundManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPriorityWeights: () -> Unit,
    onNavigateToHyperFocusAllowlist: () -> Unit = {},
    onNavigateToAppGuide: () -> Unit = {},
    onNavigateToPrivacyPermissions: () -> Unit = {},
    onNavigateToMEQQuiz: () -> Unit = {},
    onNavigateToSleepLogs: () -> Unit = {},
    onNavigateToAccountSync: () -> Unit = {},
    onNavigateToLogTime: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val calendarSyncScope by viewModel.calendarSyncScope.collectAsStateWithLifecycle()
    val calendarSyncTargetId by viewModel.calendarSyncTargetId.collectAsStateWithLifecycle()
    val availableCalendars by viewModel.availableCalendars.collectAsStateWithLifecycle()
    val calendarSyncStatus by viewModel.calendarSyncStatus.collectAsStateWithLifecycle()
    val circadianSummary by viewModel.circadianSummary.collectAsStateWithLifecycle()
    val aiTestStatus by viewModel.aiTestStatus.collectAsStateWithLifecycle()
    val isTestingAi by viewModel.isTestingAi.collectAsStateWithLifecycle()
    val seedResult by viewModel.seedResult.collectAsStateWithLifecycle()
    val notificationTestStatus by viewModel.notificationTestStatus.collectAsStateWithLifecycle()

    var activeSubPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showClearTelemetryDialog by remember { mutableStateOf(false) }
    var showDistractingAppsDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(enabled = activeSubPage != null) {
        NotificationSoundManager.stopPreview()
        activeSubPage = null
    }

    DisposableEffect(activeSubPage) {
        onDispose {
            NotificationSoundManager.stopPreview()
        }
    }

    LaunchedEffect(seedResult) {
        seedResult?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSeedResult()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.loadAvailableCalendars()
    }

    Scaffold(
        containerColor = NeuroFlowThemeV2Colors.Obsidian,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = activeSubPage?.title ?: "Settings",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (activeSubPage != null) {
                            Text(
                                text = activeSubPage!!.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (activeSubPage != null) {
                                NotificationSoundManager.stopPreview()
                                activeSubPage = null
                            } else {
                                onNavigateBack()
                            }
                        },
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (activeSubPage != null) "Back to Settings" else "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = NeuroFlowThemeV2Colors.Obsidian,
                    titleContentColor = NeuroFlowThemeV2Colors.TextPrimary,
                    navigationIconContentColor = NeuroFlowThemeV2Colors.TextPrimary
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            AnimatedContent(
                targetState = activeSubPage,
                transitionSpec = {
                    if (targetState != null) {
                        (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { -it / 6 } + fadeOut())
                    } else {
                        (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                            (slideOutHorizontally { it / 6 } + fadeOut())
                    }
                },
                label = "settings_subpage_transition",
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
            ) { page ->
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (page) {
                        null -> SettingsHubContent(
                            prefs = prefs,
                            calendarSyncScope = calendarSyncScope,
                            onOpenSubPage = { activeSubPage = it }
                        )

                        SettingsSubPage.NOTIFICATIONS_AND_SOUNDS -> SettingsNotificationsSubPage(
                            prefs = prefs,
                            notificationTestStatus = notificationTestStatus,
                            onUpdatePreferences = { viewModel.updatePreferences(it) },
                            onPreviewSound = { profile -> viewModel.previewNotificationSound(profile) },
                            onPreviewVibration = { mode -> viewModel.previewVibrationMode(mode) },
                            onSendTestNotification = { category -> viewModel.sendTestNotification(category) },
                            onSendEscalatedTestNotification = { viewModel.sendEscalatedTestNotification() },
                            onSendDuolingoPreviewNotification = { stage -> viewModel.sendDuolingoPreviewNotification(stage) },
                            onPauseDistractionGuardOffDuty2h = { viewModel.pauseDistractionGuardOffDuty2h() },
                            onResetDistractionGuardBackoff = { viewModel.resetDistractionGuardBackoff() },
                            onOpenDistractingApps = {
                                viewModel.loadLaunchableApps()
                                showDistractingAppsDialog = true
                            },
                            onClearTestStatus = { viewModel.clearNotificationTestStatus() }
                        )

                        SettingsSubPage.SMART_ASSISTANT -> SettingsSmartAssistantSubPage(
                            prefs = prefs,
                            onUpdatePreferences = { viewModel.updatePreferences(it) },
                            onSendTestWellnessNudge = { viewModel.sendTestWellnessNudge() }
                        )

                        SettingsSubPage.ENERGY_AND_CHRONOTYPE -> SettingsEnergySubPage(
                            prefs = prefs,
                            circadianSummary = circadianSummary,
                            onUpdatePreferences = { viewModel.updatePreferences(it) },
                            onNavigateToMEQQuiz = onNavigateToMEQQuiz,
                            onNavigateToSleepLogs = onNavigateToSleepLogs,
                            onRequestClearTelemetry = { showClearTelemetryDialog = true }
                        )

                        SettingsSubPage.FOCUS_AND_HYPERFOCUS -> SettingsFocusSubPage(
                            prefs = prefs,
                            snackbarHostState = snackbarHostState,
                            onUpdatePreferences = { viewModel.updatePreferences(it) },
                            onNavigateToPriorityWeights = onNavigateToPriorityWeights,
                            onNavigateToHyperFocusAllowlist = onNavigateToHyperFocusAllowlist,
                            onNavigateToLogTime = onNavigateToLogTime,
                            onOpenDistractingAppsDialog = {
                                viewModel.loadLaunchableApps()
                                showDistractingAppsDialog = true
                            }
                        )

                        SettingsSubPage.APPEARANCE_AND_IDENTITY -> SettingsAppearanceAndIdentitySubPage(
                            prefs = prefs,
                            onSetTheme = { viewModel.setTheme(it) },
                            onSetColorScheme = { viewModel.setColorScheme(it) },
                            onUpdatePreferences = { viewModel.updatePreferences(it) }
                        )

                        SettingsSubPage.AI_AND_SYNC -> SettingsAiAndSyncSubPage(
                            prefs = prefs,
                            aiTestStatus = aiTestStatus,
                            isTestingAi = isTestingAi,
                            calendarSyncScope = calendarSyncScope,
                            calendarSyncTargetId = calendarSyncTargetId,
                            availableCalendars = availableCalendars,
                            calendarSyncStatus = calendarSyncStatus,
                            onUpdatePreferences = { viewModel.updatePreferences(it) },
                            onTestGeminiConnection = { viewModel.testGeminiConnection() },
                            onSetCalendarSyncScope = { viewModel.setCalendarSyncScope(it) },
                            onLoadAvailableCalendars = { viewModel.loadAvailableCalendars() },
                            onSetTargetCalendar = { viewModel.setTargetCalendar(it) },
                            onSyncCalendarNow = { viewModel.syncNow() },
                            onNavigateToAccountSync = onNavigateToAccountSync
                        )

                        SettingsSubPage.DATA_AND_ABOUT -> {
                            val mlDecisionLogCount by viewModel.mlDecisionLogCount.collectAsStateWithLifecycle()
                            LaunchedEffect(Unit) { viewModel.refreshMlDecisionLogCount() }
                            SettingsDataAndAboutSubPage(
                                onNavigateToAppGuide = onNavigateToAppGuide,
                                onNavigateToPrivacyPermissions = onNavigateToPrivacyPermissions,
                                onSeedSystemsRoadmap = { viewModel.seedSystemsRoadmap() },
                                onRequestClearAllData = { showClearDialog = true },
                                mlDecisionLogCount = mlDecisionLogCount,
                                onExportMlDecisionLogs = { viewModel.exportMlDecisionLogs() },
                                onClearMlDecisionLogs = { viewModel.clearMlDecisionLogs() }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }

    if (showDistractingAppsDialog) {
        DistractingAppsDialog(
            initialSelected = prefs.distractingPackages,
            viewModel = viewModel,
            onDismiss = { showDistractingAppsDialog = false },
            onSave = { packages ->
                viewModel.updatePreferences { p -> p.copy(distractingPackages = packages) }
                showDistractingAppsDialog = false
            }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear All Data?") },
            text = {
                Text(
                    "This will permanently delete all app data on this device and reset backup state so old data is not restored after reinstall. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllData()
                    showClearDialog = false
                }) { Text("Delete", color = NeuroFlowThemeV2Colors.RoseCoral) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearTelemetryDialog) {
        AlertDialog(
            onDismissRequest = { showClearTelemetryDialog = false },
            title = { Text("Clear Energy Telemetry?") },
            text = {
                Text("This removes saved energy predictions used for diagnostics and calibration. Live scoring will continue.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearEnergyTelemetry()
                    showClearTelemetryDialog = false
                }) { Text("Clear", color = NeuroFlowThemeV2Colors.RoseCoral) }
            },
            dismissButton = {
                TextButton(onClick = { showClearTelemetryDialog = false }) { Text("Cancel") }
            }
        )
    }
}

internal fun formatAppearanceSubtitle(prefs: UserPreferences): String {
    val themeLabel = when (prefs.theme) {
        AppTheme.SYSTEM -> "System"
        AppTheme.LIGHT -> "Light"
        AppTheme.DARK -> "Dark"
    }
    return buildString {
        append(prefs.colorScheme.displayName)
        append(" · ")
        append("$themeLabel theme")
        if (prefs.amoledDarkEnabled) append(" · AMOLED")
        if (prefs.identityLabel.isNotBlank()) append(" · ${prefs.identityLabel}")
    }
}

@Composable
private fun SettingsHubContent(
    prefs: UserPreferences,
    calendarSyncScope: String,
    onOpenSubPage: (SettingsSubPage) -> Unit
) {
    val deadlinesProfile = NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.DEADLINES)
    val vibrationMode = NotificationSoundManager.resolveVibrationMode(prefs)
    val notificationsSubtitle = buildString {
        append(deadlinesProfile.label)
        append(" · ")
        append(vibrationMode.label)
        append(" vib")
        if (prefs.notificationHeadsUpEnabled) append(" · Heads-up")
    }

    val assistantSubtitle = if (prefs.checkInsMasterEnabled) {
        "Check-ins on · Hydrate every ${prefs.hydrationIntervalMinutes}m"
    } else {
        "Check-ins paused · Tap to configure"
    }

    val energySubtitle = buildString {
        if (!prefs.quizChronotype.isNullOrBlank()) {
            append(prefs.quizChronotype)
            append(" · ")
        }
        append("Wake ${settingsHourLabel(prefs.wakeUpHour)}")
        append(" · Peak ${settingsHourLabel(prefs.peakEnergyStart)}–${settingsHourLabel(prefs.peakEnergyEnd)}")
    }

    val focusHours = prefs.dailyDeepWorkTargetMinutes / 60f
    val focusBudgetText = if (focusHours % 1f == 0f) "${focusHours.toInt()}h" else String.format("%.1fh", focusHours)
    val focusSubtitle = "${prefs.defaultPomodoroMinutes}m sprint · $focusBudgetText budget · " +
        if (prefs.dndEnabled) "DND on" else "DND off"

    val appearanceSubtitle = formatAppearanceSubtitle(prefs)

    val aiLabel = if (prefs.geminiAiEnabled && prefs.geminiApiKey.isNotBlank()) {
        "Gemini BYOK active"
    } else {
        "Offline heuristics"
    }
    val calLabel = when (calendarSyncScope) {
        "ALL_SCHEDULED" -> "All tasks"
        "FROGS_AND_LOCKED" -> "Frogs & Locked"
        else -> "Calendar off"
    }
    val aiSyncSubtitle = "$aiLabel · $calLabel"

    // Group 1: Alerts & Assistant
    SettingsV2GroupHeader("Alerts & Assistant")
    SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
        SettingsHubCategoryRow(
            icon = Icons.Filled.NotificationsActive,
            iconTint = NeuroFlowThemeV2Colors.PulseCoral,
            title = "Notifications & Sounds",
            subtitle = notificationsSubtitle,
            badgeText = "Chimes",
            testTag = "settings_hub_notifications",
            onClick = { onOpenSubPage(SettingsSubPage.NOTIFICATIONS_AND_SOUNDS) }
        )
        SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
        SettingsHubCategoryRow(
            icon = Icons.Filled.AutoAwesome,
            iconTint = NeuroFlowThemeV2Colors.BioMint,
            title = "Smart Assistant & Check-Ins",
            subtitle = assistantSubtitle,
            testTag = "settings_hub_smart_assistant",
            onClick = { onOpenSubPage(SettingsSubPage.SMART_ASSISTANT) }
        )
    }

    // Group 2: Energy & Focus
    SettingsV2GroupHeader("Energy & Focus")
    SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
        SettingsHubCategoryRow(
            icon = Icons.Filled.Bolt,
            iconTint = NeuroFlowThemeV2Colors.SolarAmber,
            title = "Energy, Sleep & Chronotype",
            subtitle = energySubtitle,
            testTag = "settings_hub_energy",
            onClick = { onOpenSubPage(SettingsSubPage.ENERGY_AND_CHRONOTYPE) }
        )
        SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
        SettingsHubCategoryRow(
            icon = Icons.Filled.CenterFocusStrong,
            iconTint = NeuroFlowThemeV2Colors.ElectricIndigo,
            title = "Focus, Schedule & HyperFocus",
            subtitle = focusSubtitle,
            testTag = "settings_hub_focus",
            onClick = { onOpenSubPage(SettingsSubPage.FOCUS_AND_HYPERFOCUS) }
        )
    }

    // Group 3: Workspace & System
    SettingsV2GroupHeader("Workspace & System")
    SettingsV2Card(contentPadding = PaddingValues(0.dp)) {
        SettingsHubCategoryRow(
            icon = Icons.Filled.Palette,
            iconTint = NeuroFlowThemeV2Colors.DeepViolet,
            title = "Appearance & Identity",
            subtitle = appearanceSubtitle,
            testTag = "settings_hub_appearance",
            onClick = { onOpenSubPage(SettingsSubPage.APPEARANCE_AND_IDENTITY) }
        )
        SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
        SettingsHubCategoryRow(
            icon = Icons.Filled.CloudSync,
            iconTint = NeuroFlowThemeV2Colors.BioMint,
            title = "AI Coach & Sync",
            subtitle = aiSyncSubtitle,
            testTag = "settings_hub_ai_sync",
            onClick = { onOpenSubPage(SettingsSubPage.AI_AND_SYNC) }
        )
        SettingsV2Divider(modifier = Modifier.padding(horizontal = 14.dp))
        SettingsHubCategoryRow(
            icon = Icons.Filled.Security,
            iconTint = NeuroFlowThemeV2Colors.TextSecondary,
            title = "Data, Privacy & About",
            subtitle = "Operating manual, permissions & v${BuildConfig.VERSION_NAME}",
            testTag = "settings_hub_data_about",
            onClick = { onOpenSubPage(SettingsSubPage.DATA_AND_ABOUT) }
        )
    }
}

@Composable
private fun DistractingAppsDialog(
    initialSelected: Set<String>,
    viewModel: SettingsViewModel,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    val apps by viewModel.launchableApps.collectAsStateWithLifecycle()
    val appsLoading by viewModel.launchableAppsLoading.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(initialSelected) }
    var query by remember { mutableStateOf("") }
    var flaggedOnly by remember { mutableStateOf(false) }

    val visible = apps.filter { app ->
        val matchesQuery = query.isBlank() ||
            app.label.contains(query, ignoreCase = true) ||
            app.packageName.contains(query, ignoreCase = true)
        val matchesFlagFilter = !flaggedOnly || app.packageName in selected
        matchesQuery && matchesFlagFilter
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close")
                    }
                    Text(
                        "Distracting apps",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${selected.size}")
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = { onSave(selected) }) { Text("Save") }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    singleLine = true,
                    placeholder = { Text("Search installed apps") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) }
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = flaggedOnly,
                        onClick = { flaggedOnly = !flaggedOnly },
                        label = { Text("Flagged only", fontSize = 12.sp) }
                    )
                    Text(
                        "Apps you don't see here can still stay in the list.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (apps.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (appsLoading) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Reading installed apps…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("Couldn't read the installed apps.", fontSize = 13.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = { viewModel.loadLaunchableApps() }) {
                                Text("Try again")
                            }
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(visible, key = { it.packageName }) { app ->
                            AppPickRow(
                                packageName = app.packageName,
                                label = app.label,
                                checked = app.packageName in selected,
                                onToggle = {
                                    selected = if (app.packageName in selected) selected - app.packageName
                                    else selected + app.packageName
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPickRow(
    packageName: String,
    label: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    val icon = remember(packageName) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName).toBitmap(72, 72).asImageBitmap()
        }.getOrNull()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                packageName,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
    }
}
