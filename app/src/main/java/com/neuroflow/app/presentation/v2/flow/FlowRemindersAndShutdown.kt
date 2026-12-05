package com.neuroflow.app.presentation.v2.flow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.formatCountdown
import com.neuroflow.app.data.local.entity.formatDisplayLabel
import com.neuroflow.app.data.local.entity.parsedAlertSpecs
import com.neuroflow.app.data.local.entity.resolveEventEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.assistant.EveningShutdownSummary
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.presentation.v2.composer.reminderCategoryAccent
import com.neuroflow.app.presentation.v2.composer.reminderCategoryIcon
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FlowUpcomingRemindersStrip(
    reminders: List<EventReminderEntity>,
    nowMillis: Long,
    onReminderClick: (EventReminderEntity) -> Unit,
    onAddReminderClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (reminders.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }
    val nextReminder = remember(reminders, nowMillis) {
        reminders.minByOrNull { it.resolveEventEpochMillis() } ?: reminders.first()
    }
    val nextCountdown = remember(nextReminder, nowMillis) {
        nextReminder.formatCountdown(nowMillis = nowMillis)
    }
    val pillAccent = when {
        nextCountdown.isPast -> NeuroFlowThemeV2Colors.RoseCoral
        nextCountdown.isUrgent -> NeuroFlowPaletteV2.PeakAmber
        else -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("flow_reminders_strip"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            onClick = { expanded = !expanded },
            shape = RoundedCornerShape(14.dp),
            color = NeuroFlowPaletteV2.SurfaceCard,
            border = BorderStroke(
                width = 0.85.dp,
                color = pillAccent.copy(alpha = if (nextCountdown.isUrgent || nextCountdown.isPast) 0.50f else 0.30f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .heightIn(min = 48.dp)
                .testTag("flow_reminders_compact_pill")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = pillAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = pillAccent.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "${reminders.size}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.ExtraBold,
                            color = pillAccent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "${nextReminder.title} · ${nextCountdown.badgeText}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    IconButton(
                        onClick = onAddReminderClick,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("flow_add_reminder_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add reminder",
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = if (expanded) "Hide" else "Show",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            }
        }

        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(reminders, key = { it.id }) { reminder ->
                    val countdown = remember(reminder, nowMillis) {
                        reminder.formatCountdown(nowMillis = nowMillis)
                    }
                    val categoryAccent = reminderCategoryAccent(reminder.category)
                    val badgeAccent = when {
                        countdown.isPast -> NeuroFlowThemeV2Colors.RoseCoral
                        countdown.isUrgent -> NeuroFlowPaletteV2.PeakAmber
                        else -> categoryAccent
                    }

                    Surface(
                        onClick = { onReminderClick(reminder) },
                        shape = RoundedCornerShape(14.dp),
                        color = NeuroFlowPaletteV2.SurfaceCard,
                        border = BorderStroke(
                            width = 0.85.dp,
                            color = badgeAccent.copy(alpha = if (countdown.isUrgent) 0.55f else 0.28f)
                        ),
                        modifier = Modifier
                            .widthIn(min = 176.dp, max = 232.dp)
                            .heightIn(min = 66.dp)
                            .testTag("flow_reminder_card_${reminder.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = reminderCategoryIcon(reminder.category),
                                        contentDescription = reminder.category.displayName,
                                        tint = categoryAccent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = reminder.category.shortLabel.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = categoryAccent,
                                        letterSpacing = 0.4.sp
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = badgeAccent.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = countdown.badgeText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.ExtraBold,
                                        color = badgeAccent,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            Text(
                                text = reminder.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Text(
                                text = countdown.detailText,
                                style = MaterialTheme.typography.labelSmall,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderDetailPopupContent(
    reminder: EventReminderEntity,
    nowMillis: Long,
    onMarkDone: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val countdown = remember(reminder, nowMillis) { reminder.formatCountdown(nowMillis) }
    val categoryAccent = reminderCategoryAccent(reminder.category)
    val alertSpecs = remember(reminder.alertOffsetsMinutes) { reminder.parsedAlertSpecs() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("flow_reminder_detail_sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = categoryAccent.copy(alpha = 0.16f),
                border = BorderStroke(0.75.dp, categoryAccent.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = reminderCategoryIcon(reminder.category),
                        contentDescription = null,
                        tint = categoryAccent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = reminder.category.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = categoryAccent
                    )
                }
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close reminder details",
                    tint = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = reminder.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = (if (countdown.isUrgent) NeuroFlowPaletteV2.PeakAmber else categoryAccent).copy(alpha = 0.18f)
                ) {
                    Text(
                        text = countdown.badgeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.ExtraBold,
                        color = if (countdown.isUrgent) NeuroFlowPaletteV2.PeakAmber else categoryAccent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = countdown.detailText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
        }

        if (reminder.notes.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurface,
                border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = reminder.notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Scheduled Alerts",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
            if (alertSpecs.isEmpty()) {
                Text(
                    text = "Countdown only (no notification alerts)",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextSecondary
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    alertSpecs.forEach { spec ->
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = NeuroFlowPaletteV2.SurfaceElevated,
                            border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = spec.formatDisplayLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onMarkDone,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowPaletteV2.OptimalEmerald,
                    contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.OptimalEmerald)
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("reminder_detail_done_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Mark Done",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedButton(
                onClick = onEdit,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("reminder_detail_edit_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Edit reminder",
                    tint = NeuroFlowThemeV2Colors.TextPrimary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "Edit",
                    style = MaterialTheme.typography.labelLarge,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.14f))
                    .testTag("reminder_detail_delete_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete reminder",
                    tint = NeuroFlowThemeV2Colors.RoseCoral
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EveningShutdownRitualSheet(
    summary: EveningShutdownSummary,
    onConfirmShutdown: (selectedRolloverIds: Set<String>, brainDumpNote: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedRolloverIds by remember(summary.tasksToRollOver) {
        mutableStateOf(summary.tasksToRollOver.map { it.id }.toSet())
    }
    var brainDumpNote by remember { mutableStateOf("") }
    val timeFormatter = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = NeuroFlowThemeV2Colors.TextSecondary.copy(alpha = 0.5f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("flow_evening_shutdown_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bedtime,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Evening Shutdown Ritual",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "Close loops cleanly & protect your sleep",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close shutdown ritual",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            // Past-midnight sleep-cycle protection pill
            if (summary.morningAnchor.isAfterMidnightPreWake) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f),
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shutdown_late_night_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WbTwilight,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Late-night cycle detected · Tasks already set for ${summary.morningAnchor.label} stay untouched.",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                }
            }

            // Today's Wins Summary
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NeuroFlowPaletteV2.SurfaceCard,
                border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Today's Wins",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowPaletteV2.OptimalEmerald
                            )
                            Text(
                                text = "${summary.completedTodayCount} completed · ${summary.completedFocusMinutes}m focused",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                        }
                    }
                }
            }

            // Section 1: Tasks to Roll Over
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Move to ${summary.morningAnchor.label}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    if (summary.tasksToRollOver.isNotEmpty()) {
                        Text(
                            text = "${selectedRolloverIds.size}/${summary.tasksToRollOver.size} selected",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }

                if (summary.tasksToRollOver.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowThemeV2Colors.SlateSurface,
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "All caught up — no unfinished tasks left to roll over.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    summary.tasksToRollOver.forEach { task ->
                        val isChecked = task.id in selectedRolloverIds
                        ShutdownRolloverTaskRow(
                            task = task,
                            checked = isChecked,
                            onToggle = {
                                selectedRolloverIds = if (isChecked) {
                                    selectedRolloverIds - task.id
                                } else {
                                    selectedRolloverIds + task.id
                                }
                            }
                        )
                    }
                }
            }

            // Section 2: Already Ready for Morning (Untouched!)
            if (summary.alreadyMorningReadyTasks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.EventAvailable,
                            contentDescription = null,
                            tint = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Already Ready for ${summary.morningAnchor.label}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowPaletteV2.OptimalEmerald
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.08f),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shutdown_morning_ready_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            summary.alreadyMorningReadyTasks.forEach { task ->
                                val slotMillis = task.resolveScheduledEpochMillis()
                                val timeText = slotMillis?.let { timeFormatter.format(Date(it)) } ?: "Morning"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = task.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = NeuroFlowThemeV2Colors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "$timeText · Kept",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowPaletteV2.OptimalEmerald
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: Optional Brain Dump
            OutlinedTextField(
                value = brainDumpNote,
                onValueChange = { brainDumpNote = it },
                label = { Text("Quick Brain Dump (optional)") },
                placeholder = { Text("Park any loose thought so your mind can rest...") },
                singleLine = false,
                maxLines = 2,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                    unfocusedBorderColor = NeuroFlowThemeV2Colors.SlateBorder,
                    focusedTextColor = NeuroFlowThemeV2Colors.TextPrimary,
                    unfocusedTextColor = NeuroFlowThemeV2Colors.TextPrimary,
                    focusedContainerColor = NeuroFlowThemeV2Colors.SlateSurface,
                    unfocusedContainerColor = NeuroFlowThemeV2Colors.SlateSurface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shutdown_brain_dump_input")
            )

            // Primary Action CTA
            val confirmLabel = when {
                selectedRolloverIds.isNotEmpty() ->
                    "Move ${selectedRolloverIds.size} to ${summary.morningAnchor.label} & Rest"
                else -> "Complete Shutdown & Rest"
            }

            Button(
                onClick = { onConfirmShutdown(selectedRolloverIds, brainDumpNote.trim()) },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("evening_shutdown_confirm_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Bedtime,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = confirmLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ShutdownRolloverTaskRow(
    task: TaskEntity,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val plannedMins = TaskBlockPlan.plannedMinutes(task)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (checked) NeuroFlowPaletteV2.SurfaceCard else NeuroFlowThemeV2Colors.SlateSurface.copy(alpha = 0.65f),
        border = BorderStroke(
            width = 0.75.dp,
            color = if (checked) NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.45f)
            else NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .testTag("shutdown_rollover_item_${task.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    uncheckedColor = NeuroFlowThemeV2Colors.TextSecondary
                )
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "${plannedMins}m",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    if (task.isFrog) {
                        Text(
                            text = "· Priority Frog",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowPaletteV2.PeakAmber
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DayWrappedRestHeroCard(
    morningLabel: String,
    morningReadyCount: Int,
    onReopenDay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.5f),
                    NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.3f)
                )
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("flow_day_wrapped_hero")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.2f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bedtime,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "DAY WRAPPED · REST MODE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.7.sp,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                    }
                }

                TextButton(
                    onClick = onReopenDay,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("flow_reopen_day_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Reopen Day",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            Text(
                text = "You're off the clock.",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )

            Text(
                text = if (morningReadyCount > 0) {
                    "$morningReadyCount ${if (morningReadyCount == 1) "task is" else "tasks are"} lined up and waiting for $morningLabel. Step away and recharge."
                } else {
                    "Your slate is clear for $morningLabel. Step away, protect your sleep, and start fresh."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
    }
}
