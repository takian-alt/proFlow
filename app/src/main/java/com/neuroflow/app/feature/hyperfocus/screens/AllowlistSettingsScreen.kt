package com.neuroflow.app.feature.hyperfocus.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.neuroflow.app.feature.hyperfocus.HyperFocusViewModel
import com.neuroflow.app.feature.hyperfocus.data.AppCatalogRepository
import com.neuroflow.app.feature.hyperfocus.surface.HyperFocusAppPreset
import com.neuroflow.app.feature.hyperfocus.surface.HyperFocusBlockPolicy
import com.neuroflow.app.feature.hyperfocus.surface.HyperFocusFilterTab
import com.neuroflow.app.feature.hyperfocus.util.AccessibilityUtil
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.onAccentColorForTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Unified, streamlined HyperFocus App Shield manager.
 *
 * Replaces the confusing "Essential" vs. "Allowed" two-tier buttons with a single binary
 * Allowed vs. Blocked rule per app, real app icons, instant auto-saving, 1-tap smart presets,
 * filter tabs (All / Blocked / Allowed), and live Accessibility blocker readiness.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllowlistSettingsScreen(
    viewModel: HyperFocusViewModel,
    onNavigateBack: () -> Unit,
    onStartSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs by viewModel.hyperFocusPrefs.collectAsState()
    val activationMessage by viewModel.activationMessage.collectAsState()

    var apps by remember { mutableStateOf<List<AppCatalogRepository.AppEntry>>(emptyList()) }
    var allowedSet by remember { mutableStateOf(HyperFocusBlockPolicy.unifiedAllowedPackages(prefs)) }
    var hasLocalMutation by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf(HyperFocusFilterTab.ALL) }
    var lastPresetFeedback by remember { mutableStateOf<String?>(null) }
    var isBlockerEnabled by remember {
        mutableStateOf(runCatching { AccessibilityUtil.isAppBlockingServiceEnabled(context) }.getOrDefault(false))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBlockerEnabled = runCatching {
                    AccessibilityUtil.isAppBlockingServiceEnabled(context)
                }.getOrDefault(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(prefs) {
        if (!hasLocalMutation) {
            allowedSet = HyperFocusBlockPolicy.unifiedAllowedPackages(prefs)
        }
    }

    LaunchedEffect(Unit) {
        apps = viewModel.loadEditableApps().sortedBy { it.label.lowercase() }
    }

    fun updateAllowedAndSave(nextAllowed: Set<String>, feedback: String? = null) {
        hasLocalMutation = true
        allowedSet = nextAllowed
        lastPresetFeedback = feedback
        viewModel.clearActivationMessage()
        viewModel.saveAllowedApps(nextAllowed)
    }

    val editablePackageSet = remember(apps) { apps.map { it.packageName }.toSet() }
    val effectiveAllowedEditable = remember(editablePackageSet, allowedSet) {
        allowedSet.intersect(editablePackageSet)
    }
    val allowedCount = effectiveAllowedEditable.size
    val blockedCount = (editablePackageSet.size - allowedCount).coerceAtLeast(0)

    val trimmedQuery = query.trim()
    val visibleApps = remember(apps, effectiveAllowedEditable, trimmedQuery, selectedTab) {
        apps
            .filter { entry ->
                val isAllowed = entry.packageName in effectiveAllowedEditable
                val tabMatches = when (selectedTab) {
                    HyperFocusFilterTab.ALL -> true
                    HyperFocusFilterTab.BLOCKED -> !isAllowed
                    HyperFocusFilterTab.ALLOWED -> isAllowed
                }
                val queryMatches = trimmedQuery.isEmpty() ||
                    entry.label.contains(trimmedQuery, ignoreCase = true) ||
                    entry.packageName.contains(trimmedQuery, ignoreCase = true)
                tabMatches && queryMatches
            }
            .sortedWith(
                compareBy<AppCatalogRepository.AppEntry>(
                    { if (selectedTab == HyperFocusFilterTab.ALL && it.packageName !in effectiveAllowedEditable) 0 else 1 },
                    { it.label.lowercase() }
                )
            )
    }

    val startBlockedReason = when {
        prefs.isActive -> null
        allowedCount == 0 && apps.isNotEmpty() -> "Keep at least 1 app allowed before starting."
        blockedCount == 0 && apps.isNotEmpty() -> "Block at least 1 distracting app so the shield protects you."
        else -> null
    }

    Scaffold(
        modifier = modifier.testTag("hyperfocus_rules_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "HyperFocus Shield",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "Blocked apps are locked out while HyperFocus is on",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = NeuroFlowThemeV2Colors.TextPrimary,
                    navigationIconContentColor = NeuroFlowThemeV2Colors.TextPrimary
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Shield Status & Readiness Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(
                    width = 0.85.dp,
                    color = when {
                        prefs.isActive -> NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.55f)
                        !isBlockerEnabled -> NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.5f)
                        else -> NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (prefs.isActive) Icons.Default.Shield else Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = if (prefs.isActive) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "$blockedCount Blocked · $allowedCount Allowed",
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                                Text(
                                    text = if (prefs.isActive) {
                                        "Shield is active right now · changes sync live"
                                    } else {
                                        "Changes save automatically · system essentials stay safe"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isBlockerEnabled) {
                                NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.16f)
                            } else {
                                NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.16f)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isBlockerEnabled) Icons.Default.GppGood else Icons.Default.GppMaybe,
                                    contentDescription = null,
                                    tint = if (isBlockerEnabled) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.PeakAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = if (isBlockerEnabled) "Ready" else "Needs Setup",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isBlockerEnabled) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowPaletteV2.PeakAmber
                                )
                            }
                        }
                    }

                    if (!isBlockerEnabled) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = NeuroFlowPaletteV2.PeakAmber
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("hyperfocus_enable_accessibility_btn")
                        ) {
                            Text(
                                text = "Enable Accessibility Blocker in Settings",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            val isStrictLocked = prefs.isActive && prefs.strictLockEnabled

            if (isStrictLocked) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hyperfocus_strict_lock_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.RoseCoral,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Strict Lock Active · Allowlist Frozen",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = NeuroFlowThemeV2Colors.RoseCoral
                            )
                            Text(
                                text = "Blocked apps and shield controls cannot be changed until your session finishes.",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary
                            )
                        }
                    }
                }
            }

            // 1-Tap Smart Presets Strip (hidden/frozen under Strict Lock)
            if (!isStrictLocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HyperFocusAppPreset.entries.forEach { preset ->
                        val presetTag = when (preset) {
                            HyperFocusAppPreset.BLOCK_DISTRACTIONS -> "hyperfocus_preset_distractions"
                            HyperFocusAppPreset.STRICT_UTILITIES -> "hyperfocus_preset_strict"
                            HyperFocusAppPreset.ALLOW_ALL -> "hyperfocus_preset_allow_all"
                        }
                        val accent = when (preset) {
                            HyperFocusAppPreset.BLOCK_DISTRACTIONS -> NeuroFlowThemeV2Colors.RoseCoral
                            HyperFocusAppPreset.STRICT_UTILITIES -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                            HyperFocusAppPreset.ALLOW_ALL -> NeuroFlowPaletteV2.OptimalEmerald
                        }
                        Surface(
                            onClick = {
                                val pairs = apps.map { it.packageName to it.label }
                                val computed = HyperFocusBlockPolicy.applyPreset(preset, pairs)
                                val newBlocked = (editablePackageSet - computed).size
                                updateAllowedAndSave(
                                    nextAllowed = computed,
                                    feedback = "${preset.title}: $newBlocked apps blocked"
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = accent.copy(alpha = 0.12f),
                            border = BorderStroke(0.85.dp, accent.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(presetTag)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                                Text(
                                    text = preset.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            // Search Bar
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search apps...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear search",
                                tint = NeuroFlowThemeV2Colors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                    unfocusedBorderColor = NeuroFlowThemeV2Colors.SlateBorder,
                    focusedContainerColor = NeuroFlowThemeV2Colors.SlateSurface,
                    unfocusedContainerColor = NeuroFlowThemeV2Colors.SlateSurface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hyperfocus_search_input")
            )

            // Filter Tabs: All | Blocked (N) | Allowed (N)
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hyperfocus_filter_tabs")
            ) {
                HyperFocusFilterTab.entries.forEachIndexed { index, tab ->
                    val count = when (tab) {
                        HyperFocusFilterTab.ALL -> apps.size
                        HyperFocusFilterTab.BLOCKED -> blockedCount
                        HyperFocusFilterTab.ALLOWED -> allowedCount
                    }
                    SegmentedButton(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = HyperFocusFilterTab.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.22f),
                            activeContentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            inactiveContainerColor = NeuroFlowThemeV2Colors.SlateSurface,
                            inactiveContentColor = NeuroFlowThemeV2Colors.TextSecondary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hyperfocus_tab_${tab.name.lowercase()}")
                    ) {
                        Text(
                            text = "${tab.label} ($count)",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (lastPresetFeedback != null) {
                Text(
                    text = lastPresetFeedback.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowPaletteV2.OptimalEmerald,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // App List with Real Icons & Single Binary Block / Allow Control
            if (visibleApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when {
                            apps.isEmpty() -> "Loading installed apps..."
                            selectedTab == HyperFocusFilterTab.BLOCKED -> "No apps blocked yet. Tap 'Block Distractions' above or tap any app in All."
                            else -> "No matching apps found."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(visibleApps, key = { it.packageName }) { app ->
                        val isAllowed = app.packageName in effectiveAllowedEditable
                        val isLikelyDistraction = remember(app.packageName, app.label) {
                            HyperFocusBlockPolicy.isLikelyDistraction(app.packageName, app.label)
                        }
                        AppAllowBlockRow(
                            label = app.label,
                            packageName = app.packageName,
                            isAllowed = isAllowed,
                            isLikelyDistraction = isLikelyDistraction,
                            isEditable = !isStrictLocked,
                            onToggle = {
                                if (!isStrictLocked) {
                                    val nextAllowed = HyperFocusBlockPolicy.toggleBlocked(
                                        currentAllowed = effectiveAllowedEditable,
                                        packageName = app.packageName,
                                        blocked = isAllowed // if currently allowed -> block it; else allow it
                                    )
                                    updateAllowedAndSave(nextAllowed)
                                }
                            }
                        )
                    }
                }
            }

            activationMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.RoseCoral
                )
            }

            startBlockedReason?.let { reason ->
                Text(
                    text = reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowPaletteV2.PeakAmber
                )
            }

            // Bottom Primary Session Action (Changes already auto-save!)
            if (prefs.isActive && isStrictLocked) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .heightIn(min = 52.dp)
                        .testTag("hyperfocus_strict_locked_footer")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.RoseCoral,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Strict Lock Active · Unlocks Automatically",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                }
            } else if (prefs.isActive) {
                Button(
                    onClick = { viewModel.deactivateSession() },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.RoseCoral,
                        contentColor = onAccentColorForTheme(NeuroFlowThemeV2Colors.RoseCoral)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .heightIn(min = 52.dp)
                        .testTag("hyperfocus_end_shield_btn")
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Turn Off HyperFocus Shield",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            } else {
                Button(
                    onClick = onStartSession,
                    enabled = startBlockedReason == null,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .heightIn(min = 52.dp)
                        .testTag("hyperfocus_start_session_btn")
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Start HyperFocus ($blockedCount Blocked)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

@Composable
private fun AppAllowBlockRow(
    label: String,
    packageName: String,
    isAllowed: Boolean,
    isLikelyDistraction: Boolean,
    isEditable: Boolean = true,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    val appIconBitmap by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName)
                    .toBitmap(width = 96, height = 96)
                    .asImageBitmap()
            }.getOrNull()
        }
    }

    val statusColor = if (isAllowed) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowThemeV2Colors.RoseCoral

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isAllowed) NeuroFlowPaletteV2.SurfaceCard else NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.07f),
        border = BorderStroke(
            width = 0.75.dp,
            color = if (isAllowed) NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)
            else NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isEditable) Modifier.clickable(onClick = onToggle) else Modifier)
            .alpha(if (isEditable) 1f else 0.78f)
            .testTag("hyperfocus_app_row_$packageName")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // App Icon
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(NeuroFlowThemeV2Colors.SlateSurfaceAlt)
                    .alpha(if (isAllowed) 1f else 0.55f),
                contentAlignment = Alignment.Center
            ) {
                val bmp = appIconBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = label.firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            // Clean Name + Status
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isAllowed) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(statusColor, CircleShape)
                    )
                    Text(
                        text = if (isAllowed) {
                            if (isLikelyDistraction) "Allowed · Distraction" else "Allowed"
                        } else {
                            "Blocked during HyperFocus"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!isAllowed) NeuroFlowThemeV2Colors.RoseCoral
                        else if (isLikelyDistraction) NeuroFlowPaletteV2.PeakAmber
                        else NeuroFlowThemeV2Colors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Explicit Unambiguous Binary Pill Toggle (48dp touch height, locked when frozen)
            Surface(
                onClick = onToggle,
                enabled = isEditable,
                shape = RoundedCornerShape(10.dp),
                color = statusColor.copy(alpha = if (isAllowed) 0.12f else 0.2f),
                border = BorderStroke(0.85.dp, statusColor.copy(alpha = 0.5f)),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 96.dp)
                    .testTag("hyperfocus_toggle_$packageName")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (isAllowed) Icons.Default.CheckCircle else Icons.Default.Block,
                        contentDescription = if (isAllowed) "Allowed, tap to block" else "Blocked, tap to allow",
                        tint = statusColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isAllowed) "Allowed" else "Blocked",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = statusColor
                    )
                }
            }
        }
    }
}
