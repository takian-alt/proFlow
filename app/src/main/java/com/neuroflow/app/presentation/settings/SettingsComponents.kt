package com.neuroflow.app.presentation.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors

enum class SettingsSubPage(
    val title: String,
    val description: String
) {
    NOTIFICATIONS_AND_SOUNDS(
        title = "Notifications & Sounds",
        description = "Custom chimes, vibration patterns, heads-up & schedules"
    ),
    SMART_ASSISTANT(
        title = "Smart Assistant & Check-Ins",
        description = "Proactive check-ins, hydration & wellness break nudges"
    ),
    ENERGY_AND_CHRONOTYPE(
        title = "Energy, Sleep & Chronotype",
        description = "MEQ quiz, sleep logs, peak windows & sensitivity"
    ),
    FOCUS_AND_HYPERFOCUS(
        title = "Focus, Schedule & HyperFocus",
        description = "DND, sprint timers, work hours, weights & distractions"
    ),
    APPEARANCE_AND_IDENTITY(
        title = "Appearance & Identity",
        description = "Theme mode, AMOLED dark, identity & task tags"
    ),
    AI_AND_SYNC(
        title = "AI Coach & Sync",
        description = "Gemini Flash BYOK, calendar sync & cloud account"
    ),
    DATA_AND_ABOUT(
        title = "Data, Privacy & About",
        description = "Operating manual, permissions, data tools & version"
    )
}

@Composable
internal fun SettingsV2GroupHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.1.sp,
            fontSize = 11.sp
        ),
        color = NeuroFlowThemeV2Colors.TextTertiary,
        modifier = modifier.padding(start = 6.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
internal fun SettingsV2Card(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
internal fun SettingsSection(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    SettingsV2Card {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = NeuroFlowThemeV2Colors.TextPrimary
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        content()
    }
}

@Composable
internal fun SettingsV2Divider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(vertical = 4.dp),
        thickness = 1.dp,
        color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f)
    )
}

@Composable
internal fun SettingsHubCategoryRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    testTag: String,
    badgeText: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!badgeText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = iconTint.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = iconTint,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = "Open $title",
            tint = NeuroFlowThemeV2Colors.TextTertiary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun SettingsQuickLinkRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    SettingsHubCategoryRow(
        icon = icon,
        iconTint = iconTint,
        title = title,
        subtitle = subtitle,
        testTag = testTag,
        onClick = onClick
    )
}

@Composable
internal fun SettingsCompactBox(
    title: String,
    collapsedByDefault: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable(title, collapsedByDefault) { mutableStateOf(!collapsedByDefault) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = NeuroFlowThemeV2Colors.TextSecondary
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
internal fun SettingsNumberRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    formatHour: Boolean = false,
    enabled: Boolean = true,
    onValueChange: (Int) -> Unit
) {
    val displayValue = if (formatHour) settingsHourLabel(value) else "$value"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (enabled) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextTertiary,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { if (enabled && value > min) onValueChange(value - 1) },
                enabled = enabled,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Icon(Icons.Filled.Remove, "Decrease $label", modifier = Modifier.size(18.dp))
            }
            Text(
                text = displayValue,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(56.dp),
                textAlign = TextAlign.Center,
                fontSize = 13.sp,
                color = if (enabled) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextTertiary
            )
            IconButton(
                onClick = { if (enabled && value < max) onValueChange(value + 1) },
                enabled = enabled,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Icon(Icons.Filled.Add, "Increase $label", modifier = Modifier.size(18.dp))
            }
        }
    }
}

internal fun settingsHourLabel(hour: Int) = when {
    hour == 0  -> "12 am"
    hour < 12  -> "$hour am"
    hour == 12 -> "12 pm"
    else       -> "${hour - 12} pm"
}

@Composable
internal fun SettingsToggleRow(
    label: String,
    description: String,
    checked: Boolean,
    testTag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NeuroFlowThemeV2Colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = NeuroFlowThemeV2Colors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
internal fun SettingsFloatSliderRow(
    label: String,
    value: Float,
    enabled: Boolean = true,
    minValue: Float = 0.2f,
    maxValue: Float = 1f,
    onValueChange: (Float) -> Unit
) {
    val safe = value.coerceIn(minValue, maxValue)
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextTertiary
            )
            Text(
                text = String.format("%.2f", safe),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = if (enabled) NeuroFlowThemeV2Colors.TextPrimary else NeuroFlowThemeV2Colors.TextTertiary
            )
        }
        Slider(
            value = safe,
            enabled = enabled,
            onValueChange = { onValueChange(it.coerceIn(minValue, maxValue)) },
            valueRange = minValue..maxValue
        )
    }
}

@Composable
internal fun ProfileWindowPreviewRow(
    label: String,
    startOffsetMinutes: Int,
    durationMinutes: Int,
    amplitude: Float
) {
    val widthWeight = durationMinutes.coerceIn(30, 360).toFloat() / 360f
    val alpha = amplitude.coerceIn(0.2f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label +${startOffsetMinutes}m",
            fontSize = 12.sp,
            color = NeuroFlowThemeV2Colors.TextPrimary,
            modifier = Modifier.width(80.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(widthWeight)
                    .padding(end = 4.dp)
                    .height(8.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                    shape = RoundedCornerShape(4.dp)
                ) {}
            }
        }
        Text(
            text = String.format("%.2f", alpha),
            fontSize = 12.sp,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
    }
}
