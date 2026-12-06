package com.neuroflow.app.feature.hyperfocus.home

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.neuroflow.app.data.badge.toBadgeString
import com.neuroflow.app.feature.hyperfocus.data.AppCatalogRepository
import com.neuroflow.app.feature.hyperfocus.screens.EmergencyControl
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.onAccentColorForTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-memory LRU bitmap cache for launcher tiles so icons are rasterized off the UI thread once
 * and never jank scrolling or recompositions on return to Home.
 */
internal object HomeIconCache {
    private val cache = LruCache<String, ImageBitmap>(128)

    fun get(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun loadOrGet(
        context: Context,
        packageName: String,
        sizePx: Int
    ): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val bitmap = context.packageManager
                    .getApplicationIcon(packageName)
                    .toBitmap(sizePx, sizePx)
                    .asImageBitmap()
                cache.put(packageName, bitmap)
                bitmap
            }.getOrNull()
        }
    }
}

@Composable
fun HyperFocusHomeScreen(
    state: HomeSurfaceState,
    canHandOff: Boolean,
    handoffResolved: Boolean,
    hiddenApps: List<AppCatalogRepository.AppEntry>,
    emergencyAvailable: Boolean,
    onOpenEssential: (String) -> Unit,
    onOpenGate: () -> Unit,
    onEmergencyOpen: (String) -> Unit,
    onDeactivate: () -> Unit,
    onOpenAllowlistEditor: () -> Unit,
    onOpenHomeAppSettings: () -> Unit,
    badgeCounts: Map<String, Int> = emptyMap(),
    isStrictLockActive: Boolean = false,
    onOpenNeuroFlow: () -> Unit = {},
    onOpenTask: (String) -> Unit = { _ -> onOpenNeuroFlow() },
    homePressSignal: Int = 0,
    modifier: Modifier = Modifier
) {
    when (state) {
        HomeSurfaceState.Loading ->
            Box(modifier = modifier.fillMaxSize().background(Color(0xFF050505)))

        HomeSurfaceState.HandOff ->
            if (showsOffPlaceholder(handoffResolved, canHandOff)) OffPlaceholder(
                onOpenAllowlistEditor = onOpenAllowlistEditor,
                onOpenHomeAppSettings = onOpenHomeAppSettings,
                onOpenNeuroFlow = onOpenNeuroFlow,
                modifier = modifier
            )
            // When a hand-off target exists the activity is already finishing without animation.
            else Box(modifier = modifier.fillMaxSize().background(Color(0xFF050505)))

        is HomeSurfaceState.Active -> ActiveSurface(
            state = state,
            hiddenApps = hiddenApps,
            emergencyAvailable = emergencyAvailable,
            onOpenEssential = onOpenEssential,
            onOpenNeuroFlow = onOpenNeuroFlow,
            onOpenTask = onOpenTask,
            onOpenGate = onOpenGate,
            onEmergencyOpen = onEmergencyOpen,
            onDeactivate = onDeactivate,
            badgeCounts = badgeCounts,
            isStrictLockActive = isStrictLockActive,
            homePressSignal = homePressSignal,
            modifier = modifier
        )
    }
}

@Composable
private fun ActiveSurface(
    state: HomeSurfaceState.Active,
    hiddenApps: List<AppCatalogRepository.AppEntry>,
    emergencyAvailable: Boolean,
    onOpenEssential: (String) -> Unit,
    onOpenNeuroFlow: () -> Unit,
    onOpenTask: (String) -> Unit,
    onOpenGate: () -> Unit,
    onEmergencyOpen: (String) -> Unit,
    onDeactivate: () -> Unit,
    badgeCounts: Map<String, Int> = emptyMap(),
    isStrictLockActive: Boolean = false,
    homePressSignal: Int = 0,
    modifier: Modifier = Modifier
) {
    val gridState = rememberLazyGridState()
    val layoutDirection = LocalLayoutDirection.current
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()

    LaunchedEffect(homePressSignal) {
        if (homePressSignal > 0 && gridState.firstVisibleItemIndex > 0) {
            gridState.animateScrollToItem(0)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF050505))) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 84.dp),
            contentPadding = PaddingValues(
                start = safePadding.calculateStartPadding(layoutDirection) + 20.dp,
                end = safePadding.calculateEndPadding(layoutDirection) + 20.dp,
                top = safePadding.calculateTopPadding() + 16.dp,
                bottom = safePadding.calculateBottomPadding() + 24.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "home_header", span = { GridItemSpan(maxLineSpan) }) {
                Header(
                    state = state,
                    hiddenCount = hiddenApps.size,
                    isStrictLockActive = isStrictLockActive,
                    onOpenNeuroFlow = onOpenNeuroFlow,
                    onDeactivate = onDeactivate
                )
            }
            if (!state.isTimeBasedMode && (state.lockedTasks.isNotEmpty() || state.totalLockedTarget > 0)) {
                item(key = "home_locked_tasks", span = { GridItemSpan(maxLineSpan) }) {
                    LockedTasksCard(
                        tasks = state.lockedTasks,
                        completedCount = state.completedLockedCount,
                        totalTarget = state.totalLockedTarget,
                        onOpenTask = onOpenTask,
                        onOpenNeuroFlow = onOpenNeuroFlow
                    )
                }
            }
            items(state.essentials, key = { it.packageName }) { tile ->
                HomeTileView(
                    tile = tile,
                    badgeCount = badgeCounts[tile.packageName] ?: 0,
                    onClick = { onOpenEssential(tile.packageName) }
                )
            }
            item(key = "home_footer", span = { GridItemSpan(maxLineSpan) }) {
                Column(modifier = Modifier.padding(top = 20.dp)) {
                    Button(
                        onClick = onOpenGate,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeuroFlowPaletteV2.SurfaceElevated,
                            contentColor = NeuroFlowThemeV2Colors.TextPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("home_open_gate_btn")
                    ) {
                        Text(
                            text = if (hiddenApps.isEmpty()) "Open the gate"
                            else "Open the gate (${hiddenApps.size} hidden)",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    EmergencyControl(
                        available = emergencyAvailable,
                        hiddenApps = hiddenApps,
                        onConfirm = onEmergencyOpen,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(
    state: HomeSurfaceState.Active,
    hiddenCount: Int,
    isStrictLockActive: Boolean,
    onOpenNeuroFlow: () -> Unit,
    onDeactivate: () -> Unit,
    modifier: Modifier = Modifier
) {
    val passSeconds = state.passSecondsRemaining
    val sessionSeconds = state.sessionRemainingSeconds
    val remainingTasks = (state.totalLockedTarget - state.completedLockedCount).coerceAtLeast(0)
    val remainingLabel = when {
        state.isBreakPassActive && passSeconds != null ->
            "Break · ${formatShortCountdown(passSeconds)} left"
        passSeconds != null && state.passPackage == null ->
            "${formatShortCountdown(passSeconds)} pass"
        passSeconds != null ->
            "${formatShortCountdown(passSeconds)} (${state.passPackage})"
        state.isTimeBasedMode && sessionSeconds != null ->
            "${formatShortCountdown(sessionSeconds)} remaining"
        !state.isTimeBasedMode && state.totalLockedTarget > 0 ->
            if (remainingTasks == 1) "1 task left to unlock"
            else "$remainingTasks of ${state.totalLockedTarget} tasks left"
        else -> "Essentials Only"
    }
    Column(modifier = modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        com.neuroflow.app.presentation.v2.settings.HyperFocusLauncherStatusHeader(
            sessionModeLabel = if (isStrictLockActive) "Strict Lock Active" else "HyperFocus Active",
            remainingTasksOrMinutesLabel = remainingLabel,
            earnedUnlockMinutes = ((passSeconds ?: 0L) / 60L).toInt(),
            cloudBackupSynced = true,
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onOpenNeuroFlow)
                .testTag("home_status_header")
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (hiddenCount == 0) "No app is hidden right now."
                else "$hiddenCount app${if (hiddenCount == 1) "" else "s"} behind the gate.",
                color = NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Surface(
                onClick = onOpenNeuroFlow,
                shape = RoundedCornerShape(10.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .testTag("home_open_neuroflow_btn")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Tasks",
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open neuroFlow tasks",
                        tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        if (isStrictLockActive) {
            Text(
                text = "Strict Lock active — session unlocks automatically on completion.",
                color = NeuroFlowThemeV2Colors.RoseCoral,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                OutlinedButton(
                    onClick = onDeactivate,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.TextSecondary),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("home_end_session_btn")
                ) {
                    Text("End session")
                }
            }
        }
    }
}

@Composable
private fun LockedTasksCard(
    tasks: List<LockedTaskSummary>,
    completedCount: Int,
    totalTarget: Int,
    onOpenTask: (String) -> Unit,
    onOpenNeuroFlow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleTasks = remember(tasks) { tasks.take(4) }
    val overflowCount = (tasks.size - visibleTasks.size).coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .testTag("home_locked_tasks_card")
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "TASKS TO UNLOCK",
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                if (totalTarget > 0) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = NeuroFlowThemeV2Colors.SageGreenContainer,
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "$completedCount/$totalTarget done",
                            color = NeuroFlowThemeV2Colors.BioMint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            if (visibleTasks.isNotEmpty()) {
                visibleTasks.forEachIndexed { index, task ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = NeuroFlowThemeV2Colors.SlateDivider,
                            thickness = 0.5.dp
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenTask(task.id) }
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("home_locked_task_${task.id}")
                    ) {
                        Icon(
                            imageVector = if (task.isCompleted) {
                                Icons.Filled.CheckCircle
                            } else {
                                Icons.Outlined.RadioButtonUnchecked
                            },
                            contentDescription = if (task.isCompleted) "Completed task" else "Remaining task",
                            tint = if (task.isCompleted) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.ElectricIndigo,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = task.title,
                            color = if (task.isCompleted) NeuroFlowThemeV2Colors.TextTertiary else NeuroFlowThemeV2Colors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (task.isCompleted) FontWeight.Normal else FontWeight.Medium,
                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (task.estimatedMinutes > 0 && !task.isCompleted) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = NeuroFlowPaletteV2.SurfaceElevated
                            ) {
                                Text(
                                    text = "${task.estimatedMinutes}m",
                                    color = NeuroFlowThemeV2Colors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.TextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (overflowCount > 0) {
                    HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateDivider, thickness = 0.5.dp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenNeuroFlow)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("home_locked_tasks_overflow_btn")
                    ) {
                        Text(
                            text = "+$overflowCount more in neuroFlow",
                            color = NeuroFlowThemeV2Colors.ElectricIndigo,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open all locked tasks in neuroFlow",
                            tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenNeuroFlow)
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                        .testTag("home_locked_tasks_fallback_btn")
                ) {
                    Text(
                        text = "Open neuroFlow to view remaining tasks",
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open neuroFlow",
                        tint = NeuroFlowThemeV2Colors.ElectricIndigo,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

private fun formatShortCountdown(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hours = clamped / 3600L
    val mins = (clamped % 3600L) / 60L
    val secs = clamped % 60L
    return when {
        hours > 0L -> "${hours}h ${mins}m"
        mins > 0L -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}

@Composable
private fun HomeTileView(
    tile: HomeTile,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val iconSizePx = with(LocalDensity.current) { 56.dp.roundToPx().coerceIn(96, 192) }
    val cachedIcon = remember(tile.packageName) { HomeIconCache.get(tile.packageName) }
    val icon by produceState(initialValue = cachedIcon, key1 = tile.packageName, key2 = iconSizePx) {
        if (value == null) {
            value = HomeIconCache.loadOrGet(context, tile.packageName, iconSizePx)
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp)
            .testTag("home_tile_${tile.packageName}")
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (icon != null) {
                Image(
                    bitmap = icon!!,
                    contentDescription = tile.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
            } else {
                // Smooth fallback monogram while icon loads asynchronously or if uninstalled mid-session.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .background(NeuroFlowPaletteV2.SurfaceElevated, RoundedCornerShape(14.dp))
                ) {
                    Text(
                        text = tile.label.take(1).uppercase(),
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        style = MaterialTheme.typography.titleLarge
                    )
                }
            }
            if (badgeCount > 0) {
                val badgeBg = NeuroFlowThemeV2Colors.RoseCoral
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .background(badgeBg, RoundedCornerShape(10.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = badgeCount.toBadgeString(),
                        color = onAccentColorForTheme(badgeBg),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = tile.label,
            color = NeuroFlowThemeV2Colors.TextPrimary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OffPlaceholder(
    onOpenAllowlistEditor: () -> Unit,
    onOpenHomeAppSettings: () -> Unit,
    onOpenNeuroFlow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF050505))
            .padding(safePadding)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            Text(
                text = "HyperFocus is off",
                color = NeuroFlowThemeV2Colors.TextPrimary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "No other home app on this device could be found. Choose your system home app, or open neuroFlow to start a focus session.",
                color = NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenHomeAppSettings,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.TextPrimary),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Set home app")
                }
                Button(
                    onClick = onOpenNeuroFlow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Open neuroFlow")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenAllowlistEditor,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.TextSecondary),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Edit allowlist")
            }
        }
    }
}
