package com.neuroflow.app.presentation.v2.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.domain.timeusage.DayHourSlot
import com.neuroflow.app.domain.timeusage.HourBlockSlice
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.TimeUsageHourGridBuilder
import com.neuroflow.app.domain.timeusage.TimeUsageReport
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.common.LogTimeBlockPrefill
import com.neuroflow.app.presentation.common.rememberAppIconBitmap
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VaultHourlyDaySheet(
    epochDay: Long,
    report: TimeUsageReport,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onJumpToday: () -> Unit,
    onOpenPrefill: (LogTimeBlockPrefill) -> Unit,
    onDismiss: () -> Unit
) {
    val zoneId = remember { ZoneId.systemDefault() }
    val todayEpoch = remember { LocalDate.now(zoneId).toEpochDay() }
    val isToday = epochDay >= todayEpoch
    val dateLabel = remember(epochDay, todayEpoch) {
        val date = LocalDate.ofEpochDay(epochDay)
        val formatted = date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
        when (epochDay) {
            todayEpoch -> "$formatted · Today"
            todayEpoch - 1L -> "$formatted · Yesterday"
            else -> formatted
        }
    }

    val hourSlots = remember(report, zoneId) {
        TimeUsageHourGridBuilder.buildDayHourSlots(report, zoneId)
    }
    val overnightSlots = remember(hourSlots) { hourSlots.filter { it.isOvernight } }
    val awakeSlots = remember(hourSlots) { hourSlots.filter { !it.isOvernight } }
    var expandOvernight by remember(epochDay) { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowThemeV2Colors.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp)
                .testTag("vault_hourly_day_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hour-by-Hour Day",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Tap any block to edit, or any unlogged slot to log",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("vault_hourly_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close hour-by-hour sheet",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            // Day Stepper Bar
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onPreviousDay,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("vault_hourly_prev_day_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous day",
                            tint = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        if (!isToday) {
                            TextButton(
                                onClick = onJumpToday,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("vault_hourly_today_btn")
                            ) {
                                Text(
                                    text = "Today",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onNextDay,
                        enabled = !isToday,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("vault_hourly_next_day_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next day",
                            tint = if (isToday) {
                                NeuroFlowThemeV2Colors.TextTertiary.copy(alpha = 0.35f)
                            } else {
                                NeuroFlowThemeV2Colors.TextPrimary
                            }
                        )
                    }
                }
            }

            // Compact 4-Bucket + Sleep Totals Row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(
                    TimeBucket.DEEP_FOCUS to "Focus",
                    TimeBucket.LIFE_ROUTINE to "Life",
                    TimeBucket.WASTED_LEAK to "Leak",
                    TimeBucket.INVISIBLE to "Unlogged"
                ).forEach { (bucket, shortTitle) ->
                    val mins = report.minutesOf(bucket)
                    val accent = bucketColor(bucket)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = accent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "$shortTitle ${formatDurationBrief(mins)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (bucket == TimeBucket.INVISIBLE) NeuroFlowThemeV2Colors.TextSecondary else accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                val sleepMins = report.sleepSummary.totalMinutes
                val sleepAccent = bucketColor(TimeBucket.SLEEP_RECOVERY)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = sleepAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, sleepAccent.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onOpenPrefill(
                                LogTimeBlockPrefill(
                                    epochDay = epochDay,
                                    bucket = TimeBucket.SLEEP_RECOVERY,
                                    subtype = "NIGHT_SLEEP",
                                    label = "Night Sleep"
                                )
                            )
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bedtime,
                            contentDescription = null,
                            tint = sleepAccent,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (sleepMins > 0) "Sleep ${formatDurationBrief(sleepMins)}" else "Log Sleep",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = sleepAccent
                        )
                    }
                }
            }

            HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f))

            // Scrollable Hour-by-Hour Timeline
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .testTag("vault_hourly_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                if (overnightSlots.isNotEmpty()) {
                    item(key = "overnight_header") {
                        val wakeClock = formatHourlyClockShort(report.awakeRibbonStartMillis, zoneId)
                        val sleepMins = report.sleepSummary.totalMinutes
                        val overnightAccent = bucketColor(TimeBucket.SLEEP_RECOVERY)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { expandOvernight = !expandOvernight }
                                .testTag("vault_hourly_overnight_toggle")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bedtime,
                                        contentDescription = null,
                                        tint = overnightAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Overnight (12:00a – $wakeClock)",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = NeuroFlowThemeV2Colors.TextPrimary
                                        )
                                        Text(
                                            text = if (sleepMins > 0) {
                                                "${formatDurationBrief(sleepMins)} sleep recorded"
                                            } else {
                                                "Tap to inspect overnight hours"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NeuroFlowThemeV2Colors.TextTertiary
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = if (expandOvernight) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (expandOvernight) "Collapse overnight" else "Expand overnight",
                                    tint = NeuroFlowThemeV2Colors.TextTertiary
                                )
                            }
                        }
                    }

                    if (expandOvernight) {
                        items(overnightSlots, key = { "night_${it.hourOfDay}" }) { slot ->
                            HourSlotRow(
                                slot = slot,
                                epochDay = epochDay,
                                zoneId = zoneId,
                                onOpenPrefill = onOpenPrefill
                            )
                        }
                    }
                }

                items(awakeSlots, key = { "awake_${it.hourOfDay}" }) { slot ->
                    HourSlotRow(
                        slot = slot,
                        epochDay = epochDay,
                        zoneId = zoneId,
                        onOpenPrefill = onOpenPrefill
                    )
                }
            }
        }
    }
}

@Composable
private fun HourSlotRow(
    slot: DayHourSlot,
    epochDay: Long,
    zoneId: ZoneId,
    onOpenPrefill: (LogTimeBlockPrefill) -> Unit
) {
    val hourLabel = remember(slot.hourOfDay) { formatHourGutterLabel(slot.hourOfDay) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vault_hour_row_${slot.hourOfDay}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Left Hour Gutter
        Column(
            modifier = Modifier
                .width(54.dp)
                .padding(top = 6.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = hourLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (slot.isPartialCurrentHour) FontWeight.ExtraBold else FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = if (slot.isPartialCurrentHour) {
                    NeuroFlowThemeV2Colors.ElectricIndigoGlow
                } else {
                    NeuroFlowThemeV2Colors.TextSecondary
                }
            )
            if (slot.isPartialCurrentHour) {
                Text(
                    text = "NOW",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                )
            }
        }

        // Right Hour Blocks Lane
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (slot.blocks.isEmpty()) {
                UnloggedHourSliceCard(
                    label = "${formatHourlyClockShort(slot.hourStartMillis, zoneId)}–${formatHourlyClockShort(slot.hourEndMillis, zoneId)} · Unlogged",
                    onClick = {
                        onOpenPrefill(
                            LogTimeBlockPrefill(
                                epochDay = epochDay,
                                startMillis = slot.hourStartMillis,
                                endMillis = slot.hourEndMillis,
                                bucket = TimeBucket.LIFE_ROUTINE
                            )
                        )
                    }
                )
            } else {
                slot.blocks.forEach { block ->
                    if (block.bucket == TimeBucket.INVISIBLE) {
                        val rangeLabel = if (block.durationMinutes >= 55 && !slot.isPartialCurrentHour) {
                            "Entire hour unlogged"
                        } else {
                            "${formatHourlyClockShort(block.startMillis, zoneId)}–${formatHourlyClockShort(block.endMillis, zoneId)} · ${formatDurationBrief(block.durationMinutes)} unlogged"
                        }
                        UnloggedHourSliceCard(
                            label = rangeLabel,
                            onClick = { onOpenPrefill(buildPrefillFromSegment(block.sourceSegment, zoneId)) }
                        )
                    } else {
                        LoggedHourSliceCard(
                            block = block,
                            zoneId = zoneId,
                            onClick = { onOpenPrefill(buildPrefillFromSegment(block.sourceSegment, zoneId)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoggedHourSliceCard(
    block: HourBlockSlice,
    zoneId: ZoneId,
    onClick: () -> Unit
) {
    val accent = bucketColor(block.bucket)
    val iconBitmap = rememberAppIconBitmap(block.packageName)
    val contSuffix = when {
        block.isContinuationFromPrevHour && block.continuesIntoNextHour -> " · cont."
        block.isContinuationFromPrevHour -> " · from prev hr"
        block.continuesIntoNextHour -> " · continues"
        else -> ""
    }
    val timeDetail = "${formatHourlyClockShort(block.startMillis, zoneId)}–${formatHourlyClockShort(block.endMillis, zoneId)} · ${formatDurationBrief(block.durationMinutes)}$contSuffix"

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accent)
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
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
                            contentDescription = block.title,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(5.dp))
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = block.title,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${block.bucket.shortLabel} · $timeDetail",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnloggedHourSliceCard(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.8f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = NeuroFlowThemeV2Colors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Log",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                )
            }
        }
    }
}

private fun formatHourGutterLabel(hour24: Int): String {
    val h = hour24.coerceIn(0, 23)
    val amPm = if (h < 12) "AM" else "PM"
    val h12 = when {
        h == 0 -> 12
        h > 12 -> h - 12
        else -> h
    }
    return "$h12 $amPm"
}

private fun formatHourlyClockShort(millis: Long, zoneId: ZoneId): String {
    val zdt = Instant.ofEpochMilli(millis).atZone(zoneId)
    val h12 = (zdt.hour % 12).let { if (it == 0) 12 else it }
    val suffix = if (zdt.hour < 12) "a" else "p"
    return if (zdt.minute == 0) "$h12$suffix" else String.format(Locale.US, "%d:%02d%s", h12, zdt.minute, suffix)
}
