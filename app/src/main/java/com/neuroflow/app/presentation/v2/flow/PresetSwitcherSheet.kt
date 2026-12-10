package com.neuroflow.app.presentation.v2.flow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PresetSwitcherSheet(
    presets: List<FlowPresetEntity>,
    activePreset: FlowPresetEntity,
    isPresetCustomized: Boolean,
    onSelectPreset: (String) -> Unit,
    onSaveCurrentAsCustom: (name: String, subtitle: String) -> Unit,
    onCreateCustomPreset: (FlowPresetEntity) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var showCreateEditor by remember { mutableStateOf(false) }
    var showSaveSnapshotDialog by remember { mutableStateOf(false) }
    var snapshotName by remember { mutableStateOf("") }

    // Custom preset editor state
    var customName by remember { mutableStateOf("") }
    var customWaveMinutes by remember { mutableFloatStateOf(75f) }
    var customBreakMinutes by remember { mutableFloatStateOf(15f) }
    var customCutoffHours by remember { mutableFloatStateOf(8f) }
    var customHydrationCups by remember { mutableFloatStateOf(8f) }
    var customSoundscape by remember { mutableStateOf("BROWN_NOISE") }
    var customAutoShield by remember { mutableStateOf(false) }
    var customFlowChain by remember { mutableStateOf(true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NeuroFlowPaletteV2.SurfaceCard,
        contentColor = NeuroFlowPaletteV2.TextPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .testTag("preset_switcher_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (showCreateEditor) "Create Custom Rhythm" else "Rhythm Presets",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = NeuroFlowPaletteV2.TextPrimary
                    )
                    Text(
                        text = if (showCreateEditor) {
                            "Tune your ultradian wave, soundscape, and guardrails."
                        } else {
                            "1-tap coordination across waves, breaks, cutoff & soundscapes. All 8 check-ins stay intact."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowPaletteV2.TextSecondary
                    )
                }
            }

            if (showCreateEditor) {
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("Preset Name") },
                    placeholder = { Text("e.g., Creative Sprint, Study Day") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_preset_name_input")
                )

                Text(
                    text = "Ultradian Wave: ${customWaveMinutes.roundToInt()} min",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = customWaveMinutes,
                    onValueChange = { customWaveMinutes = (it / 5f).roundToInt() * 5f },
                    valueRange = 30f..120f
                )

                Text(
                    text = "Recovery Break: ${customBreakMinutes.roundToInt()} min",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = customBreakMinutes,
                    onValueChange = { customBreakMinutes = (it / 5f).roundToInt() * 5f },
                    valueRange = 5f..30f
                )

                Text(
                    text = "Caffeine Cutoff: ${customCutoffHours.roundToInt()}h before bed",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = customCutoffHours,
                    onValueChange = { customCutoffHours = it.roundToInt().toFloat() },
                    valueRange = 6f..12f
                )

                Text(
                    text = "Hydration Target: ${customHydrationCups.roundToInt()} cups (${customHydrationCups.roundToInt() * 250} ml)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = customHydrationCups,
                    onValueChange = { customHydrationCups = it.roundToInt().toFloat() },
                    valueRange = 6f..16f
                )

                Text(
                    text = "Focus Soundscape",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "" to "Silent",
                        "BROWN_NOISE" to "Deep Brown Noise",
                        "PINK_NOISE" to "Pink Noise / Rain",
                        "BETA_16HZ" to "16Hz SMR Beta",
                        "GAMMA_40HZ" to "40Hz Gamma",
                        "THETA_GAMMA_ENCODE" to "Memory θ-γ"
                    ).forEach { (id, label) ->
                        FilterChip(
                            selected = customSoundscape == id,
                            onClick = { customSoundscape = id },
                            label = { Text(label) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Flow Chain auto-continue", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = customFlowChain, onCheckedChange = { customFlowChain = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-arm HyperFocus Shield", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = customAutoShield, onCheckedChange = { customAutoShield = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showCreateEditor = false },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Back")
                    }
                    Button(
                        onClick = {
                            val now = System.currentTimeMillis()
                            val wave = customWaveMinutes.roundToInt()
                            val brk = customBreakMinutes.roundToInt()
                            val cups = customHydrationCups.roundToInt()
                            val cutoff = customCutoffHours.roundToInt()
                            val newPreset = FlowPresetEntity(
                                id = "preset_custom_${UUID.randomUUID()}",
                                name = customName.trim().ifBlank { "My Custom Rhythm" },
                                subtitle = "${wave}m wave · ${brk}m break · ${cutoff}h cutoff · $cups cups",
                                isBuiltIn = false,
                                soundscapeType = customSoundscape.takeIf { it.isNotBlank() },
                                autoShieldHyperFocus = customAutoShield,
                                flowChainEnabled = customFlowChain,
                                woopOnEveryTask = false,
                                ultradianWaveMinutes = wave,
                                recoveryBreakMinutes = brk,
                                burnoutBufferWeight = 1.15f,
                                caffeineCutoffHoursBeforeBed = cutoff,
                                hydrationTargetCups = cups,
                                protectedSlotsJson = "[]",
                                checkInOverrideMaskJson = null,
                                sortOrder = 100,
                                createdAtMillis = now,
                                updatedAtMillis = now
                            )
                            onCreateCustomPreset(newPreset)
                            showCreateEditor = false
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                            contentColor = NeuroFlowThemeV2Colors.OnPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("save_custom_preset_button")
                    ) {
                        Text("Save & Apply", fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                if (isPresetCustomized) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Tweaked from ${activePreset.name}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = NeuroFlowThemeV2Colors.WarmAmber,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    onSelectPreset(activePreset.id)
                                    onDismiss()
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("reapply_active_preset_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Re-apply")
                            }
                        }
                    }
                }

                presets.forEach { preset ->
                    val isSelected = preset.id == activePreset.id
                    Surface(
                        onClick = {
                            onSelectPreset(preset.id)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) {
                            NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
                        } else {
                            NeuroFlowPaletteV2.SurfaceElevated
                        },
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowPaletteV2.BorderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("preset_option_${preset.id}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Active preset",
                                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = NeuroFlowPaletteV2.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!preset.isBuiltIn) {
                                    IconButton(
                                        onClick = { onDeleteCustomPreset(preset.id) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete custom preset",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = preset.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = NeuroFlowPaletteV2.TextSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PresetSpecChip("${preset.ultradianWaveMinutes}m wave")
                                PresetSpecChip("${preset.recoveryBreakMinutes}m break")
                                PresetSpecChip("${preset.caffeineCutoffHoursBeforeBed}h cutoff")
                                PresetSpecChip("${preset.hydrationTargetCups} cups")
                                if (preset.flowChainEnabled) PresetSpecChip("Flow Chain")
                                if (preset.autoShieldHyperFocus) PresetSpecChip("HyperFocus")
                            }
                        }
                    }
                }

                HorizontalDivider(color = NeuroFlowPaletteV2.BorderSubtle.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showSaveSnapshotDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("save_current_preset_button")
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Current", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = { showCreateEditor = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                            contentColor = NeuroFlowThemeV2Colors.OnPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("create_custom_preset_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New Custom", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (showSaveSnapshotDialog) {
        AlertDialog(
            onDismissRequest = { showSaveSnapshotDialog = false },
            title = { Text("Save Current Settings as Preset") },
            text = {
                OutlinedTextField(
                    value = snapshotName,
                    onValueChange = { snapshotName = it },
                    label = { Text("Preset Name") },
                    placeholder = { Text("e.g., My Weekday Flow") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveCurrentAsCustom(snapshotName.trim().ifBlank { "My Flow Rhythm" }, "")
                        snapshotName = ""
                        showSaveSnapshotDialog = false
                        onDismiss()
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveSnapshotDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PresetSpecChip(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = NeuroFlowPaletteV2.SurfaceCard,
        border = BorderStroke(0.75.dp, NeuroFlowPaletteV2.BorderSubtle)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = NeuroFlowPaletteV2.TextSecondary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
