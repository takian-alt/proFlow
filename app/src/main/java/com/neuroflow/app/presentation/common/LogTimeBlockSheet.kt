package com.neuroflow.app.presentation.common

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.timeusage.SavedTimeBlockRequest
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.TimeRibbonSegment
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

data class LogTimeBlockPrefill(
    val epochDay: Long? = null,
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    val durationMinutes: Int? = null,
    val bucket: TimeBucket = TimeBucket.DEEP_FOCUS,
    val subtype: String = "",
    val label: String = "",
    val packageName: String? = null,
    val taskId: String? = null,
    val notes: String = "",
    val source: String = TimeActivityLogEntity.SOURCE_MANUAL,
    val sourceRefId: String? = null,
    val editLogId: String? = null,
    val editSessionId: String? = null,
    val defaultOverrideAutoSnapshot: Boolean = false
)

private enum class TimeInputMode {
    TIME_RANGE,
    DURATION
}

private data class ActivityPresetTile(
    val label: String,
    val subtype: String,
    val emoji: String
)

private data class InstalledAppTile(
    val packageName: String,
    val appLabel: String,
    val autoMinutesToday: Int
)

private val TIME_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private val DATE_FMT = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

@Composable
fun rememberAppIconBitmap(packageName: String?): ImageBitmap? {
    val context = LocalContext.current
    return remember(packageName) {
        if (packageName.isNullOrBlank()) return@remember null
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToBitmap(drawable, 72)?.asImageBitmap()
        }.getOrNull()
    }
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap
    }
    val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(sizePx) ?: sizePx
    val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(sizePx) ?: sizePx
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}

@Composable
private fun bucketAccent(bucket: TimeBucket): Color = when (bucket) {
    TimeBucket.DEEP_FOCUS -> NeuroFlowThemeV2Colors.ElectricIndigo
    TimeBucket.SLEEP_RECOVERY -> NeuroFlowThemeV2Colors.DeepViolet
    TimeBucket.LIFE_ROUTINE -> NeuroFlowThemeV2Colors.BioMint
    TimeBucket.WASTED_LEAK -> NeuroFlowThemeV2Colors.PulseCoral
    TimeBucket.INVISIBLE -> NeuroFlowThemeV2Colors.TextTertiary
}

data class AppRuleChoice(
    val code: String,
    val shortLabel: String,
    val fullLabel: String
)

val APP_RULE_CHOICES: List<AppRuleChoice> = listOf(
    AppRuleChoice(TimeBucket.DEEP_FOCUS.code, "Focus", "Deep Focus"),
    AppRuleChoice(TimeBucket.LIFE_ROUTINE.code, "Life", "Life & Routine"),
    AppRuleChoice(TimeBucket.WASTED_LEAK.code, "Leak", "Wasted / Leak"),
    AppRuleChoice("IGNORED", "Ignore", "Ignored")
)

fun appRuleBucketDisplayLabel(code: String): String =
    APP_RULE_CHOICES.firstOrNull { it.code == code }?.fullLabel ?: "Uncategorized"

@Composable
fun appRuleAccentColor(code: String): Color = when (code) {
    TimeBucket.DEEP_FOCUS.code -> NeuroFlowThemeV2Colors.ElectricIndigo
    TimeBucket.LIFE_ROUTINE.code -> NeuroFlowThemeV2Colors.BioMint
    TimeBucket.WASTED_LEAK.code -> NeuroFlowThemeV2Colors.PulseCoral
    "IGNORED" -> NeuroFlowThemeV2Colors.WarmAmber
    else -> NeuroFlowThemeV2Colors.TextTertiary
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRuleChipBar(
    currentBucketCode: String?,
    hasSavedRule: Boolean,
    onSelectBucket: (String) -> Unit,
    onRemoveRule: (() -> Unit)? = null,
    tagPrefix: String = "app_rule",
    modifier: Modifier = Modifier
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        APP_RULE_CHOICES.forEach { choice ->
            val isSelected = currentBucketCode == choice.code
            val chipAccent = appRuleAccentColor(choice.code)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) chipAccent.copy(alpha = 0.18f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(
                    width = if (isSelected) 1.25.dp else 1.dp,
                    color = if (isSelected) chipAccent else NeuroFlowThemeV2Colors.SlateBorder
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("${tagPrefix}_${choice.code.lowercase()}")
                    .clickable { onSelectBucket(choice.code) }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = choice.shortLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                        ),
                        color = if (isSelected) chipAccent else NeuroFlowThemeV2Colors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        if (hasSavedRule && onRemoveRule != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = NeuroFlowThemeV2Colors.PulseCoral.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.PulseCoral.copy(alpha = 0.6f)),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("${tagPrefix}_reset")
                    .clickable(onClick = onRemoveRule)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Reset app rule",
                        tint = NeuroFlowThemeV2Colors.PulseCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Reset Rule",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = NeuroFlowThemeV2Colors.PulseCoral,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogTimeBlockSheet(
    prefill: LogTimeBlockPrefill = LogTimeBlockPrefill(),
    tasks: List<TaskEntity> = emptyList(),
    distractingPackages: Set<String> = emptySet(),
    appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    appUsageSnapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
    recentLogs: List<TimeActivityLogEntity> = emptyList(),
    existingSegmentsForOverlap: List<TimeRibbonSegment> = emptyList(),
    smartDefaultGap: Pair<Long, Long>? = null,
    onSave: (SavedTimeBlockRequest) -> Unit,
    onDelete: ((editLogId: String?, editSessionId: String?) -> Unit)? = null,
    onClassifyApp: ((packageName: String, appLabel: String, bucketCode: String) -> Unit)? = null,
    onRemoveAppRule: ((packageName: String, appLabel: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val zoneId = remember { ZoneId.systemDefault() }
    val nowMillis = remember { System.currentTimeMillis() }
    val todayDate = remember(nowMillis) { Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate() }
    val todayEpochDay = remember(todayDate) { todayDate.toEpochDay() }

    val isEditing = prefill.editLogId != null || prefill.editSessionId != null

    val initialRange: Pair<Long, Long> = remember(prefill, smartDefaultGap) {
        when {
            prefill.startMillis != null && prefill.endMillis != null ->
                prefill.startMillis to prefill.endMillis
            prefill.startMillis != null && prefill.durationMinutes != null ->
                prefill.startMillis to (prefill.startMillis + prefill.durationMinutes * 60_000L)
            prefill.durationMinutes != null -> {
                val end = nowMillis
                (end - prefill.durationMinutes * 60_000L) to end
            }
            smartDefaultGap != null -> smartDefaultGap
            else -> (nowMillis - 30 * 60_000L) to nowMillis
        }
    }

    var selectedEpochDay by remember(prefill) {
        mutableLongStateOf(
            prefill.epochDay ?: Instant.ofEpochMilli(initialRange.second).atZone(zoneId).toLocalDate().toEpochDay()
        )
    }
    var selectedBucket by remember(prefill) {
        mutableStateOf(
            if (prefill.bucket == TimeBucket.INVISIBLE) TimeBucket.LIFE_ROUTINE else prefill.bucket
        )
    }
    var selectedSubtype by remember(prefill) {
        mutableStateOf(
            prefill.subtype.ifBlank {
                when (selectedBucket) {
                    TimeBucket.DEEP_FOCUS -> if (prefill.taskId != null) "TASK_FOCUS" else "STANDALONE_FOCUS"
                    TimeBucket.SLEEP_RECOVERY -> "NAP"
                    TimeBucket.LIFE_ROUTINE -> "MEAL"
                    TimeBucket.WASTED_LEAK -> if (prefill.packageName != null) "APP_LEAK" else "SCROLLING"
                    TimeBucket.INVISIBLE -> "CUSTOM"
                }
            }
        )
    }
    var labelText by remember(prefill) { mutableStateOf(prefill.label) }
    var selectedTaskId by remember(prefill) { mutableStateOf(prefill.taskId) }
    var selectedPackageName by remember(prefill) { mutableStateOf(prefill.packageName) }
    var notesText by remember(prefill) { mutableStateOf(prefill.notes) }
    var taskSearchQuery by remember { mutableStateOf("") }

    var inputMode by remember(prefill) {
        mutableStateOf(
            if (prefill.startMillis != null && prefill.endMillis != null) {
                TimeInputMode.TIME_RANGE
            } else if (prefill.defaultOverrideAutoSnapshot || prefill.durationMinutes != null) {
                TimeInputMode.DURATION
            } else if (smartDefaultGap != null) {
                TimeInputMode.TIME_RANGE
            } else {
                TimeInputMode.DURATION
            }
        )
    }

    val initStartZdt = remember(initialRange) { Instant.ofEpochMilli(initialRange.first).atZone(zoneId) }
    val initEndZdt = remember(initialRange) { Instant.ofEpochMilli(initialRange.second).atZone(zoneId) }

    var startHour by remember(initialRange) { mutableIntStateOf(initStartZdt.hour) }
    var startMinute by remember(initialRange) { mutableIntStateOf(initStartZdt.minute) }
    var endHour by remember(initialRange) { mutableIntStateOf(initEndZdt.hour) }
    var endMinute by remember(initialRange) { mutableIntStateOf(initEndZdt.minute) }
    var durationMinutes by remember(initialRange, prefill) {
        mutableIntStateOf(
            prefill.durationMinutes
                ?: ((initialRange.second - initialRange.first) / 60_000L).toInt().coerceIn(5, 720)
        )
    }
    var anchorEndToNow by remember(selectedEpochDay) {
        mutableStateOf(selectedEpochDay == todayEpochDay && prefill.startMillis == null)
    }
    var overrideAutoSnapshot by remember(prefill) {
        mutableStateOf(prefill.defaultOverrideAutoSnapshot)
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var pickingStartTime by remember { mutableStateOf(false) }
    var pickingEndTime by remember { mutableStateOf(false) }

    // Compute resolved start/end millis
    val resolvedInterval: Pair<Long, Long> = remember(
        selectedEpochDay, inputMode, startHour, startMinute, endHour, endMinute, durationMinutes, anchorEndToNow, selectedBucket, selectedSubtype
    ) {
        val date = LocalDate.ofEpochDay(selectedEpochDay)
        if (inputMode == TimeInputMode.TIME_RANGE) {
            val endZdt = date.atTime(LocalTime.of(endHour.coerceIn(0, 23), endMinute.coerceIn(0, 59))).atZone(zoneId)
            var startZdt = date.atTime(LocalTime.of(startHour.coerceIn(0, 23), startMinute.coerceIn(0, 59))).atZone(zoneId)
            if (!startZdt.isBefore(endZdt)) {
                // Cross-midnight (e.g. 11:00 PM -> 7:00 AM)
                startZdt = startZdt.minusDays(1)
            }
            startZdt.toInstant().toEpochMilli() to endZdt.toInstant().toEpochMilli()
        } else {
            val freshNow = System.currentTimeMillis()
            val endMs = if (selectedEpochDay == todayEpochDay && anchorEndToNow) {
                freshNow
            } else {
                val endZdt = date.atTime(LocalTime.of(endHour.coerceIn(0, 23), endMinute.coerceIn(0, 59))).atZone(zoneId)
                endZdt.toInstant().toEpochMilli().coerceAtMost(freshNow)
            }
            val startMs = endMs - durationMinutes.coerceIn(1, 960) * 60_000L
            startMs to endMs
        }
    }

    val computedDurationMinutes = ((resolvedInterval.second - resolvedInterval.first) / 60_000L).toInt().coerceAtLeast(0)

    // Auto-detected phone minutes for the selected app on selectedEpochDay
    val autoDetectedAppMinutes = remember(selectedPackageName, selectedEpochDay, appUsageSnapshots) {
        val pkg = selectedPackageName ?: return@remember 0
        appUsageSnapshots
            .filter { it.epochDay == selectedEpochDay && it.packageName == pkg }
            .sumOf { it.totalDurationMinutes }
    }

    // Visual installed app tiles (distracting + categorized + recently seen snapshots)
    val installedAppTiles: List<InstalledAppTile> = remember(
        distractingPackages, appCategoryRules, appUsageSnapshots, selectedEpochDay
    ) {
        val pm = context.packageManager
        val pkgSet = linkedSetOf<String>()
        if (!prefill.packageName.isNullOrBlank()) pkgSet.add(prefill.packageName)
        appUsageSnapshots
            .filter { it.epochDay == selectedEpochDay }
            .sortedByDescending { it.totalDurationMinutes }
            .forEach { pkgSet.add(it.packageName) }
        appCategoryRules
            .filter { it.bucket == TimeBucket.WASTED_LEAK.code }
            .forEach { pkgSet.add(it.packageName) }
        distractingPackages.forEach { pkgSet.add(it) }

        val labelByPkg = appUsageSnapshots.associate { it.packageName to it.appLabel } +
            appCategoryRules.associate { it.packageName to it.appLabel }
        val minsTodayByPkg = appUsageSnapshots
            .filter { it.epochDay == selectedEpochDay }
            .groupBy { it.packageName }
            .mapValues { (_, list) -> list.sumOf { it.totalDurationMinutes } }

        pkgSet.take(12).map { pkg ->
            val resolvedLabel = labelByPkg[pkg]?.takeIf { it.isNotBlank() } ?: runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrDefault(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() })
            InstalledAppTile(
                packageName = pkg,
                appLabel = resolvedLabel,
                autoMinutesToday = minsTodayByPkg[pkg] ?: 0
            )
        }
    }

    // Recent repeat chips (up to 3 unique labels)
    val recentRepeatLogs = remember(recentLogs) {
        recentLogs
            .filter { it.status == TimeActivityLogEntity.STATUS_LOGGED && it.label.isNotBlank() }
            .sortedByDescending { it.endedAt }
            .distinctBy { "${it.bucket}:${it.label.lowercase()}" }
            .take(3)
    }

    // Live overlap preview
    val overlapPreview: String? = remember(resolvedInterval, existingSegmentsForOverlap) {
        val (s, e) = resolvedInterval
        if (e <= s) return@remember null
        var maxOverlapMins = 0
        var maxOverlapTitle = ""
        existingSegmentsForOverlap.forEach { seg ->
            if (seg.bucket == TimeBucket.INVISIBLE) return@forEach
            val ovStart = maxOf(s, seg.startMillis)
            val ovEnd = minOf(e, seg.endMillis)
            if (ovEnd > ovStart) {
                val mins = ((ovEnd - ovStart) / 60_000L).toInt()
                if (mins > maxOverlapMins) {
                    maxOverlapMins = mins
                    maxOverlapTitle = seg.title
                }
            }
        }
        if (maxOverlapMins >= 2) {
            "Overlaps ${formatDurationBrief(maxOverlapMins)} with $maxOverlapTitle — deduplicated automatically"
        } else {
            null
        }
    }

    val accent = bucketAccent(selectedBucket)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val routinePresets = remember {
        listOf(
            ActivityPresetTile("Meal", "MEAL", "🍽"),
            ActivityPresetTile("Workout", "WORKOUT", "🏋"),
            ActivityPresetTile("Commute", "COMMUTE", "🚗"),
            ActivityPresetTile("Walk", "SUNLIGHT_WALK", "🚶"),
            ActivityPresetTile("Family", "FAMILY", "👨‍👩‍👧"),
            ActivityPresetTile("Chores", "CHORES", "🧹"),
            ActivityPresetTile("Errands", "ERRANDS", "🛒"),
            ActivityPresetTile("Custom", "CUSTOM", "✏️")
        )
    }
    val recoveryPresets = remember {
        listOf(
            ActivityPresetTile("Night Sleep", "NIGHT_SLEEP", "🌙"),
            ActivityPresetTile("Power Nap", "NAP", "😴"),
            ActivityPresetTile("Rest Break", "REST_BREAK", "🌿"),
            ActivityPresetTile("Wind-Down", "WIND_DOWN", "🧘"),
            ActivityPresetTile("Custom", "CUSTOM", "✏️")
        )
    }
    val leakPresets = remember {
        listOf(
            ActivityPresetTile("Scrolling", "SCROLLING", "📱"),
            ActivityPresetTile("Gaming", "GAMING", "🎮"),
            ActivityPresetTile("Procrastinating", "PROCRASTINATION", "🌀"),
            ActivityPresetTile("Video / TV", "VIDEO", "📺"),
            ActivityPresetTile("Custom", "CUSTOM", "✏️")
        )
    }
    val defaultPresetLabels = remember(routinePresets, recoveryPresets, leakPresets) {
        (routinePresets + recoveryPresets + leakPresets).map { it.label.lowercase() }.toSet() +
            setOf("deep focus", "night sleep", "life & routine", "wasted / leak", "custom")
    }
    val applyPresetSelection: (ActivityPresetTile, Boolean) -> Unit = { preset, isNightSleep ->
        selectedSubtype = preset.subtype
        selectedPackageName = null
        overrideAutoSnapshot = false
        val currentLower = labelText.trim().lowercase()
        if (preset.subtype == "CUSTOM") {
            if (currentLower in defaultPresetLabels) {
                labelText = ""
            }
        } else if (labelText.isBlank() || currentLower in defaultPresetLabels) {
            labelText = preset.label
        }
        if (isNightSleep) {
            inputMode = TimeInputMode.TIME_RANGE
            startHour = 23
            startMinute = 0
            endHour = 7
            endMinute = 0
        }
    }

    // Auto-clear package if leaving WASTED_LEAK unless user chose an app explicitly
    LaunchedEffect(selectedBucket) {
        if (selectedBucket != TimeBucket.WASTED_LEAK) {
            overrideAutoSnapshot = false
        }
        if (selectedBucket != TimeBucket.DEEP_FOCUS) {
            selectedTaskId = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("log_time_block_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEditing) "Edit Time Block" else "Log Time Block",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = NeuroFlowPaletteV2.TextPrimary
                    )
                    Text(
                        text = "Retroactive, multi-category, and overlap-safe",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("log_time_sheet_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close log time sheet",
                        tint = NeuroFlowPaletteV2.TextSecondary
                    )
                }
            }

            // Quick App Auto-Track Rule Switcher / Reset (shown when inspecting or tagging an app)
            val inspectedPkg = selectedPackageName?.takeIf { it.isNotBlank() }
            if (inspectedPkg != null && (onClassifyApp != null || onRemoveAppRule != null)) {
                val existingRule = remember(inspectedPkg, appCategoryRules) {
                    appCategoryRules.firstOrNull { it.packageName == inspectedPkg }
                }
                val isDefaultDistracting = inspectedPkg in distractingPackages
                val effectiveStatusCode = existingRule?.bucket ?: if (isDefaultDistracting) {
                    TimeBucket.WASTED_LEAK.code
                } else {
                    "UNCLASSIFIED"
                }
                val effectiveAppLabel = remember(inspectedPkg, existingRule, installedAppTiles, labelText, prefill) {
                    existingRule?.appLabel?.takeIf { it.isNotBlank() }
                        ?: installedAppTiles.firstOrNull { it.packageName == inspectedPkg }?.appLabel
                        ?: prefill.label.takeIf { it.isNotBlank() }
                        ?: labelText.takeIf { it.isNotBlank() }
                        ?: inspectedPkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                }
                val ruleIconBitmap = rememberAppIconBitmap(inspectedPkg)

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("log_time_app_rule_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (ruleIconBitmap != null) {
                                Image(
                                    bitmap = ruleIconBitmap,
                                    contentDescription = effectiveAppLabel,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "$effectiveAppLabel · Auto-Track Rule",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val statusDescription = when {
                                    existingRule != null ->
                                        "Saved rule: ${appRuleBucketDisplayLabel(existingRule.bucket)} across all days"
                                    isDefaultDistracting ->
                                        "Default distracting app (Wasted / Leak)"
                                    else ->
                                        "No saved rule yet — tap to classify"
                                }
                                Text(
                                    text = statusDescription,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowPaletteV2.TextSecondary
                                )
                            }
                        }

                        AppRuleChipBar(
                            currentBucketCode = effectiveStatusCode,
                            hasSavedRule = existingRule != null,
                            onSelectBucket = { code ->
                                onClassifyApp?.invoke(inspectedPkg, effectiveAppLabel, code)
                            },
                            onRemoveRule = if (existingRule != null && onRemoveAppRule != null) {
                                { onRemoveAppRule(inspectedPkg, effectiveAppLabel) }
                            } else {
                                null
                            },
                            tagPrefix = "log_app_rule"
                        )
                    }
                }
            }

            // Recent repeat chips (when not editing)
            if (!isEditing && recentRepeatLogs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "RECENT REPEAT",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = NeuroFlowPaletteV2.TextTertiary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        recentRepeatLogs.forEach { recent ->
                            val rBucket = TimeBucket.fromCode(recent.bucket)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = NeuroFlowPaletteV2.SurfaceElevated,
                                border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        selectedBucket = rBucket
                                        selectedSubtype = recent.subtype
                                        labelText = recent.label
                                        selectedPackageName = recent.packageName
                                        durationMinutes = recent.durationMinutes.coerceIn(5, 240)
                                    }
                            ) {
                                Text(
                                    text = "${recent.label} · ${formatDurationBrief(recent.durationMinutes)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeuroFlowPaletteV2.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 1. Category / Bucket selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "CATEGORY",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = NeuroFlowPaletteV2.TextTertiary
                )
                val selectableBuckets = listOf(
                    TimeBucket.DEEP_FOCUS,
                    TimeBucket.LIFE_ROUTINE,
                    TimeBucket.SLEEP_RECOVERY,
                    TimeBucket.WASTED_LEAK
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    selectableBuckets.forEach { bucket ->
                        val isSelected = selectedBucket == bucket
                        val bAccent = bucketAccent(bucket)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) bAccent.copy(alpha = 0.18f) else NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) bAccent else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("log_bucket_${bucket.code.lowercase()}")
                                .clickable {
                                    selectedBucket = bucket
                                    selectedSubtype = when (bucket) {
                                        TimeBucket.DEEP_FOCUS -> if (selectedTaskId != null) "TASK_FOCUS" else "STANDALONE_FOCUS"
                                        TimeBucket.SLEEP_RECOVERY -> if (selectedSubtype == "NIGHT_SLEEP") "NIGHT_SLEEP" else "NAP"
                                        TimeBucket.LIFE_ROUTINE -> "MEAL"
                                        TimeBucket.WASTED_LEAK -> if (selectedPackageName != null) "APP_LEAK" else "SCROLLING"
                                        TimeBucket.INVISIBLE -> "CUSTOM"
                                    }
                                    if (labelText.trim().lowercase() in defaultPresetLabels) {
                                        labelText = ""
                                    }
                                }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = bucket.shortLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                                    ),
                                    color = if (isSelected) bAccent else NeuroFlowPaletteV2.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 2. Date Selector (Today | Yesterday | Pick Date)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "DATE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = NeuroFlowPaletteV2.TextTertiary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isToday = selectedEpochDay == todayEpochDay
                    val isYesterday = selectedEpochDay == todayEpochDay - 1L
                    val isCustomDate = !isToday && !isYesterday

                    FilterChip(
                        selected = isToday,
                        onClick = { selectedEpochDay = todayEpochDay },
                        label = { Text("Today", fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("log_date_today")
                    )
                    FilterChip(
                        selected = isYesterday,
                        onClick = {
                            selectedEpochDay = todayEpochDay - 1L
                            anchorEndToNow = false
                        },
                        label = { Text("Yesterday", fontWeight = if (isYesterday) FontWeight.Bold else FontWeight.Medium) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("log_date_yesterday")
                    )
                    FilterChip(
                        selected = isCustomDate,
                        onClick = { showDatePicker = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.CalendarToday,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (isCustomDate) {
                                    LocalDate.ofEpochDay(selectedEpochDay).format(DATE_FMT)
                                } else {
                                    "Pick Date"
                                },
                                fontWeight = if (isCustomDate) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("log_date_custom")
                    )
                }
            }

            // 3. Bucket-specific Target Picker (Tasks / Routine Chips / Recovery / Installed Apps & Leak Tiles)
            when (selectedBucket) {
                TimeBucket.DEEP_FOCUS -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "TASK OR FOCUS ACTIVITY",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            ),
                            color = NeuroFlowPaletteV2.TextTertiary
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = selectedTaskId == null,
                                onClick = {
                                    selectedTaskId = null
                                    selectedSubtype = "STANDALONE_FOCUS"
                                    if (labelText.isBlank()) labelText = "Deep Focus"
                                },
                                label = { Text("Standalone Focus") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                        if (tasks.isNotEmpty()) {
                            OutlinedTextField(
                                value = taskSearchQuery,
                                onValueChange = { taskSearchQuery = it },
                                placeholder = { Text("Search active or completed tasks…") },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            val filteredTasks = remember(tasks, taskSearchQuery) {
                                val q = taskSearchQuery.trim().lowercase()
                                tasks
                                    .filter { q.isEmpty() || it.title.lowercase().contains(q) }
                                    .sortedWith(
                                        compareBy<TaskEntity> { it.status == TaskStatus.COMPLETED }
                                            .thenByDescending { it.updatedAt }
                                    )
                                    .take(6)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                filteredTasks.forEach { task ->
                                    val isChosen = selectedTaskId == task.id
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isChosen) accent.copy(alpha = 0.16f) else NeuroFlowPaletteV2.SurfaceElevated,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isChosen) accent else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                selectedTaskId = task.id
                                                selectedSubtype = "TASK_FOCUS"
                                                labelText = task.title
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = task.title,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium
                                                    ),
                                                    color = NeuroFlowPaletteV2.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (task.status == TaskStatus.COMPLETED) {
                                                        "Completed · ${task.totalTimeTrackedMinutes.toInt()}m logged"
                                                    } else if (task.estimatedDurationMinutes > 0) {
                                                        "Active · Est. ${task.estimatedDurationMinutes}m"
                                                    } else {
                                                        "Active task"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = NeuroFlowPaletteV2.TextSecondary
                                                )
                                            }
                                            if (isChosen) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = "Selected task",
                                                    tint = accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                TimeBucket.LIFE_ROUTINE -> {
                    PresetChipGrid(
                        title = "ACTIVITY",
                        presets = routinePresets,
                        selectedSubtype = selectedSubtype,
                        accent = accent,
                        onSelect = { preset -> applyPresetSelection(preset, false) }
                    )
                }

                TimeBucket.SLEEP_RECOVERY -> {
                    PresetChipGrid(
                        title = "RECOVERY TYPE",
                        presets = recoveryPresets,
                        selectedSubtype = selectedSubtype,
                        accent = accent,
                        onSelect = { preset -> applyPresetSelection(preset, preset.subtype == "NIGHT_SLEEP") }
                    )
                }

                TimeBucket.WASTED_LEAK -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PresetChipGrid(
                            title = "ACTIVITY TYPE",
                            presets = leakPresets,
                            selectedSubtype = selectedSubtype,
                            accent = accent,
                            onSelect = { preset -> applyPresetSelection(preset, false) }
                        )

                        if (installedAppTiles.isNotEmpty()) {
                            Text(
                                text = "OR INSTALLED APPS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                ),
                                color = NeuroFlowPaletteV2.TextTertiary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                installedAppTiles.forEach { app ->
                                    val isChosen = selectedPackageName == app.packageName
                                    val iconBitmap = rememberAppIconBitmap(app.packageName)
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isChosen) accent.copy(alpha = 0.16f) else NeuroFlowPaletteV2.SurfaceElevated,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isChosen) accent else NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.45f)
                                        ),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                selectedPackageName = app.packageName
                                                selectedSubtype = "APP_LEAK"
                                                labelText = app.appLabel
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            if (iconBitmap != null) {
                                                Image(
                                                    bitmap = iconBitmap,
                                                    contentDescription = app.appLabel,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                )
                                            } else {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(CircleShape)
                                                        .background(accent.copy(alpha = 0.2f))
                                                ) {
                                                    Text(
                                                        text = app.appLabel.take(1).uppercase(),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = accent
                                                    )
                                                }
                                            }
                                            Column {
                                                Text(
                                                    text = app.appLabel,
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium
                                                    ),
                                                    color = NeuroFlowPaletteV2.TextPrimary,
                                                    maxLines = 1
                                                )
                                                if (app.autoMinutesToday > 0) {
                                                    Text(
                                                        text = "${app.autoMinutesToday}m auto",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                        color = NeuroFlowPaletteV2.TextTertiary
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

                TimeBucket.INVISIBLE -> Unit
            }

            // Custom Name / Label + Notes fields (always visible unless a task or Night Sleep is chosen)
            if (selectedTaskId == null && selectedSubtype != "NIGHT_SLEEP") {
                OutlinedTextField(
                    value = labelText,
                    onValueChange = { labelText = it },
                    label = { Text("Name / Label") },
                    placeholder = { Text("e.g. Daydreaming, Reading, YouTube on TV…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("log_time_label_input")
                )
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("Notes (optional)") },
                    placeholder = { Text("Optional context or details…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("log_time_notes_input")
                )
            }

            // 4. Time Input Mode (Time Range vs Duration)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TIME & DURATION",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = NeuroFlowPaletteV2.TextTertiary
                    )
                    Text(
                        text = formatDurationBrief(computedDurationMinutes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = accent
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = inputMode == TimeInputMode.TIME_RANGE,
                        onClick = { inputMode = TimeInputMode.TIME_RANGE },
                        label = { Text("Time Range") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("log_mode_range")
                    )
                    FilterChip(
                        selected = inputMode == TimeInputMode.DURATION,
                        onClick = { inputMode = TimeInputMode.DURATION },
                        label = { Text("Duration") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("log_mode_duration")
                    )
                }

                if (inputMode == TimeInputMode.TIME_RANGE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { pickingStartTime = true },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("log_start_time_btn")
                        ) {
                            Icon(Icons.Default.AccessTime, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Start ${LocalTime.of(startHour, startMinute).format(TIME_FMT)}",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { pickingEndTime = true },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("log_end_time_btn")
                        ) {
                            Icon(
                                imageVector = if (selectedSubtype == "NIGHT_SLEEP") Icons.Default.Bedtime else Icons.Default.AccessTime,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "End ${LocalTime.of(endHour, endMinute).format(TIME_FMT)}",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(15, 30, 45, 60, 90, 120).forEach { mins ->
                            val isSel = durationMinutes == mins
                            FilterChip(
                                selected = isSel,
                                onClick = { durationMinutes = mins },
                                label = { Text(formatDurationBrief(mins), fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { durationMinutes = (durationMinutes - 15).coerceAtLeast(5) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("-15m") }
                            OutlinedButton(
                                onClick = { durationMinutes = (durationMinutes - 5).coerceAtLeast(5) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("-5m") }
                            OutlinedButton(
                                onClick = { durationMinutes = (durationMinutes + 5).coerceAtMost(720) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("+5m") }
                            OutlinedButton(
                                onClick = { durationMinutes = (durationMinutes + 15).coerceAtMost(720) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("+15m") }
                        }
                    }
                    if (selectedEpochDay == todayEpochDay) {
                        FilterChip(
                            selected = anchorEndToNow,
                            onClick = { anchorEndToNow = !anchorEndToNow },
                            label = { Text(if (anchorEndToNow) "Ending now" else "Ended at ${LocalTime.of(endHour, endMinute).format(TIME_FMT)}") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            // 5. Non-conflicting Auto-Usage Guard (Add extra vs Replace phone's Xm total)
            if (!selectedPackageName.isNullOrBlank() && autoDetectedAppMinutes > 0) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = accent.copy(alpha = 0.09f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Auto-detected ${formatDurationBrief(autoDetectedAppMinutes)} on phone for this day",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowPaletteV2.TextPrimary
                        )
                        if (inputMode == TimeInputMode.DURATION) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = !overrideAutoSnapshot,
                                    onClick = { overrideAutoSnapshot = false },
                                    label = { Text("Add extra (other device)", fontSize = 12.sp) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("log_guard_add_extra")
                                )
                                FilterChip(
                                    selected = overrideAutoSnapshot,
                                    onClick = { overrideAutoSnapshot = true },
                                    label = { Text("Replace ${formatDurationBrief(autoDetectedAppMinutes)} total", fontSize = 12.sp) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("log_guard_replace_total")
                                )
                            }
                        } else {
                            Text(
                                text = "Exact time ranges are merged via sweep-line union — overlapping phone minutes won't double-count.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NeuroFlowPaletteV2.TextSecondary
                            )
                        }
                    }
                }
            }

            // Live Overlap Preview
            if (!overlapPreview.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowPaletteV2.SurfaceElevated,
                    border = BorderStroke(1.dp, NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = overlapPreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            // Action Buttons (Save + optional Delete)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isEditing && onDelete != null) {
                    OutlinedButton(
                        onClick = { onDelete(prefill.editLogId, prefill.editSessionId) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.PulseCoral.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = NeuroFlowThemeV2Colors.PulseCoral),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("log_time_delete_btn")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete block", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", fontWeight = FontWeight.Bold)
                    }
                }

                Button(
                    onClick = {
                        val finalLabel = labelText.trim().ifBlank {
                            when {
                                selectedTaskId != null -> tasks.firstOrNull { it.id == selectedTaskId }?.title ?: "Deep Focus"
                                selectedSubtype == "NIGHT_SLEEP" -> "Night Sleep"
                                else -> selectedBucket.displayName
                            }
                        }
                        onSave(
                            SavedTimeBlockRequest(
                                bucket = selectedBucket,
                                subtype = selectedSubtype.ifBlank { "CUSTOM" },
                                label = finalLabel,
                                startedAt = resolvedInterval.first,
                                endedAt = resolvedInterval.second,
                                packageName = selectedPackageName,
                                overrideAutoSnapshot = overrideAutoSnapshot && inputMode == TimeInputMode.DURATION,
                                taskId = if (selectedBucket == TimeBucket.DEEP_FOCUS) selectedTaskId else null,
                                notes = notesText.trim(),
                                source = prefill.source,
                                sourceRefId = prefill.sourceRefId,
                                editLogId = prefill.editLogId,
                                editSessionId = prefill.editSessionId
                            )
                        )
                    },
                    enabled = computedDurationMinutes >= 1,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = NeuroFlowPaletteV2.onAccentColor(accent)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("log_time_save_btn")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isEditing) "Save Changes" else "Save ${formatDurationBrief(computedDurationMinutes)}",
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }

    // Material 3 Date Picker (rejects future dates)
    if (showDatePicker) {
        val maxSelectableUtc = remember(todayDate) {
            todayDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val initialUtc = remember(selectedEpochDay) {
            LocalDate.ofEpochDay(selectedEpochDay).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialUtc,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= maxSelectableUtc
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { pickedUtc ->
                            val pickedDate = Instant.ofEpochMilli(pickedUtc).atZone(ZoneOffset.UTC).toLocalDate()
                            if (!pickedDate.isAfter(todayDate)) {
                                selectedEpochDay = pickedDate.toEpochDay()
                                if (selectedEpochDay != todayEpochDay) anchorEndToNow = false
                            }
                        }
                        showDatePicker = false
                    }
                ) { Text("Select") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (pickingStartTime) {
        val tpState = rememberTimePickerState(initialHour = startHour, initialMinute = startMinute)
        AlertDialog(
            onDismissRequest = { pickingStartTime = false },
            title = { Text("Start Time", fontWeight = FontWeight.Bold) },
            text = { TimePicker(state = tpState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        startHour = tpState.hour
                        startMinute = tpState.minute
                        pickingStartTime = false
                    }
                ) { Text("Set") }
            },
            dismissButton = {
                TextButton(onClick = { pickingStartTime = false }) { Text("Cancel") }
            }
        )
    }

    if (pickingEndTime) {
        val tpState = rememberTimePickerState(initialHour = endHour, initialMinute = endMinute)
        AlertDialog(
            onDismissRequest = { pickingEndTime = false },
            title = { Text("End Time", fontWeight = FontWeight.Bold) },
            text = { TimePicker(state = tpState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        endHour = tpState.hour
                        endMinute = tpState.minute
                        pickingEndTime = false
                    }
                ) { Text("Set") }
            },
            dismissButton = {
                TextButton(onClick = { pickingEndTime = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetChipGrid(
    title: String,
    presets: List<ActivityPresetTile>,
    selectedSubtype: String,
    accent: Color,
    onSelect: (ActivityPresetTile) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            ),
            color = NeuroFlowPaletteV2.TextTertiary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            presets.forEach { preset ->
                val isSelected = selectedSubtype.equals(preset.subtype, ignoreCase = true)
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(preset) },
                    label = {
                        Text(
                            text = "${preset.emoji} ${preset.label}",
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = accent.copy(alpha = 0.18f),
                        selectedLabelColor = accent
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
    }
}
