package com.neuroflow.app.presentation.v2.insights

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.timeusage.GroupedTimeEntry
import com.neuroflow.app.domain.timeusage.InsightAction
import com.neuroflow.app.domain.timeusage.LedgerBlockRef
import com.neuroflow.app.domain.timeusage.PendingProtectedSlotItem
import com.neuroflow.app.domain.timeusage.SmartGapGuess
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.TimeLeakInsight
import com.neuroflow.app.domain.timeusage.TimeRangePreset
import com.neuroflow.app.domain.timeusage.TimeRangeSelection
import com.neuroflow.app.domain.timeusage.TimeRibbonSegment
import com.neuroflow.app.domain.timeusage.TimeUsageReport
import com.neuroflow.app.domain.timeusage.TopTimeSinkItem
import com.neuroflow.app.domain.timeusage.TrendBucketSlice
import com.neuroflow.app.domain.timeusage.UnclassifiedAppCandidate
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.common.LogTimeBlockPrefill
import com.neuroflow.app.presentation.common.rememberAppIconBitmap
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun bucketColor(bucket: TimeBucket): Color = when (bucket) {
    TimeBucket.DEEP_FOCUS -> NeuroFlowThemeV2Colors.ElectricIndigo
    TimeBucket.SLEEP_RECOVERY -> NeuroFlowThemeV2Colors.DeepViolet
    TimeBucket.LIFE_ROUTINE -> NeuroFlowThemeV2Colors.BioMint
    TimeBucket.WASTED_LEAK -> NeuroFlowThemeV2Colors.PulseCoral
    TimeBucket.INVISIBLE -> NeuroFlowThemeV2Colors.SlateBorder
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultTimeUsageTab(
    report: TimeUsageReport,
    selection: TimeRangeSelection,
    appRulesCount: Int = 0,
    onSelectPreset: (TimeRangePreset) -> Unit,
    onSelectCustomDate: (Long) -> Unit,
    onSelectPastDaysCount: (Int) -> Unit,
    onOpenLogSheet: (LogTimeBlockPrefill) -> Unit,
    onConfirmProtectedSlot: (PendingProtectedSlotItem) -> Unit,
    onSkipProtectedSlot: (PendingProtectedSlotItem) -> Unit,
    onClassifyApp: (packageName: String, appLabel: String, bucketCode: String) -> Unit,
    onQuickTagGap: (SmartGapGuess) -> Unit,
    onConfirmEstimatedSleep: (startMillis: Long, endMillis: Long) -> Unit,
    onOpenCalibrationDetails: () -> Unit,
    onOpenHourlySheet: () -> Unit = {},
    onInsightAction: (InsightAction) -> Unit
) {
    val context = LocalContext.current
    val hasUsagePermission = remember(report.windowEndMillis) {
        BehavioralSupportService.hasUsagePermission(context)
    }

    var expandedBucketCode by rememberSaveable { mutableStateOf<String?>(null) }
    var showMoreRangeMenu by remember { mutableStateOf(false) }
    var showCustomDatePicker by remember { mutableStateOf(false) }
    var showPastXDaysDialog by remember { mutableStateOf(false) }

    val zoneId = remember { ZoneId.systemDefault() }
    val todayDate = remember { LocalDate.now(zoneId) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vault_time_usage_tab"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Period Selector + "+ Log" Action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                PeriodPill(
                    label = "Today",
                    selected = selection.preset == TimeRangePreset.TODAY,
                    testTag = "period_pill_today",
                    onClick = { onSelectPreset(TimeRangePreset.TODAY) }
                )
                PeriodPill(
                    label = "7D",
                    selected = selection.preset == TimeRangePreset.SEVEN_DAYS,
                    testTag = "period_pill_7d",
                    onClick = { onSelectPreset(TimeRangePreset.SEVEN_DAYS) }
                )
                PeriodPill(
                    label = "30D",
                    selected = selection.preset == TimeRangePreset.THIRTY_DAYS,
                    testTag = "period_pill_30d",
                    onClick = { onSelectPreset(TimeRangePreset.THIRTY_DAYS) }
                )

                val isMoreActive = selection.preset !in setOf(
                    TimeRangePreset.TODAY,
                    TimeRangePreset.SEVEN_DAYS,
                    TimeRangePreset.THIRTY_DAYS
                )
                val moreLabel = when (selection.preset) {
                    TimeRangePreset.THIS_WEEK -> "Week"
                    TimeRangePreset.THIS_MONTH -> "Month"
                    TimeRangePreset.PAST_X_DAYS -> "${selection.pastDaysCount}D"
                    TimeRangePreset.ALL_TIME -> "All"
                    TimeRangePreset.CUSTOM_DATE -> selection.customEpochDay?.let {
                        LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
                    } ?: "Date"
                    else -> "More"
                }

                Box {
                    PeriodPill(
                        label = moreLabel,
                        selected = isMoreActive,
                        trailingDropdown = true,
                        testTag = "period_pill_more",
                        onClick = { showMoreRangeMenu = true }
                    )
                    DropdownMenu(
                        expanded = showMoreRangeMenu,
                        onDismissRequest = { showMoreRangeMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("This Week") },
                            onClick = {
                                showMoreRangeMenu = false
                                onSelectPreset(TimeRangePreset.THIS_WEEK)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("This Month (Month-to-Date)") },
                            onClick = {
                                showMoreRangeMenu = false
                                onSelectPreset(TimeRangePreset.THIS_MONTH)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Past X Days…") },
                            onClick = {
                                showMoreRangeMenu = false
                                showPastXDaysDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("All Time") },
                            onClick = {
                                showMoreRangeMenu = false
                                onSelectPreset(TimeRangePreset.ALL_TIME)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Pick Date…") },
                            onClick = {
                                showMoreRangeMenu = false
                                showCustomDatePicker = true
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            FilledTonalButton(
                onClick = { onOpenLogSheet(LogTimeBlockPrefill()) },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f),
                    contentColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_add_time_log_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Log time block", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Log", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
            }
        }

        // Exact Date-Span Caption (clarifies 7D vs 30D vs Month-to-Date vs This Week)
        if (report.windowEndMillis > 0L) {
            val rangeCaption = remember(report.windowStartMillis, report.windowEndMillis, selection.preset, todayDate) {
                val dateFmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
                val startDate = Instant.ofEpochMilli(report.windowStartMillis).atZone(zoneId).toLocalDate()
                val endDate = if (report.windowEndMillis > report.windowStartMillis) {
                    Instant.ofEpochMilli(report.windowEndMillis - 1L).atZone(zoneId).toLocalDate()
                } else {
                    startDate
                }
                val spanDays = (endDate.toEpochDay() - startDate.toEpochDay() + 1).coerceAtLeast(1)
                val rangeStr = if (startDate == endDate) {
                    if (startDate == todayDate) "${startDate.format(dateFmt)} (Today)" else startDate.format(dateFmt)
                } else {
                    "${startDate.format(dateFmt)} – ${endDate.format(dateFmt)} · ${spanDays}d"
                }
                val modeLabel = when (selection.preset) {
                    TimeRangePreset.TODAY -> "Today"
                    TimeRangePreset.SEVEN_DAYS -> "Last 7 Days"
                    TimeRangePreset.THIRTY_DAYS -> "Last 30 Days"
                    TimeRangePreset.THIS_WEEK -> "This Week (Mon–Now)"
                    TimeRangePreset.THIS_MONTH -> "Month-to-Date"
                    TimeRangePreset.PAST_X_DAYS -> "Past ${selection.pastDaysCount} Days"
                    TimeRangePreset.ALL_TIME -> "All Time"
                    TimeRangePreset.CUSTOM_DATE -> "Selected Day"
                }
                "$modeLabel · $rangeStr"
            }
            Text(
                text = rangeCaption,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = NeuroFlowThemeV2Colors.TextTertiary,
                modifier = Modifier
                    .padding(horizontal = 18.dp)
                    .testTag("vault_date_range_caption")
            )
        }

        // 2. Sleep Header Pill
        SleepHeaderPill(
            report = report,
            onConfirmEstimatedSleep = onConfirmEstimatedSleep,
            onOpenLogSleep = {
                onOpenLogSheet(
                    LogTimeBlockPrefill(
                        bucket = TimeBucket.SLEEP_RECOVERY,
                        subtype = "NIGHT_SLEEP",
                        label = "Night Sleep"
                    )
                )
            }
        )

        // 3. Quiet Usage Access Nudge (only if Usage Access is missing)
        if (!hasUsagePermission) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .testTag("vault_usage_access_banner")
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Enable Usage Access to auto-track phone leaks",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Open Usage Access settings",
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // 4. Inline Pending Protected Slots Strip (only when non-empty)
        if (report.pendingProtectedSlots.isNotEmpty()) {
            PendingProtectedSlotsStrip(
                items = report.pendingProtectedSlots,
                onConfirm = onConfirmProtectedSlot,
                onAdjust = { item ->
                    onOpenLogSheet(
                        LogTimeBlockPrefill(
                            epochDay = item.epochDay,
                            startMillis = item.startMillis,
                            endMillis = item.endMillis,
                            bucket = item.mappedBucket,
                            subtype = "PROTECTED_SLOT",
                            label = item.slot.label.ifBlank { item.mappedBucket.displayName },
                            source = com.neuroflow.app.data.local.entity.TimeActivityLogEntity.SOURCE_PROTECTED_SLOT,
                            sourceRefId = item.sourceRefId
                        )
                    )
                },
                onSkip = onSkipProtectedSlot
            )
        }

        // 5. Inline Unclassified Apps Strip (only when >= 15m uncategorized apps exist)
        if (report.unclassifiedApps.isNotEmpty()) {
            UnclassifiedAppsStrip(
                apps = report.unclassifiedApps,
                onClassify = onClassifyApp
            )
        }

        // 6. CARD 1 — Awake Time Spotlight (Donut + 4 Expandable Rows + Day Ribbon / Trend Bars)
        AwakeTimeSpotlightCard(
            report = report,
            expandedBucketCode = expandedBucketCode,
            onToggleBucket = { code ->
                expandedBucketCode = if (expandedBucketCode == code) null else code
            },
            onOpenEntry = { entry ->
                val ref = entry.editableRef
                if (ref is LedgerBlockRef.DayDrillDown) {
                    onSelectCustomDate(ref.epochDay)
                } else {
                    onOpenLogSheet(buildPrefillFromEntry(entry, zoneId))
                }
            },
            onOpenSegment = { seg ->
                onOpenLogSheet(buildPrefillFromSegment(seg, zoneId))
            },
            onOpenHourlySheet = onOpenHourlySheet,
            onSelectDay = onSelectCustomDate,
            onQuickTagGap = onQuickTagGap
        )

        // 7. CARD 2 — Smart Insights & Leak Intelligence + Calibration Details Link
        SmartInsightsCard(
            insights = report.insights,
            paceLabel = report.intelligenceDetails.paceVsBaselineLabel,
            appRulesCount = appRulesCount,
            onInsightAction = { action ->
                when (action) {
                    is InsightAction.OpenCalibrationDetails -> onOpenCalibrationDetails()
                    is InsightAction.TagGap -> onOpenLogSheet(
                        LogTimeBlockPrefill(
                            epochDay = Instant.ofEpochMilli(action.endMillis).atZone(zoneId).toLocalDate().toEpochDay(),
                            startMillis = action.startMillis,
                            endMillis = action.endMillis,
                            bucket = action.suggestedBucket,
                            label = action.suggestedLabel,
                            taskId = action.taskId
                        )
                    )
                    is InsightAction.ConfirmSleep -> {
                        val s = action.startMillis
                        val e = action.endMillis
                        if (s != null && e != null) {
                            onConfirmEstimatedSleep(s, e)
                        } else {
                            onOpenLogSheet(
                                LogTimeBlockPrefill(
                                    bucket = TimeBucket.SLEEP_RECOVERY,
                                    subtype = "NIGHT_SLEEP",
                                    label = "Night Sleep"
                                )
                            )
                        }
                    }
                    else -> onInsightAction(action)
                }
            },
            onOpenCalibrationDetails = onOpenCalibrationDetails
        )

        // 8. CARD 3 — Top Consumers (Merged Activities & Apps)
        if (report.topSinks.isNotEmpty()) {
            TopConsumersCard(
                sinks = report.topSinks,
                appRulesCount = appRulesCount,
                onOpenAppRules = onOpenCalibrationDetails,
                onTapSink = { sink ->
                    val defaultEpochDay = selection.customEpochDay ?: todayDate.toEpochDay()
                    onOpenLogSheet(
                        LogTimeBlockPrefill(
                            epochDay = defaultEpochDay,
                            durationMinutes = sink.totalMinutes.coerceIn(5, 480),
                            bucket = sink.bucket,
                            subtype = if (sink.packageName != null) "APP_LEAK" else "CUSTOM",
                            label = sink.label,
                            packageName = sink.packageName,
                            defaultOverrideAutoSnapshot = sink.autoMinutes > 0 && sink.packageName != null
                        )
                    )
                }
            )
        }
    }

    if (showCustomDatePicker) {
        val maxSelectableUtc = remember(todayDate) {
            todayDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = maxSelectableUtc,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= maxSelectableUtc
            }
        )
        DatePickerDialog(
            onDismissRequest = { showCustomDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { picked ->
                            val pickedDate = Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
                            if (!pickedDate.isAfter(todayDate)) {
                                onSelectCustomDate(pickedDate.toEpochDay())
                            }
                        }
                        showCustomDatePicker = false
                    }
                ) { Text("View Day") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showPastXDaysDialog) {
        var chosenDays by remember { mutableIntStateOf(selection.pastDaysCount) }
        AlertDialog(
            onDismissRequest = { showPastXDaysDialog = false },
            title = { Text("Past X Days", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose how many trailing days to aggregate:",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 14, 45, 90).forEach { d ->
                            FilterChip(
                                selected = chosenDays == d,
                                onClick = { chosenDays = d },
                                label = { Text("${d}d") }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSelectPastDaysCount(chosenDays)
                        showPastXDaysDialog = false
                    }
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showPastXDaysDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private fun buildPrefillFromEntry(entry: GroupedTimeEntry, zoneId: ZoneId): LogTimeBlockPrefill {
    val firstSeg = entry.children.firstOrNull()
    return buildPrefillFromRef(
        ref = entry.editableRef,
        bucket = entry.bucket,
        label = entry.label,
        packageName = entry.packageName,
        totalMinutes = entry.totalMinutes,
        startMillis = firstSeg?.startMillis,
        endMillis = firstSeg?.endMillis,
        zoneId = zoneId
    )
}

internal fun buildPrefillFromSegment(seg: TimeRibbonSegment, zoneId: ZoneId): LogTimeBlockPrefill {
    return buildPrefillFromRef(
        ref = seg.sourceRef,
        bucket = seg.bucket,
        label = seg.title,
        packageName = seg.packageName,
        totalMinutes = seg.durationMinutes.coerceAtLeast(1),
        startMillis = seg.startMillis,
        endMillis = seg.endMillis,
        zoneId = zoneId
    )
}

private fun buildPrefillFromRef(
    ref: LedgerBlockRef?,
    bucket: TimeBucket,
    label: String,
    packageName: String?,
    totalMinutes: Int,
    startMillis: Long?,
    endMillis: Long?,
    zoneId: ZoneId
): LogTimeBlockPrefill {
    val epochDay = endMillis?.let {
        Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay()
    }
    return when (ref) {
        is LedgerBlockRef.ActivityLog -> LogTimeBlockPrefill(
            epochDay = epochDay,
            startMillis = startMillis,
            endMillis = endMillis,
            durationMinutes = totalMinutes,
            bucket = bucket,
            subtype = ref.subtype,
            label = label,
            packageName = ref.packageName,
            notes = ref.notes,
            source = ref.source,
            sourceRefId = ref.sourceRefId,
            editLogId = ref.logId
        )
        is LedgerBlockRef.TaskSession -> LogTimeBlockPrefill(
            epochDay = epochDay,
            startMillis = startMillis,
            endMillis = endMillis,
            durationMinutes = totalMinutes,
            bucket = TimeBucket.DEEP_FOCUS,
            subtype = "TASK_FOCUS",
            label = ref.taskTitle,
            taskId = ref.taskId,
            editSessionId = ref.sessionId
        )
        is LedgerBlockRef.AppUsageSnapshot -> LogTimeBlockPrefill(
            epochDay = ref.epochDay,
            durationMinutes = totalMinutes,
            bucket = bucket,
            subtype = "APP_LEAK",
            label = ref.appLabel,
            packageName = ref.packageName,
            defaultOverrideAutoSnapshot = true
        )
        is LedgerBlockRef.InvisibleGap -> LogTimeBlockPrefill(
            epochDay = epochDay,
            startMillis = ref.startMillis,
            endMillis = ref.endMillis,
            durationMinutes = ref.durationMinutes,
            bucket = TimeBucket.LIFE_ROUTINE,
            label = ""
        )
        else -> LogTimeBlockPrefill(
            epochDay = epochDay,
            startMillis = startMillis,
            endMillis = endMillis,
            durationMinutes = totalMinutes,
            bucket = if (bucket == TimeBucket.INVISIBLE) TimeBucket.LIFE_ROUTINE else bucket,
            label = if (bucket == TimeBucket.INVISIBLE) "" else label,
            packageName = packageName
        )
    }
}

@Composable
private fun PeriodPill(
    label: String,
    selected: Boolean,
    testTag: String,
    trailingDropdown: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f) else NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(
            1.dp,
            if (selected) NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.65f) else NeuroFlowThemeV2Colors.SlateBorder
        ),
        modifier = Modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .testTag(testTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold
                ),
                color = if (selected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextSecondary,
                maxLines = 1
            )
            if (trailingDropdown) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (selected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextTertiary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun SleepHeaderPill(
    report: TimeUsageReport,
    onConfirmEstimatedSleep: (Long, Long) -> Unit,
    onOpenLogSleep: () -> Unit
) {
    val sleep = report.sleepSummary
    val isSingleDay = report.selection.isSingleDay
    val sleepViolet = NeuroFlowThemeV2Colors.DeepViolet

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, sleepViolet.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_sleep_header_pill")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(sleepViolet.copy(alpha = 0.16f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Bedtime,
                        contentDescription = null,
                        tint = sleepViolet,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column {
                    val primaryText = when {
                        isSingleDay && sleep.totalMinutes > 0 ->
                            "Sleep & Recovery · ${formatDurationBrief(sleep.totalMinutes)}"
                        !isSingleDay && sleep.avgMinutesPerNight > 0 ->
                            "Avg Sleep · ${formatDurationBrief(sleep.avgMinutesPerNight)} / night"
                        else -> "No sleep logged for this period"
                    }
                    Text(
                        text = primaryText,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val secondaryText = when {
                        sleep.hasEstimatedAutoDefault -> "Estimated from schedule — tap Confirm to lock"
                        isSingleDay && report.isTodayPartial && report.remainingTodayMinutes > 0 ->
                            "${formatDurationBrief(report.remainingTodayMinutes)} left today"
                        !isSingleDay && sleep.nightCount > 0 -> "${sleep.nightCount} nights recorded"
                        else -> "Tap to log sleep for accurate awake ledger"
                    }
                    Text(
                        text = secondaryText,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (sleep.hasEstimatedAutoDefault && sleep.estimatedStartMillis != null && sleep.estimatedEndMillis != null) {
                FilledTonalButton(
                    onClick = { onConfirmEstimatedSleep(sleep.estimatedStartMillis, sleep.estimatedEndMillis) },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = sleepViolet.copy(alpha = 0.18f),
                        contentColor = sleepViolet
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("vault_confirm_sleep_btn")
                ) {
                    Text("Confirm", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            } else {
                TextButton(
                    onClick = onOpenLogSleep,
                    modifier = Modifier.heightIn(min = 42.dp)
                ) {
                    Text(
                        text = if (sleep.totalMinutes > 0) "Edit" else "Log",
                        color = sleepViolet,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingProtectedSlotsStrip(
    items: List<PendingProtectedSlotItem>,
    onConfirm: (PendingProtectedSlotItem) -> Unit,
    onAdjust: (PendingProtectedSlotItem) -> Unit,
    onSkip: (PendingProtectedSlotItem) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.BioMint.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_pending_protected_slots")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "CONFIRM PROTECTED SLOTS",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                ),
                color = NeuroFlowThemeV2Colors.BioMint
            )
            items.take(3).forEach { item ->
                val title = item.slot.label.ifBlank { item.mappedBucket.displayName }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatDurationBrief(item.slot.durationMinutes)} · ${item.mappedBucket.shortLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = { onConfirm(item) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 42.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Log", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = { onAdjust(item) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 42.dp)
                        ) { Text("Edit", fontSize = 12.sp) }
                        TextButton(
                            onClick = { onSkip(item) },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.heightIn(min = 42.dp)
                        ) { Text("Skip", fontSize = 12.sp, color = NeuroFlowThemeV2Colors.TextTertiary) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnclassifiedAppsStrip(
    apps: List<UnclassifiedAppCandidate>,
    onClassify: (String, String, String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_unclassified_apps_strip")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "TEACH YOUR LEDGER (${apps.size})",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                ),
                color = NeuroFlowThemeV2Colors.WarmAmber
            )
            apps.take(3).forEach { app ->
                val iconBitmap = rememberAppIconBitmap(app.packageName)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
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
                        }
                        Text(
                            text = "${app.appLabel} · ${formatDurationBrief(app.totalMinutes)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        if (app.suggestionReason.isNotBlank()) {
                            Text(
                                text = "· ${app.suggestionReason}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            TimeBucket.DEEP_FOCUS.code to "Focus",
                            TimeBucket.LIFE_ROUTINE.code to "Life",
                            TimeBucket.WASTED_LEAK.code to "Leak",
                            "IGNORED" to "Ignore"
                        ).forEach { (code, label) ->
                            val isSuggested = code == app.suggestedBucket.code
                            val chipAccent = when (code) {
                                TimeBucket.DEEP_FOCUS.code -> NeuroFlowThemeV2Colors.ElectricIndigo
                                TimeBucket.LIFE_ROUTINE.code -> NeuroFlowThemeV2Colors.BioMint
                                TimeBucket.WASTED_LEAK.code -> NeuroFlowThemeV2Colors.PulseCoral
                                else -> NeuroFlowThemeV2Colors.TextTertiary
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSuggested) chipAccent.copy(alpha = 0.18f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSuggested) chipAccent else NeuroFlowThemeV2Colors.SlateBorder
                                ),
                                modifier = Modifier
                                    .heightIn(min = 38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onClassify(app.packageName, app.appLabel, code) }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (isSuggested) "★ $label" else label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (isSuggested) FontWeight.ExtraBold else FontWeight.SemiBold
                                        ),
                                        color = if (isSuggested) chipAccent else NeuroFlowThemeV2Colors.TextSecondary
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

@Composable
private fun AwakeTimeSpotlightCard(
    report: TimeUsageReport,
    expandedBucketCode: String?,
    onToggleBucket: (String) -> Unit,
    onOpenEntry: (GroupedTimeEntry) -> Unit,
    onOpenSegment: (TimeRibbonSegment) -> Unit,
    onOpenHourlySheet: () -> Unit,
    onSelectDay: (Long) -> Unit,
    onQuickTagGap: (SmartGapGuess) -> Unit
) {
    val zoneId = remember { ZoneId.systemDefault() }
    val awakeBuckets = listOf(
        TimeBucket.DEEP_FOCUS,
        TimeBucket.LIFE_ROUTINE,
        TimeBucket.WASTED_LEAK,
        TimeBucket.INVISIBLE
    )
    val awakeTotal = report.awakeWindowDurationMinutes.coerceAtLeast(1)

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_awake_spotlight_card")
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header + Donut Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Canvas Donut Ring (tappable to open Hour-by-Hour Day View)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(134.dp)
                        .clip(CircleShape)
                        .testTag("vault_donut_hourly_btn")
                        .clickable(onClick = onOpenHourlySheet)
                ) {
                    val focusColor = bucketColor(TimeBucket.DEEP_FOCUS)
                    val lifeColor = bucketColor(TimeBucket.LIFE_ROUTINE)
                    val leakColor = bucketColor(TimeBucket.WASTED_LEAK)
                    val invColor = bucketColor(TimeBucket.INVISIBLE).copy(alpha = 0.55f)
                    val trackColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt

                    val sliceData = listOf(
                        report.minutesOf(TimeBucket.DEEP_FOCUS) to focusColor,
                        report.minutesOf(TimeBucket.LIFE_ROUTINE) to lifeColor,
                        report.minutesOf(TimeBucket.WASTED_LEAK) to leakColor,
                        report.minutesOf(TimeBucket.INVISIBLE) to invColor
                    )

                    Canvas(modifier = Modifier.size(130.dp)) {
                        val strokeWidth = 15.dp.toPx()
                        val inset = strokeWidth / 2f
                        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                        val topLeft = Offset(inset, inset)

                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth)
                        )

                        val sum = sliceData.sumOf { it.first }.coerceAtLeast(1)
                        var currentAngle = -90f
                        sliceData.forEach { (mins, color) ->
                            if (mins > 0) {
                                val sweep = (mins.toFloat() / sum.toFloat()) * 360f
                                drawArc(
                                    color = color,
                                    startAngle = currentAngle,
                                    sweepAngle = (sweep - 1.5f).coerceAtLeast(1.5f),
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                )
                                currentAngle += sweep
                            }
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = formatDurationBrief(report.awakeWindowDurationMinutes),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                fontFeatureSettings = "tnum"
                            ),
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = if (report.selection.isSingleDay) "Awake" else "Awake Total",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextTertiary
                        )
                        Text(
                            text = "Tap · Hourly",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    }
                }

                // Right Summary Column
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Where Your Time Went",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    val focusPct = ((report.minutesOf(TimeBucket.DEEP_FOCUS).toFloat() / awakeTotal) * 100f).roundToInt()
                    val leakPct = ((report.minutesOf(TimeBucket.WASTED_LEAK).toFloat() / awakeTotal) * 100f).roundToInt()
                    Text(
                        text = "${focusPct}% Deep Focus · ${leakPct}% Leak",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )

                    report.periodComparison?.let { delta ->
                        val focusDeltaText = delta.focusDeltaPercent?.let { d ->
                            "Focus ${if (d >= 0) "+$d%" else "$d%"}"
                        }
                        val wasteDeltaText = delta.wasteDeltaPercent?.let { d ->
                            "Leak ${if (d >= 0) "+$d%" else "$d%"}"
                        }
                        val line = listOfNotNull(focusDeltaText, wasteDeltaText).joinToString(" · ")
                        if (line.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt
                            ) {
                                Text(
                                    text = "$line ${delta.priorLabel}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowThemeV2Colors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    report.intelligenceDetails.paceVsBaselineLabel?.let { pace ->
                        Text(
                            text = pace,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f))

            // 4 Tappable Expandable Awake Bucket Rows (single progressive disclosure)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                awakeBuckets.forEach { bucket ->
                    val mins = report.minutesOf(bucket)
                    val pct = ((mins.toFloat() / awakeTotal) * 100f).roundToInt().coerceIn(0, 100)
                    val isExpanded = expandedBucketCode == bucket.code
                    val entries = report.groupedBucketItems[bucket].orEmpty()
                    val color = bucketColor(bucket)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isExpanded) NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.7f)
                                else Color.Transparent
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onToggleBucket(bucket.code) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("vault_bucket_row_${bucket.code.lowercase()}"),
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
                                        .clip(CircleShape)
                                        .background(color)
                                )
                                Column {
                                    Text(
                                        text = bucket.displayName,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    if (bucket == TimeBucket.INVISIBLE && entries.isNotEmpty()) {
                                        val invSubtitle = if (report.selection.isSingleDay) {
                                            val wakeStr = formatCompactClock(report.awakeRibbonStartMillis, zoneId)
                                            val sleepHint = if (
                                                report.sleepSummary.totalMinutes == 0 &&
                                                report.awakeRibbonStartMillis > report.windowStartMillis
                                            ) {
                                                " · night sleep unlogged"
                                            } else {
                                                ""
                                            }
                                            "${entries.size} unlogged window${if (entries.size == 1) "" else "s"} after $wakeStr$sleepHint"
                                        } else {
                                            "Tap a day below to inspect exact hours"
                                        }
                                        Text(
                                            text = invSubtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeuroFlowThemeV2Colors.TextTertiary
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = formatDurationBrief(mins),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = NeuroFlowThemeV2Colors.TextTertiary,
                                    modifier = Modifier.width(34.dp)
                                )
                                Icon(
                                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (isExpanded) "Collapse ${bucket.displayName}" else "Expand ${bucket.displayName}",
                                    tint = NeuroFlowThemeV2Colors.TextTertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = isExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 10.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (entries.isEmpty()) {
                                    Text(
                                        text = "No ${bucket.displayName.lowercase()} blocks logged in this range.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NeuroFlowThemeV2Colors.TextTertiary,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                } else {
                                    val displayedEntries = if (bucket == TimeBucket.INVISIBLE) entries else entries.take(8)
                                    displayedEntries.forEach { entry ->
                                        val gapGuess = (entry.editableRef as? LedgerBlockRef.InvisibleGap)?.let {
                                            report.smartGapGuesses[it.startMillis]
                                        }
                                        ExpandedBucketEntryRow(
                                            entry = entry,
                                            gapGuess = gapGuess,
                                            onTapEntry = { onOpenEntry(entry) },
                                            onQuickTagGap = onQuickTagGap
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Visual: Interactive Awake Day Ribbon (single day) OR Clickable Stacked Trend Bars (multi-day)
            if (report.selection.isSingleDay) {
                AwakeDayRibbonBar(
                    report = report,
                    onOpenSegment = onOpenSegment,
                    onQuickTagGap = onQuickTagGap
                )
            } else if (report.trendSlices.isNotEmpty()) {
                MultiDayStackedTrendBars(
                    slices = report.trendSlices,
                    onSelectDay = onSelectDay
                )
            }
        }
    }
}

@Composable
private fun ExpandedBucketEntryRow(
    entry: GroupedTimeEntry,
    gapGuess: SmartGapGuess?,
    onTapEntry: () -> Unit,
    onQuickTagGap: (SmartGapGuess) -> Unit
) {
    val iconBitmap = rememberAppIconBitmap(entry.packageName)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTapEntry)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = entry.label,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(5.dp))
                    )
                }
                Column {
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleText = if (gapGuess != null) {
                        "${entry.subtitle} · Likely ${gapGuess.suggestedLabel}?"
                    } else {
                        entry.subtitle
                    }
                    if (subtitleText.isNotBlank()) {
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (gapGuess != null) {
                    FilledTonalButton(
                        onClick = { onQuickTagGap(gapGuess) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Text("Tag", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = formatDurationBrief(entry.totalMinutes),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }
    }
}

private fun formatCompactClock(millis: Long, zoneId: ZoneId): String {
    val zdt = Instant.ofEpochMilli(millis).atZone(zoneId)
    val h12 = (zdt.hour % 12).let { if (it == 0) 12 else it }
    val suffix = if (zdt.hour < 12) "a" else "p"
    return if (zdt.minute == 0) "$h12$suffix" else String.format(Locale.US, "%d:%02d%s", h12, zdt.minute, suffix)
}

private fun formatFullTimeRange(startMillis: Long, endMillis: Long, zoneId: ZoneId): String {
    val fmt = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
    val s = Instant.ofEpochMilli(startMillis).atZone(zoneId).format(fmt)
    val e = Instant.ofEpochMilli(endMillis).atZone(zoneId).format(fmt)
    return "$s – $e"
}

@Composable
private fun AwakeDayRibbonBar(
    report: TimeUsageReport,
    onOpenSegment: (TimeRibbonSegment) -> Unit,
    onQuickTagGap: (SmartGapGuess) -> Unit
) {
    val startMs = report.awakeRibbonStartMillis
    val endMs = report.windowEndMillis
    val spanMs = (endMs - startMs).coerceAtLeast(60_000L)
    val zoneId = remember { ZoneId.systemDefault() }

    val focusColor = bucketColor(TimeBucket.DEEP_FOCUS)
    val lifeColor = bucketColor(TimeBucket.LIFE_ROUTINE)
    val leakColor = bucketColor(TimeBucket.WASTED_LEAK)
    val sleepColor = bucketColor(TimeBucket.SLEEP_RECOVERY)
    val invBgColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt
    val invBorderColor = bucketColor(TimeBucket.INVISIBLE)
    val tickColor = NeuroFlowThemeV2Colors.SlateBorder
    val highlightLoggedColor = NeuroFlowThemeV2Colors.TextPrimary
    val highlightGapColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow

    var selectedSegmentStartMillis by remember(report.windowStartMillis, report.windowEndMillis) {
        mutableStateOf<Long?>(null)
    }
    val selectedSegment = remember(selectedSegmentStartMillis, report.ribbonSegments) {
        selectedSegmentStartMillis?.let { target ->
            report.ribbonSegments.firstOrNull { it.startMillis == target }
        }
    }
    val unloggedWindows = remember(report.groupedBucketItems) {
        report.groupedBucketItems[TimeBucket.INVISIBLE].orEmpty()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AWAKE DAY TIMELINE",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.7.sp
                ),
                color = NeuroFlowThemeV2Colors.TextTertiary
            )
            Text(
                text = "Tap any stretch to inspect",
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowThemeV2Colors.TextTertiary
            )
        }

        // Interactive 28dp visual bar inside a 48dp touch target
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("vault_awake_day_ribbon")
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(invBgColor)
                    .pointerInput(report.ribbonSegments, startMs, endMs, spanMs) {
                        detectTapGestures { offset ->
                            if (report.ribbonSegments.isEmpty()) return@detectTapGestures
                            val width = size.width.coerceAtLeast(1).toFloat()
                            val fraction = (offset.x / width).coerceIn(0f, 1f)
                            val tappedMs = startMs + (fraction * spanMs.toFloat()).toLong()
                            val hit = report.ribbonSegments.firstOrNull { seg ->
                                val cs = maxOf(seg.startMillis, startMs)
                                val ce = minOf(seg.endMillis, endMs)
                                tappedMs in cs..ce
                            } ?: report.ribbonSegments.minByOrNull { seg ->
                                val mid = (maxOf(seg.startMillis, startMs) + minOf(seg.endMillis, endMs)) / 2L
                                kotlin.math.abs(mid - tappedMs)
                            }
                            if (hit != null) {
                                selectedSegmentStartMillis =
                                    if (selectedSegmentStartMillis == hit.startMillis) null else hit.startMillis
                            }
                        }
                    }
            ) {
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                report.ribbonSegments.forEach { seg ->
                    val clampedStart = maxOf(seg.startMillis, startMs)
                    val clampedEnd = minOf(seg.endMillis, endMs)
                    if (clampedEnd <= clampedStart) return@forEach
                    val x0 = ((clampedStart - startMs).toFloat() / spanMs.toFloat()) * size.width
                    val w = ((clampedEnd - clampedStart).toFloat() / spanMs.toFloat()) * size.width
                    if (seg.bucket == TimeBucket.INVISIBLE) {
                        drawRect(
                            color = invBgColor,
                            topLeft = Offset(x0, 0f),
                            size = Size(w.coerceAtLeast(1.5f), size.height)
                        )
                        if (w >= 6f) {
                            val pad = 2.dp.toPx()
                            drawRoundRect(
                                color = invBorderColor.copy(alpha = 0.75f),
                                topLeft = Offset(x0 + 1f, pad),
                                size = Size((w - 2f).coerceAtLeast(2f), (size.height - pad * 2f).coerceAtLeast(2f)),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                style = Stroke(width = 1.25.dp.toPx(), pathEffect = dashEffect)
                            )
                        }
                    } else {
                        val col = when (seg.bucket) {
                            TimeBucket.DEEP_FOCUS -> focusColor
                            TimeBucket.LIFE_ROUTINE -> lifeColor
                            TimeBucket.WASTED_LEAK -> leakColor
                            TimeBucket.SLEEP_RECOVERY -> sleepColor
                            TimeBucket.INVISIBLE -> invBgColor
                        }
                        drawRect(
                            color = col,
                            topLeft = Offset(x0, 0f),
                            size = Size(w.coerceAtLeast(1.5f), size.height)
                        )
                    }
                }

                // Subtle hourly guide notches along bottom edge
                listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
                    val x = size.width * frac
                    drawLine(
                        color = tickColor.copy(alpha = 0.7f),
                        start = Offset(x, size.height - 4.dp.toPx()),
                        end = Offset(x, size.height),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // Highlight ring for active selection
                selectedSegment?.let { sel ->
                    val cs = maxOf(sel.startMillis, startMs)
                    val ce = minOf(sel.endMillis, endMs)
                    if (ce > cs) {
                        val sx0 = ((cs - startMs).toFloat() / spanMs.toFloat()) * size.width
                        val sw = (((ce - cs).toFloat() / spanMs.toFloat()) * size.width).coerceAtLeast(6f)
                        val strokeCol = if (sel.bucket == TimeBucket.INVISIBLE) highlightGapColor else highlightLoggedColor
                        drawRoundRect(
                            color = strokeCol,
                            topLeft = Offset(sx0.coerceAtMost((size.width - sw).coerceAtLeast(0f)), 1.dp.toPx()),
                            size = Size(sw.coerceAtMost(size.width), size.height - 2.dp.toPx()),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }
        }

        // 5-tick hourly ruler row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf(0.0, 0.25, 0.5, 0.75, 1.0).forEachIndexed { idx, frac ->
                val tickMs = startMs + (spanMs * frac).toLong()
                val label = if (idx == 4 && report.isTodayPartial) {
                    "Now"
                } else {
                    formatCompactClock(tickMs, zoneId)
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = NeuroFlowThemeV2Colors.TextTertiary,
                    maxLines = 1
                )
            }
        }

        // Slim horizontal chronological strip of unlogged windows
        if (unloggedWindows.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "UNLOGGED WINDOWS (${unloggedWindows.size})",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        ),
                        color = NeuroFlowThemeV2Colors.TextTertiary
                    )
                    Text(
                        text = "Morning → Night",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = NeuroFlowThemeV2Colors.TextTertiary
                    )
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_unlogged_windows_strip")
                ) {
                    items(unloggedWindows, key = { it.id }) { entry ->
                        val ref = entry.editableRef as? LedgerBlockRef.InvisibleGap
                        val gapStart = ref?.startMillis ?: entry.children.firstOrNull()?.startMillis
                        val gapEnd = ref?.endMillis ?: entry.children.firstOrNull()?.endMillis
                        val isSelected = gapStart != null && selectedSegmentStartMillis == gapStart
                        val pillText = if (gapStart != null && gapEnd != null) {
                            "${formatCompactClock(gapStart, zoneId)}–${formatCompactClock(gapEnd, zoneId)} · ${formatDurationBrief(entry.totalMinutes)}"
                        } else {
                            "${entry.label} · ${formatDurationBrief(entry.totalMinutes)}"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
                            } else {
                                NeuroFlowThemeV2Colors.SlateSurfaceAlt
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.25.dp else 1.dp,
                                color = if (isSelected) {
                                    NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                } else {
                                    NeuroFlowThemeV2Colors.SlateBorder
                                }
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (gapStart != null) {
                                        selectedSegmentStartMillis =
                                            if (selectedSegmentStartMillis == gapStart) null else gapStart
                                    } else {
                                        entry.children.firstOrNull()?.let(onOpenSegment)
                                    }
                                }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = pillText,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (isSelected) {
                                        NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                    } else {
                                        NeuroFlowThemeV2Colors.TextPrimary
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Smooth inline callout when any timeline block or unlogged pill is selected
        AnimatedVisibility(visible = selectedSegment != null) {
            selectedSegment?.let { seg ->
                val isGap = seg.bucket == TimeBucket.INVISIBLE
                val calloutAccent = if (isGap) {
                    NeuroFlowThemeV2Colors.ElectricIndigoGlow
                } else {
                    bucketColor(seg.bucket)
                }
                val gapGuess = if (isGap) report.smartGapGuesses[seg.startMillis] else null
                val clampedStart = maxOf(seg.startMillis, startMs)
                val clampedEnd = minOf(seg.endMillis, endMs)
                val displayMins = ((clampedEnd - clampedStart).coerceAtLeast(60_000L) / 60_000L).toInt()

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, calloutAccent.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_timeline_selection_callout")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${formatFullTimeRange(clampedStart, clampedEnd, zoneId)} · ${formatDurationBrief(displayMins)}",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                                Text(
                                    text = when {
                                        isGap && gapGuess != null -> "Unlogged window · Likely ${gapGuess.suggestedLabel}?"
                                        isGap -> "Unlogged window"
                                        else -> "${seg.bucket.displayName} · ${seg.title}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isGap) NeuroFlowThemeV2Colors.TextSecondary else calloutAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { selectedSegmentStartMillis = null },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear timeline selection",
                                    tint = NeuroFlowThemeV2Colors.TextTertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isGap && gapGuess != null) {
                                FilledTonalButton(
                                    onClick = {
                                        onQuickTagGap(gapGuess)
                                        selectedSegmentStartMillis = null
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = "Tag ${gapGuess.suggestedLabel}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    onOpenSegment(seg)
                                    selectedSegmentStartMillis = null
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, calloutAccent.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = calloutAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isGap) "Log Time" else "Edit Block",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = calloutAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiDayStackedTrendBars(
    slices: List<TrendBucketSlice>,
    onSelectDay: (Long) -> Unit
) {
    val maxAwake = slices.maxOfOrNull { it.awakeTotalMinutes }?.coerceAtLeast(60) ?: 60
    val focusColor = bucketColor(TimeBucket.DEEP_FOCUS)
    val lifeColor = bucketColor(TimeBucket.LIFE_ROUTINE)
    val leakColor = bucketColor(TimeBucket.WASTED_LEAK)
    val invColor = bucketColor(TimeBucket.INVISIBLE).copy(alpha = 0.35f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AWAKE TREND",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.7.sp
                ),
                color = NeuroFlowThemeV2Colors.TextTertiary
            )
            if (slices.any { it.isSingleDay }) {
                Text(
                    text = "Tap a day to inspect hours",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeuroFlowThemeV2Colors.TextTertiary
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            slices.forEach { slice ->
                val total = slice.awakeTotalMinutes.coerceAtLeast(1)
                val barHeightFraction = (total.toFloat() / maxAwake.toFloat()).coerceIn(0.12f, 1f)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .then(
                            if (slice.isSingleDay) {
                                Modifier.clickable { onSelectDay(slice.startEpochDay) }
                            } else {
                                Modifier
                            }
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height((56f * barHeightFraction).dp)
                            .clip(RoundedCornerShape(4.dp))
                    ) {
                        if (slice.invisibleMinutes > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(slice.invisibleMinutes.toFloat())
                                    .background(invColor)
                            )
                        }
                        if (slice.wastedLeakMinutes > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(slice.wastedLeakMinutes.toFloat())
                                    .background(leakColor)
                            )
                        }
                        if (slice.lifeRoutineMinutes > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(slice.lifeRoutineMinutes.toFloat())
                                    .background(lifeColor)
                            )
                        }
                        if (slice.deepFocusMinutes > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(slice.deepFocusMinutes.toFloat())
                                    .background(focusColor)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = slice.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = NeuroFlowThemeV2Colors.TextTertiary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartInsightsCard(
    insights: List<TimeLeakInsight>,
    paceLabel: String?,
    appRulesCount: Int = 0,
    onInsightAction: (InsightAction) -> Unit,
    onOpenCalibrationDetails: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_smart_insights_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Insights,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Time Intelligence",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
                TextButton(
                    onClick = onOpenCalibrationDetails,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vault_calibration_details_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (appRulesCount > 0) "Rules ($appRulesCount) · Details" else "Details",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    )
                }
            }

            if (insights.isEmpty()) {
                Text(
                    text = paceLabel ?: "Keep logging focus sessions and routines — neuroFlow will surface your highest-leverage patterns here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    lineHeight = 19.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    insights.take(3).forEach { insight ->
                        val accent = bucketColor(insight.accentBucket)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(0.75.dp, accent.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(accent)
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = insight.category.uppercase(Locale.US),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 0.6.sp
                                        ),
                                        color = accent
                                    )
                                    Text(
                                        text = insight.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    Text(
                                        text = insight.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NeuroFlowThemeV2Colors.TextSecondary,
                                        lineHeight = 18.sp
                                    )
                                    if (!insight.actionLabel.isNullOrBlank() && insight.action != null) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        FilledTonalButton(
                                            onClick = { onInsightAction(insight.action) },
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = accent.copy(alpha = 0.16f),
                                                contentColor = accent
                                            ),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.heightIn(min = 40.dp)
                                        ) {
                                            Text(
                                                text = insight.actionLabel,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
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
    }
}

@Composable
private fun TopConsumersCard(
    sinks: List<TopTimeSinkItem>,
    appRulesCount: Int = 0,
    onOpenAppRules: () -> Unit = {},
    onTapSink: (TopTimeSinkItem) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag("vault_top_consumers_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Top Time Consumers",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                if (appRulesCount > 0) {
                    TextButton(
                        onClick = onOpenAppRules,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vault_top_consumers_rules_btn")
                    ) {
                        Text(
                            text = "App Rules ($appRulesCount)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    }
                }
            }
            sinks.take(5).forEach { sink ->
                val accent = bucketColor(sink.bucket)
                val iconBitmap = rememberAppIconBitmap(sink.packageName)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onTapSink(sink) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = sink.label,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accent.copy(alpha = 0.16f))
                            ) {
                                Text(
                                    text = sink.label.take(1).uppercase(),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = accent
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sink.label,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = sink.subtitle.ifBlank { sink.bucket.displayName },
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = formatDurationBrief(sink.totalMinutes),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = accent
                        )
                        Text(
                            text = "${sink.sharePercent}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowThemeV2Colors.TextTertiary
                        )
                    }
                }
            }
        }
    }
}
