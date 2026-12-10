package com.neuroflow.app.presentation.v2.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.localTimeOfDayOffset
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.domain.assistant.RecommendedSlotProposal
import com.neuroflow.app.domain.inference.InferredTaskMetadata
import com.neuroflow.app.domain.ml.WorkContextPreset
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.Recurrence
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.model.TaskWorkContext
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class ComposerEntryKind {
    TASK,
    REMINDER
}

enum class ComposerManualTab(val label: String) {
    SCHEDULE("Schedule"),
    LINKS("Links"),
    PRIORITY("Priority"),
    BOOSTERS("Boosters")
}

@Composable
fun ComposerModeSwitcher(
    selectedKind: ComposerEntryKind,
    onSelectKind: (ComposerEntryKind) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("composer_mode_switcher")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                Triple(ComposerEntryKind.TASK, "Task", Icons.AutoMirrored.Filled.EventNote),
                Triple(ComposerEntryKind.REMINDER, "Reminder", Icons.Default.NotificationsActive)
            ).forEach { (kind, label, icon) ->
                val isSelected = selectedKind == kind
                Surface(
                    onClick = { onSelectKind(kind) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag("composer_mode_${kind.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isSelected) NeuroFlowThemeV2Colors.OnPrimary else NeuroFlowThemeV2Colors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) NeuroFlowThemeV2Colors.OnPrimary else NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ComposerSyntaxShortcutsStrip(
    onInsertToken: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val shortcuts = remember {
        listOf(
            "30m" to "30m",
            "60m" to "60m",
            "tomorrow" to "Tomorrow",
            "2pm" to "2:00 PM",
            "!frog" to "Frog",
            "!urgent" to "Urgent",
            "daily" to "Daily",
            "#deepwork" to "#deepwork"
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("composer_shortcuts_strip"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Tap any shortcut to insert deterministic syntax:",
            style = MaterialTheme.typography.labelSmall,
            color = NeuroFlowThemeV2Colors.TextTertiary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            shortcuts.forEach { (token, label) ->
                Surface(
                    onClick = { onInsertToken(token) },
                    shape = RoundedCornerShape(50),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.45f)),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(
                        text = "+$label",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerDeterministicSummaryBar(
    rawInput: String,
    inferred: InferredTaskMetadata,
    effectiveDuration: Int,
    effectiveEnergy: EnergyLevel,
    effectivePriority: Priority,
    effectiveFrog: Boolean,
    effectiveScheduledDate: Long?,
    effectiveScheduledTime: Long?,
    effectiveDeadlineDate: Long?,
    effectiveRecurrence: Recurrence,
    effectiveRecurrenceIntervalDays: Int,
    allActiveTags: List<String>,
    suggestedAutoTags: Set<String>,
    hasManualOverrides: Boolean,
    onCycleDuration: () -> Unit,
    onCycleEnergy: () -> Unit,
    onSelectToday: () -> Unit,
    onSelectInbox: () -> Unit,
    onCyclePriority: () -> Unit,
    onToggleFrog: () -> Unit,
    onRemoveTag: (String) -> Unit,
    onResetAuto: () -> Unit,
    modifier: Modifier = Modifier,
    effectiveWorkContext: TaskWorkContext = TaskWorkContext.AUTO,
    inferredAutoContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
    onCycleWorkContext: () -> Unit = {}
) {
    val todayStart = remember { startOfLocalDay(System.currentTimeMillis()) }
    val isTodaySelected = effectiveScheduledDate != null
    val isInboxSelected = effectiveScheduledDate == null

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Concise Auto-Why bar (clean title preview + deterministic provenance)
        if (rawInput.isNotBlank()) {
            val cleanTitleDiffers = inferred.sanitizedTitle.isNotBlank() &&
                !inferred.sanitizedTitle.equals(rawInput.trim(), ignoreCase = true)
            val reasonText = inferred.inferenceSummary.ifBlank {
                "${inferred.durationReason} · ${inferred.energyReason}"
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.85f),
                border = BorderStroke(
                    0.75.dp,
                    if (hasManualOverrides) NeuroFlowPaletteV2.PeakAmber.copy(alpha = 0.45f)
                    else NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("composer_auto_why_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (cleanTitleDiffers) {
                            Text(
                                text = "Title: ${inferred.sanitizedTitle}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = if (hasManualOverrides) NeuroFlowPaletteV2.PeakAmber else NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (hasManualOverrides) "Manual edits · $reasonText" else "Auto: $reasonText",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (hasManualOverrides) {
                        TextButton(
                            onClick = onResetAuto,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("composer_reset_auto_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reset manual overrides to auto",
                                tint = NeuroFlowPaletteV2.PeakAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Auto",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowPaletteV2.PeakAmber
                            )
                        }
                    }
                }
            }
        }

        // Primary controls row: Duration + Energy + Joined Today|Inbox toggle (no awkward orphan wrap!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val showCalibration = !inferred.isDurationExplicit && abs(inferred.calibrationFactorApplied - 1.0f) >= 0.05f
            val durationLabel = if (showCalibration) {
                "${effectiveDuration}m (${String.format(Locale.US, "%.1f", inferred.calibrationFactorApplied)}x)"
            } else {
                "${effectiveDuration}m"
            }

            Surface(
                onClick = onCycleDuration,
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("composer_duration_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = "Cycle duration",
                        tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = durationLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1
                    )
                }
            }

            val (energyText, energyTint) = when (effectiveEnergy) {
                EnergyLevel.HIGH -> "High" to NeuroFlowPaletteV2.PeakAmber
                EnergyLevel.MEDIUM -> "Med" to NeuroFlowThemeV2Colors.ElectricIndigoGlow
                EnergyLevel.LOW -> "Low" to NeuroFlowPaletteV2.OptimalEmerald
            }
            Surface(
                onClick = onCycleEnergy,
                shape = RoundedCornerShape(12.dp),
                color = energyTint.copy(alpha = 0.13f),
                border = BorderStroke(1.dp, energyTint.copy(alpha = 0.45f)),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("composer_energy_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$energyText Energy",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = energyTint,
                        maxLines = 1
                    )
                }
            }

            // Joined Today | Inbox segmented placement toggle
            val dayChipLabel = when {
                effectiveScheduledDate != null && effectiveScheduledDate != todayStart ->
                    SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(effectiveScheduledDate))
                effectiveScheduledTime != null -> {
                    val off = if (effectiveScheduledTime >= ONE_DAY_MILLIS) localTimeOfDayOffset(effectiveScheduledTime) else effectiveScheduledTime
                    val h = (off / 3_600_000L).toInt().coerceIn(0, 23)
                    val m = ((off % 3_600_000L) / 60_000L).toInt().coerceIn(0, 59)
                    String.format(Locale.US, "%02d:%02d", h, m)
                }
                else -> "Today"
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isTodaySelected) NeuroFlowThemeV2Colors.ElectricIndigo else Color.Transparent)
                            .clickable(onClick = onSelectToday)
                            .testTag("composer_placement_today"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dayChipLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = if (isTodaySelected) NeuroFlowThemeV2Colors.OnPrimary else NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isInboxSelected) NeuroFlowThemeV2Colors.ElectricIndigo else Color.Transparent)
                            .clickable(onClick = onSelectInbox)
                            .testTag("composer_placement_inbox"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Inbox",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isInboxSelected) NeuroFlowThemeV2Colors.OnPrimary else NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Place Context quick pill + secondary active metadata badges
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val resolvedPresetForVisual = when (effectiveWorkContext) {
                TaskWorkContext.AUTO -> inferredAutoContext
                TaskWorkContext.ANYWHERE -> WorkContextPreset.ANYWHERE
                TaskWorkContext.AT_DESK -> WorkContextPreset.AT_DESK
                TaskWorkContext.OUT_AND_ABOUT -> WorkContextPreset.OUT_AND_ABOUT
                TaskWorkContext.LOW_NOISE -> WorkContextPreset.LOW_NOISE
            }
            val contextIcon = when (resolvedPresetForVisual) {
                WorkContextPreset.ANYWHERE -> Icons.Default.Public
                WorkContextPreset.AT_DESK -> Icons.Default.Laptop
                WorkContextPreset.OUT_AND_ABOUT -> Icons.AutoMirrored.Filled.DirectionsWalk
                WorkContextPreset.LOW_NOISE -> Icons.AutoMirrored.Filled.VolumeOff
            }
            val contextTint = when (resolvedPresetForVisual) {
                WorkContextPreset.ANYWHERE -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
                WorkContextPreset.AT_DESK -> NeuroFlowPaletteV2.ReboundCyan
                WorkContextPreset.OUT_AND_ABOUT -> NeuroFlowPaletteV2.OptimalEmerald
                WorkContextPreset.LOW_NOISE -> NeuroFlowPaletteV2.PeakAmber
            }
            val isPinnedContext = effectiveWorkContext != TaskWorkContext.AUTO
            val contextChipText = if (isPinnedContext) {
                effectiveWorkContext.shortLabel
            } else {
                "Auto · ${inferredAutoContext.label}"
            }
            Surface(
                onClick = onCycleWorkContext,
                shape = RoundedCornerShape(50),
                color = if (isPinnedContext) contextTint.copy(alpha = 0.16f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                border = BorderStroke(
                    0.85.dp,
                    if (isPinnedContext) contextTint.copy(alpha = 0.55f) else NeuroFlowThemeV2Colors.SlateBorder
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("composer_context_summary_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = contextIcon,
                        contentDescription = "Cycle place context",
                        tint = contextTint,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = contextChipText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPinnedContext) contextTint else NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1
                    )
                }
            }
            if (effectivePriority != Priority.MEDIUM) {
                    val pColor = if (effectivePriority == Priority.HIGH) NeuroFlowThemeV2Colors.RoseCoral else NeuroFlowThemeV2Colors.SageGreen
                    Surface(
                        onClick = onCyclePriority,
                        shape = RoundedCornerShape(50),
                        color = pColor.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, pColor.copy(alpha = 0.45f)),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = if (effectivePriority == Priority.HIGH) "High Priority" else "Low Priority",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = pColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (effectiveFrog) {
                    Surface(
                        onClick = onToggleFrog,
                        shape = RoundedCornerShape(50),
                        color = NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.16f),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.5f)),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = "🐸 Daily Frog",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowPaletteV2.OptimalEmerald,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (effectiveRecurrence != Recurrence.NONE) {
                    val recLabel = when (effectiveRecurrence) {
                        Recurrence.DAILY -> "Daily"
                        Recurrence.WEEKLY -> "Weekly"
                        Recurrence.MONTHLY -> "Monthly"
                        Recurrence.CUSTOM -> "Every ${effectiveRecurrenceIntervalDays}d"
                        Recurrence.NONE -> ""
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.ReboundCyan.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "🔁 $recLabel",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowPaletteV2.ReboundCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                if (effectiveDeadlineDate != null) {
                    val dueStr = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(effectiveDeadlineDate))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "Due $dueStr",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.WarmAmber,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                allActiveTags.forEach { tag ->
                    val isAuto = suggestedAutoTags.any { it.equals(tag, ignoreCase = true) }
                    Surface(
                        onClick = { onRemoveTag(tag) },
                        shape = RoundedCornerShape(50),
                        color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = if (isAuto) 0.12f else 0.22f),
                        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.45f)),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = if (isAuto) "#$tag · auto ✕" else "#$tag ✕",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
    }
}

@Composable
fun ComposerSlotRecommendationCard(
    recommendedSlots: List<RecommendedSlotProposal>,
    effectiveScheduledDate: Long?,
    effectiveScheduledTime: Long?,
    onApplySlot: (RecommendedSlotProposal) -> Unit,
    onClearSlot: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (recommendedSlots.isEmpty()) return

    val topSlot = recommendedSlots.first()
    val alternates = recommendedSlots.drop(1)
    val normalizedScheduledTime = effectiveScheduledTime?.let {
        if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it
    }
    val isSlotApplied: (RecommendedSlotProposal) -> Boolean = { slot ->
        effectiveScheduledDate != null &&
            startOfLocalDay(effectiveScheduledDate) == slot.dayStartMillis &&
            normalizedScheduledTime != null &&
            abs(normalizedScheduledTime - slot.timeOfDayOffsetMillis) <= 60_000L
    }
    val isTopApplied = isSlotApplied(topSlot)
    val matchAccent = when {
        topSlot.isOvertimeSlot -> NeuroFlowThemeV2Colors.WarmAmber
        topSlot.predictedEnergyPercent >= 70 -> NeuroFlowThemeV2Colors.SageGreen
        topSlot.predictedEnergyPercent >= 45 -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
        else -> NeuroFlowThemeV2Colors.WarmAmber
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.09f),
        border = BorderStroke(
            width = 1.dp,
            color = if (isTopApplied) {
                NeuroFlowThemeV2Colors.SageGreen.copy(alpha = 0.55f)
            } else {
                NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.42f)
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("composer_recommended_slot_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (topSlot.isTodayFullFallback) {
                                "Today Full · ${topSlot.dayLabel}"
                            } else {
                                "Best Slot · ${topSlot.dayLabel}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = matchAccent.copy(alpha = 0.16f),
                            border = BorderStroke(0.75.dp, matchAccent.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = topSlot.energyMatchLabel,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                                color = matchAccent,
                                fontSize = 10.sp
                            )
                        }
                    }

                    Text(
                        text = topSlot.timeRangeLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )

                    Text(
                        text = topSlot.gapContextLabel.ifBlank { topSlot.reason },
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    topSlot.burnoutSafetyBadge?.let { safetyBadge ->
                        val isPositiveBuffer = topSlot.includesRecoveryBuffer
                        val badgeColor = if (isPositiveBuffer) {
                            NeuroFlowThemeV2Colors.SageGreen
                        } else {
                            NeuroFlowThemeV2Colors.WarmAmber
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = badgeColor.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.4f)),
                            modifier = Modifier.testTag("composer_slot_burnout_badge")
                        ) {
                            Text(
                                text = if (isPositiveBuffer) "🌿 $safetyBadge" else "⚠️ $safetyBadge",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                FilledTonalButton(
                    onClick = { if (isTopApplied) onClearSlot() else onApplySlot(topSlot) },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isTopApplied) {
                            NeuroFlowThemeV2Colors.SageGreen.copy(alpha = 0.22f)
                        } else {
                            NeuroFlowThemeV2Colors.ElectricIndigo
                        },
                        contentColor = if (isTopApplied) {
                            NeuroFlowThemeV2Colors.SageGreen
                        } else {
                            NeuroFlowThemeV2Colors.OnPrimary
                        }
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("composer_use_recommended_slot")
                ) {
                    Text(
                        text = if (isTopApplied) "Applied ✓" else "Use Slot",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (alternates.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Other:",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeuroFlowThemeV2Colors.TextTertiary,
                        fontWeight = FontWeight.SemiBold
                    )
                    alternates.forEachIndexed { idx, alt ->
                        val isAltApplied = isSlotApplied(alt)
                        val chipText = if (alt.dayLabel == topSlot.dayLabel) {
                            "${alt.shortStartTimeLabel} · ${alt.predictedEnergyPercent}%"
                        } else {
                            "${alt.dayLabel} ${alt.shortStartTimeLabel} · ${alt.predictedEnergyPercent}%"
                        }
                        FilterChip(
                            selected = isAltApplied,
                            onClick = { if (isAltApplied) onClearSlot() else onApplySlot(alt) },
                            label = {
                                Text(
                                    text = chipText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = if (isAltApplied) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("composer_alt_slot_$idx")
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerManualOptionsSection(
    selectedTab: ComposerManualTab,
    onSelectTab: (ComposerManualTab) -> Unit,
    effectivePriority: Priority,
    effectiveFrog: Boolean,
    effectiveQuadrant: Quadrant,
    effectiveEnergy: EnergyLevel,
    effectiveTaskType: TaskType,
    allActiveTags: List<String>,
    effectiveDeadlineDate: Long?,
    effectiveDeadlineTime: Long?,
    effectiveScheduledDate: Long?,
    effectiveScheduledTime: Long?,
    recurrence: Recurrence,
    recurrenceIntervalDays: Int,
    isScheduleLocked: Boolean,
    impactScore: Float,
    effortScore: Float,
    description: String,
    availableGoals: List<GoalEntity>,
    selectedGoalId: String?,
    candidateDependencyTasks: List<TaskEntity>,
    allTasksForCycleCheck: List<TaskEntity>,
    editingTaskId: String?,
    selectedDependencyIds: Set<String>,
    waitingFor: String,
    ifThenPlan: String,
    isAnxietyTask: Boolean,
    isPublicCommitment: Boolean,
    onCyclePriority: () -> Unit,
    onToggleFrog: () -> Unit,
    onSelectQuadrant: (Quadrant) -> Unit,
    onSelectEnergy: (EnergyLevel) -> Unit,
    onSelectTaskType: (TaskType) -> Unit,
    onToggleTag: (String) -> Unit,
    onPickDeadlineDate: () -> Unit,
    onClearDeadlineDate: () -> Unit,
    onPickDeadlineTime: () -> Unit,
    onClearDeadlineTime: () -> Unit,
    onPickScheduledDate: () -> Unit,
    onClearScheduledDate: () -> Unit,
    onPickScheduledTime: () -> Unit,
    onClearScheduledTime: () -> Unit,
    onSelectRecurrence: (Recurrence) -> Unit,
    onChangeRecurrenceInterval: (Int) -> Unit,
    onToggleScheduleLocked: (Boolean) -> Unit,
    onImpactChange: (Float) -> Unit,
    onEffortChange: (Float) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onSelectGoal: (GoalEntity?) -> Unit,
    onToggleDependency: (String) -> Unit,
    onWaitingForChange: (String) -> Unit,
    onIfThenPlanChange: (String) -> Unit,
    onToggleAnxietyTask: (Boolean) -> Unit,
    onTogglePublicCommitment: (Boolean) -> Unit,
    effectiveTimeWindow: TaskTimeWindow = TaskTimeWindow.ANYTIME,
    onSelectTimeWindow: (TaskTimeWindow) -> Unit = {},
    effectiveWorkContext: TaskWorkContext = TaskWorkContext.AUTO,
    inferredAutoContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
    onSelectWorkContext: (TaskWorkContext) -> Unit = {},
    targetRepetitions: Int = 1,
    completedRepetitions: Int = 0,
    onTargetRepetitionsChange: (Int) -> Unit = {}
) {
    var showTagCatalogGuide by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Clean 4-tab strip: Schedule · Links · Priority · Boosters
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ComposerManualTab.entries.forEach { tab ->
                    val isSelected = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.25f) else Color.Transparent)
                            .clickable { onSelectTab(tab) }
                            .testTag("composer_manual_tab_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        when (selectedTab) {
            ComposerManualTab.SCHEDULE -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Scheduled Slot",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    DateTimePickerPair(
                        dateMillis = effectiveScheduledDate,
                        timeMillis = effectiveScheduledTime,
                        datePlaceholder = "Pick Slot Date",
                        timePlaceholder = "Pick Slot Time",
                        onPickDate = onPickScheduledDate,
                        onClearDate = onClearScheduledDate,
                        onPickTime = onPickScheduledTime,
                        onClearTime = onClearScheduledTime
                    )

                    Text(
                        text = "Hard Deadline",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    DateTimePickerPair(
                        dateMillis = effectiveDeadlineDate,
                        timeMillis = effectiveDeadlineTime,
                        datePlaceholder = "Pick Due Date",
                        timePlaceholder = "Pick Due Time",
                        onPickDate = onPickDeadlineDate,
                        onClearDate = onClearDeadlineDate,
                        onPickTime = onPickDeadlineTime,
                        onClearTime = onClearDeadlineTime
                    )

                    Text(
                        text = "Repeat",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            Recurrence.NONE to "None",
                            Recurrence.DAILY to "Daily",
                            Recurrence.WEEKLY to "Weekly",
                            Recurrence.MONTHLY to "Monthly",
                            Recurrence.CUSTOM to "Custom"
                        ).forEach { (option, label) ->
                            FilterChip(
                                selected = recurrence == option,
                                onClick = { onSelectRecurrence(option) },
                                label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    if (recurrence == Recurrence.CUSTOM) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(NeuroFlowThemeV2Colors.SlateSurfaceAlt, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Repeat every", style = MaterialTheme.typography.bodySmall, color = NeuroFlowThemeV2Colors.TextSecondary)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = { if (recurrenceIntervalDays > 1) onChangeRecurrenceInterval(recurrenceIntervalDays - 1) },
                                    modifier = Modifier.size(40.dp)
                                ) { Text("-", fontWeight = FontWeight.Bold) }
                                Text(
                                    "$recurrenceIntervalDays ${if (recurrenceIntervalDays == 1) "day" else "days"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = NeuroFlowThemeV2Colors.TextPrimary
                                )
                                FilledTonalIconButton(
                                    onClick = { if (recurrenceIntervalDays < 365) onChangeRecurrenceInterval(recurrenceIntervalDays + 1) },
                                    modifier = Modifier.size(40.dp)
                                ) { Text("+", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }

                    Text(
                        text = "Best Time Window",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TaskTimeWindow.entries.forEach { win ->
                            FilterChip(
                                selected = effectiveTimeWindow == win,
                                onClick = { onSelectTimeWindow(win) },
                                label = { Text(win.shortLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("composer_time_window_${win.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Place Context",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        if (effectiveWorkContext == TaskWorkContext.AUTO) {
                            Text(
                                text = "Auto: ${inferredAutoContext.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TaskWorkContext.entries.forEach { ctx ->
                            FilterChip(
                                selected = effectiveWorkContext == ctx,
                                onClick = { onSelectWorkContext(ctx) },
                                label = { Text(ctx.shortLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("composer_work_context_${ctx.name.lowercase()}")
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isScheduleLocked) NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.14f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(1.dp, if (isScheduleLocked) NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.45f) else NeuroFlowThemeV2Colors.SlateBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleScheduleLocked(!isScheduleLocked) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isScheduleLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = null,
                                    tint = if (isScheduleLocked) NeuroFlowThemeV2Colors.WarmAmber else NeuroFlowThemeV2Colors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = if (isScheduleLocked) "Schedule Locked (Pinned)" else "Flexible Schedule",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isScheduleLocked) NeuroFlowThemeV2Colors.WarmAmber else NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                    Text(
                                        text = if (isScheduleLocked) "Auto-scheduler won't move this slot" else "Auto-scheduler can optimize placement",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                            }
                            Switch(
                                checked = isScheduleLocked,
                                onCheckedChange = onToggleScheduleLocked
                            )
                        }
                    }
                }
            }

            ComposerManualTab.LINKS -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Flag,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Parent Goal",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    if (availableGoals.isEmpty()) {
                        Text(
                            text = "Create a goal in Goals tab to link tasks to long-term milestones.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedGoalId == null,
                                onClick = { onSelectGoal(null) },
                                label = { Text("Standalone", fontSize = 12.sp) },
                                modifier = Modifier
                                    .heightIn(min = 42.dp)
                                    .testTag("composer_goal_none")
                            )
                            availableGoals.forEach { goal ->
                                val selected = selectedGoalId == goal.id
                                FilterChip(
                                    selected = selected,
                                    onClick = { onSelectGoal(if (selected) null else goal) },
                                    label = {
                                        Text(
                                            text = goal.title,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 42.dp)
                                        .testTag("composer_goal_${goal.id}")
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Goal Repetition Target",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                            if (targetRepetitions > 1) {
                                Text(
                                    text = "$completedRepetitions / $targetRepetitions done",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NeuroFlowThemeV2Colors.BioMint
                                )
                            }
                        }
                        Text(
                            text = "Complete this task after repeating it N times (great for goal milestones & habits).",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(1 to "1x (Once)", 3 to "3x", 5 to "5x", 10 to "10x").forEach { (count, label) ->
                                FilterChip(
                                    selected = targetRepetitions == count,
                                    onClick = { onTargetRepetitionsChange(count) },
                                    label = { Text(label, fontSize = 12.sp) },
                                    modifier = Modifier
                                        .heightIn(min = 42.dp)
                                        .testTag("composer_rep_target_$count")
                                )
                            }
                            OutlinedButton(
                                onClick = { onTargetRepetitionsChange((targetRepetitions - 1).coerceAtLeast(1)) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 42.dp)
                            ) { Text("-") }
                            Text(
                                text = "${targetRepetitions}x",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.TextPrimary
                            )
                            OutlinedButton(
                                onClick = { onTargetRepetitionsChange((targetRepetitions + 1).coerceAtMost(100)) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier.heightIn(min = 42.dp)
                            ) { Text("+") }
                        }
                    }

                    HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Link,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Prerequisites (must finish first)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }

                    val eligibleCandidates = remember(candidateDependencyTasks, editingTaskId) {
                        candidateDependencyTasks
                            .filter {
                                it.id != editingTaskId &&
                                    it.status == TaskStatus.ACTIVE &&
                                    it.isSchedulableUserTask()
                            }
                            .take(12)
                    }

                    if (eligibleCandidates.isEmpty()) {
                        Text(
                            text = "No other active tasks available to link.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            eligibleCandidates.forEach { candidate ->
                                val isChecked = candidate.id in selectedDependencyIds
                                val wouldCycle = editingTaskId != null &&
                                    DependencyGraphResolver.wouldCreateTaskCycle(
                                        taskId = editingTaskId,
                                        candidatePrereqId = candidate.id,
                                        allTasks = allTasksForCycleCheck
                                    )
                                FilterChip(
                                    selected = isChecked,
                                    enabled = !wouldCycle || isChecked,
                                    onClick = { onToggleDependency(candidate.id) },
                                    label = {
                                        Text(
                                            text = if (wouldCycle && !isChecked) "${candidate.title} (cycle)" else candidate.title,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = 42.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = waitingFor,
                        onValueChange = onWaitingForChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("composer_waiting_for_input"),
                        label = { Text("Waiting For (delegated / external blocker)") },
                        placeholder = { Text("e.g. Waiting for design review from Maya") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            }

            ComposerManualTab.PRIORITY -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = true,
                            onClick = onCyclePriority,
                            label = {
                                val label = when (effectivePriority) {
                                    Priority.HIGH -> "🔴 High Priority"
                                    Priority.MEDIUM -> "🟡 Med Priority"
                                    Priority.LOW -> "🟢 Low Priority"
                                }
                                Text(label)
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = effectiveFrog,
                            onClick = onToggleFrog,
                            label = { Text(if (effectiveFrog) "🐸 Frog (Crucial)" else "🐸 Normal") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }

                    // Compact 2x2 Eisenhower Quadrant selector
                    val roseColor = NeuroFlowThemeV2Colors.RoseCoral
                    val indigoGlowColor = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                    val sageColor = NeuroFlowThemeV2Colors.SageGreen
                    val tertiaryTextColor = NeuroFlowThemeV2Colors.TextTertiary
                    val quadrantOptions = remember(roseColor, indigoGlowColor, sageColor, tertiaryTextColor) {
                        listOf(
                            ComposerQuadrantOption(Quadrant.DO_FIRST, "Do First", "Urgent & Important", roseColor),
                            ComposerQuadrantOption(Quadrant.SCHEDULE, "Schedule", "Important", indigoGlowColor),
                            ComposerQuadrantOption(Quadrant.DELEGATE, "Delegate", "Urgent", sageColor),
                            ComposerQuadrantOption(Quadrant.ELIMINATE, "Backlog", "Someday", tertiaryTextColor)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        quadrantOptions.take(2).forEach { opt ->
                            QuadrantCompactTile(opt, effectiveQuadrant == opt.quadrant, { onSelectQuadrant(opt.quadrant) }, Modifier.weight(1f))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        quadrantOptions.drop(2).forEach { opt ->
                            QuadrantCompactTile(opt, effectiveQuadrant == opt.quadrant, { onSelectQuadrant(opt.quadrant) }, Modifier.weight(1f))
                        }
                    }

                    // Clean Tags strip with optional Boost Guide toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Context Tags",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        TextButton(
                            onClick = { showTagCatalogGuide = !showTagCatalogGuide },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Text(
                                text = if (showTagCatalogGuide) "Hide Boost Info" else "Boost Info",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.ElectricIndigoGlow
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SMART_TAG_PRESETS.forEach { preset ->
                            val isSelected = allActiveTags.any { it.equals(preset.tag, ignoreCase = true) }
                            Surface(
                                onClick = { onToggleTag(preset.tag) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.25f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.SlateBorder
                                ),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(preset.emoji, fontSize = 12.sp)
                                    Text(
                                        text = "#${preset.tag}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextPrimary
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = showTagCatalogGuide) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SMART_TAG_PRESETS.forEach { p ->
                                    Text(
                                        text = "${p.emoji} #${p.tag} — ${p.shortBoost} (${p.biologicalWindow})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NeuroFlowThemeV2Colors.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Strategic Impact: ${impactScore.toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(if (impactScore >= 75) "Crucial" else "Standard", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.WarmAmber)
                        }
                        Slider(value = impactScore, onValueChange = onImpactChange, valueRange = 0f..100f)
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Cognitive Effort: ${effortScore.toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(if (effortScore >= 70) "Deep Focus" else "Light", style = MaterialTheme.typography.labelSmall, color = NeuroFlowThemeV2Colors.SageGreen)
                        }
                        Slider(value = effortScore, onValueChange = onEffortChange, valueRange = 0f..100f)
                    }
                }
            }

            ComposerManualTab.BOOSTERS -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Motivation & Anti-Procrastination",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isAnxietyTask) NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.14f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(1.dp, if (isAnxietyTask) NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.45f) else NeuroFlowThemeV2Colors.SlateBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleAnxietyTask(!isAnxietyTask) }
                            .testTag("composer_anxiety_toggle")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "High Dread / Resistance Task",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isAnxietyTask) NeuroFlowThemeV2Colors.RoseCoral else NeuroFlowThemeV2Colors.TextPrimary
                                )
                                Text(
                                    text = "Enables micro-step entry & friction reduction prompts",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                            Switch(checked = isAnxietyTask, onCheckedChange = onToggleAnxietyTask)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isPublicCommitment) NeuroFlowThemeV2Colors.SageGreen.copy(alpha = 0.14f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                        border = BorderStroke(1.dp, if (isPublicCommitment) NeuroFlowThemeV2Colors.SageGreen.copy(alpha = 0.45f) else NeuroFlowThemeV2Colors.SlateBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTogglePublicCommitment(!isPublicCommitment) }
                            .testTag("composer_public_commitment_toggle")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Public Commitment",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPublicCommitment) NeuroFlowThemeV2Colors.SageGreen else NeuroFlowThemeV2Colors.TextPrimary
                                )
                                Text(
                                    text = "Shared with someone — boosts priority accountability",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeuroFlowThemeV2Colors.TextSecondary
                                )
                            }
                            Switch(checked = isPublicCommitment, onCheckedChange = onTogglePublicCommitment)
                        }
                    }

                    Text(
                        text = "Task Archetype",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TaskType.entries.forEach { type ->
                            val selected = effectiveTaskType == type
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectTaskType(type) },
                                label = {
                                    Text(
                                        text = type.name.lowercase().replaceFirstChar { it.uppercase() },
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier.heightIn(min = 42.dp)
                            )
                        }
                    }

                    Text(
                        text = "Energy Demand",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            EnergyLevel.HIGH to "High",
                            EnergyLevel.MEDIUM to "Medium",
                            EnergyLevel.LOW to "Low"
                        ).forEach { (level, label) ->
                            FilterChip(
                                selected = effectiveEnergy == level,
                                onClick = { onSelectEnergy(level) },
                                label = { Text(label, fontSize = 12.sp) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = ifThenPlan,
                        onValueChange = onIfThenPlanChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("composer_ifthen_input"),
                        label = { Text("If-Then Trigger Plan") },
                        placeholder = { Text("If it's 9:00 AM, then I'll open the draft for 10m") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp)
                    )

                    OutlinedTextField(
                        value = description,
                        onValueChange = onDescriptionChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Notes & Objectives") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuadrantCompactTile(
    option: ComposerQuadrantOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) option.accentColor.copy(alpha = 0.16f) else NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) option.accentColor else NeuroFlowThemeV2Colors.SlateBorder
        ),
        modifier = modifier.heightIn(min = 50.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) option.accentColor else NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1
                )
                Text(
                    text = option.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = NeuroFlowThemeV2Colors.TextTertiary,
                    maxLines = 1
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = option.accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun DateTimePickerPair(
    dateMillis: Long?,
    timeMillis: Long?,
    datePlaceholder: String,
    timePlaceholder: String,
    onPickDate: () -> Unit,
    onClearDate: () -> Unit,
    onPickTime: () -> Unit,
    onClearTime: () -> Unit
) {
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
                .clickable(onClick = onPickDate)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow, modifier = Modifier.size(17.dp))
                Text(
                    text = dateMillis?.let { SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(it)) } ?: datePlaceholder,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (dateMillis != null) {
                    IconButton(onClick = onClearDate, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Clear date", tint = NeuroFlowThemeV2Colors.TextTertiary, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
            border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onPickTime)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow, modifier = Modifier.size(17.dp))
                Text(
                    text = timeMillis?.let {
                        val off = if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it
                        val h = (off / 3_600_000L).toInt().coerceIn(0, 23)
                        val m = ((off % 3_600_000L) / 60_000L).toInt().coerceIn(0, 59)
                        String.format(Locale.US, "%02d:%02d", h, m)
                    } ?: timePlaceholder,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (timeMillis != null) {
                    IconButton(onClick = onClearTime, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Clear time", tint = NeuroFlowThemeV2Colors.TextTertiary, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}
