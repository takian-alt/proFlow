package com.neuroflow.app.presentation.v2.composer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.data.local.entity.ReminderAlertSpec
import com.neuroflow.app.data.local.entity.ReminderCategory
import com.neuroflow.app.data.local.entity.formatCountdown
import com.neuroflow.app.data.local.entity.formatDisplayLabel
import com.neuroflow.app.data.local.entity.localTimeOfDayOffset
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.domain.inference.InferredReminderMetadata
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun reminderCategoryIcon(category: ReminderCategory): ImageVector = when (category) {
    ReminderCategory.EXAM -> Icons.Default.School
    ReminderCategory.DEADLINE -> Icons.Default.Flag
    ReminderCategory.APPOINTMENT -> Icons.Default.Event
    ReminderCategory.TRAVEL -> Icons.Default.Flight
    ReminderCategory.PERSONAL -> Icons.Default.Person
}

@Composable
fun reminderCategoryAccent(category: ReminderCategory): Color = when (category) {
    ReminderCategory.EXAM -> NeuroFlowThemeV2Colors.RoseCoral
    ReminderCategory.DEADLINE -> NeuroFlowPaletteV2.PeakAmber
    ReminderCategory.APPOINTMENT -> NeuroFlowPaletteV2.ReboundCyan
    ReminderCategory.TRAVEL -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
    ReminderCategory.PERSONAL -> NeuroFlowPaletteV2.OptimalEmerald
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerReminderForm(
    rawInput: String,
    onRawInputChange: (String) -> Unit,
    inferredReminder: InferredReminderMetadata,
    effectiveCategory: ReminderCategory,
    effectiveDateMillis: Long,
    effectiveTimeMillis: Long?,
    selectedAlerts: Set<ReminderAlertSpec>,
    notes: String,
    onSelectCategory: (ReminderCategory) -> Unit,
    onSelectQuickDate: (Long) -> Unit,
    onOpenDatePicker: () -> Unit,
    onOpenTimePicker: () -> Unit,
    onClearTime: () -> Unit,
    onToggleAlert: (ReminderAlertSpec) -> Unit,
    onAddAlert: (ReminderAlertSpec) -> Unit,
    onRemoveAlert: (ReminderAlertSpec) -> Unit,
    onOpenAddExactAlertPicker: () -> Unit,
    onNotesChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val todayStart = remember { startOfLocalDay(System.currentTimeMillis()) }
    val previewEntity = remember(inferredReminder.cleanTitle, effectiveCategory, effectiveDateMillis, effectiveTimeMillis) {
        EventReminderEntity(
            title = inferredReminder.cleanTitle.ifBlank { "Upcoming Reminder" },
            category = effectiveCategory,
            eventDateMillis = effectiveDateMillis,
            eventTimeMillis = effectiveTimeMillis
        )
    }
    val countdown = remember(previewEntity) { previewEntity.formatCountdown() }
    val accent = reminderCategoryAccent(effectiveCategory)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("composer_reminder_form"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = rawInput,
            onValueChange = onRawInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("composer_reminder_input"),
            placeholder = {
                Text(
                    text = "e.g. Physics Final Exam May 14 9am",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuroFlowThemeV2Colors.TextTertiary
                )
            },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = NeuroFlowThemeV2Colors.SlateBorder
            )
        )

        // Live deterministic countdown preview card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = accent.copy(alpha = 0.11f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = reminderCategoryIcon(effectiveCategory),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = inferredReminder.cleanTitle.ifBlank { "Separate from daily tasks & energy load" },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = countdown.detailText,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.2f)
                ) {
                    Text(
                        text = countdown.badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Category pills
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Category",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ReminderCategory.entries.forEach { cat ->
                    val isSelected = cat == effectiveCategory
                    val catAccent = reminderCategoryAccent(cat)
                    Surface(
                        onClick = { onSelectCategory(cat) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) catAccent.copy(alpha = 0.2f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(1.dp, if (isSelected) catAccent else NeuroFlowThemeV2Colors.SlateBorder),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("reminder_cat_${cat.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = reminderCategoryIcon(cat),
                                contentDescription = null,
                                tint = if (isSelected) catAccent else NeuroFlowThemeV2Colors.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = cat.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) catAccent else NeuroFlowThemeV2Colors.TextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Date & Time quick presets + pickers
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Date & Time",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "Tomorrow" to (todayStart + ONE_DAY_MILLIS),
                    "+3 days" to (todayStart + 3 * ONE_DAY_MILLIS),
                    "+1 week" to (todayStart + 7 * ONE_DAY_MILLIS)
                ).forEach { (label, targetMs) ->
                    val isSelected = startOfLocalDay(effectiveDateMillis) == startOfLocalDay(targetMs)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectQuickDate(targetMs) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onOpenDatePicker)
                        .testTag("reminder_pick_date_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                        Text(
                            text = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(effectiveDateMillis)),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onOpenTimePicker)
                        .testTag("reminder_pick_time_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                        Text(
                            text = effectiveTimeMillis?.let {
                                val off = if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it
                                val h = (off / 3_600_000L).toInt().coerceIn(0, 23)
                                val m = ((off % 3_600_000L) / 60_000L).toInt().coerceIn(0, 59)
                                String.format(Locale.US, "%02d:%02d", h, m)
                            } ?: "All day",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        if (effectiveTimeMillis != null) {
                            IconButton(onClick = onClearTime, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Clear reminder time", tint = NeuroFlowThemeV2Colors.TextTertiary, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }
        }

        // Scheduled Alert Notifications (Presets + Unlimited Manual Custom Alerts)
        val presetOffsets = remember {
            listOf(
                10080L to "1 week before",
                1440L to "1 day before",
                60L to "1 hour before",
                0L to "At time"
            )
        }
        val presetSpecs = remember(presetOffsets) {
            presetOffsets.map { ReminderAlertSpec.BeforeMinutes(it.first) }.toSet()
        }
        val customAlerts = remember(selectedAlerts, presetSpecs) {
            selectedAlerts
                .filterNot { it in presetSpecs }
                .sortedWith(
                    compareBy<ReminderAlertSpec>(
                        { if (it is ReminderAlertSpec.ExactTime) 1 else 0 },
                        {
                            when (it) {
                                is ReminderAlertSpec.BeforeMinutes -> -it.minutes
                                is ReminderAlertSpec.ExactTime -> it.epochMillis
                            }
                        }
                    )
                )
        }
        var showCustomBeforeBuilder by remember { mutableStateOf(false) }
        var customValueText by remember { mutableStateOf("2") }
        var customUnitIndex by remember { mutableIntStateOf(2) } // 0=Min, 1=Hours, 2=Days, 3=Weeks
        val customUnits = remember {
            listOf(
                "Min" to 1L,
                "Hours" to 60L,
                "Days" to 1440L,
                "Weeks" to 10080L
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                    Text(
                        text = "Alert Notifications",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${selectedAlerts.size} ${if (selectedAlerts.size == 1) "alert" else "alerts"}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                presetOffsets.forEach { (offsetMin, label) ->
                    val spec = ReminderAlertSpec.BeforeMinutes(offsetMin)
                    val isSelected = spec in selectedAlerts
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleAlert(spec) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("reminder_alert_$offsetMin")
                    )
                }
            }

            // Manually added custom alerts (unlimited, each removable with 1 tap)
            if (customAlerts.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("reminder_custom_alerts_list")
                ) {
                    customAlerts.forEach { spec ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveAlert(spec) },
                            label = {
                                Text(
                                    text = spec.formatDisplayLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove alert",
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            // Add-more manual alert buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showCustomBeforeBuilder = !showCustomBeforeBuilder },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (showCustomBeforeBuilder) accent else NeuroFlowThemeV2Colors.SlateBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("reminder_add_custom_before_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Custom Before",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onOpenAddExactAlertPicker,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("reminder_add_exact_time_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.AddAlarm,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Exact Date & Time",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Inline custom relative lead-time builder
            if (showCustomBeforeBuilder) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(0.85.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reminder_custom_before_builder")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customValueText,
                                onValueChange = { input ->
                                    customValueText = input.filter { it.isDigit() }.take(3)
                                },
                                label = { Text("Amount") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .width(96.dp)
                                    .testTag("reminder_custom_amount_input")
                            )
                            Button(
                                onClick = {
                                    val count = customValueText.toLongOrNull()?.coerceIn(1L, 365L) ?: return@Button
                                    val multiplier = customUnits[customUnitIndex].second
                                    onAddAlert(ReminderAlertSpec.BeforeMinutes(count * multiplier))
                                    showCustomBeforeBuilder = false
                                },
                                enabled = (customValueText.toLongOrNull() ?: 0L) > 0L,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("reminder_confirm_custom_before_btn")
                            ) {
                                Text(
                                    text = "Add ${customValueText.ifBlank { "—" }} ${customUnits[customUnitIndex].first.lowercase()} before",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            customUnits.forEachIndexed { idx, (unitLabel, _) ->
                                FilterChip(
                                    selected = customUnitIndex == idx,
                                    onClick = { customUnitIndex = idx },
                                    label = {
                                        Text(
                                            text = unitLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = notes,
            onValueChange = onNotesChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Notes (room, syllabus, booking ref...)") },
            minLines = 2,
            maxLines = 3,
            shape = RoundedCornerShape(10.dp)
        )
    }
}
