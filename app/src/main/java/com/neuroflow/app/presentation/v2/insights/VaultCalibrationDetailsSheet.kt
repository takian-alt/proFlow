package com.neuroflow.app.presentation.v2.insights

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.domain.timeusage.TimeIntelligenceDetails
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.common.AppRuleChipBar
import com.neuroflow.app.presentation.common.appRuleAccentColor
import com.neuroflow.app.presentation.common.appRuleBucketDisplayLabel
import com.neuroflow.app.presentation.common.rememberAppIconBitmap
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultCalibrationDetailsSheet(
    details: TimeIntelligenceDetails,
    underestimatedPct: Float,
    overestimatedPct: Float,
    appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    onClassifyApp: (packageName: String, appLabel: String, bucketCode: String) -> Unit = { _, _, _ -> },
    onRemoveAppRule: (packageName: String, appLabel: String) -> Unit = { _, _ -> },
    onResetEstimationData: () -> Unit,
    onDismiss: () -> Unit
) {
    var showConfirmReset by remember { mutableStateOf(false) }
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("vault_calibration_details_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Calibration & Friction Details",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = NeuroFlowThemeV2Colors.TextPrimary
                    )
                    Text(
                        text = "Estimation accuracy, peak leverage, continuity & interruptions",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close calibration details",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            // Saved App Rules Manager (always accessible here even for Ignored apps)
            val sortedRules = remember(appCategoryRules) {
                appCategoryRules.sortedByDescending { it.updatedAt }
            }
            if (sortedRules.isNotEmpty()) {
                SavedAppRulesSection(
                    rules = sortedRules,
                    onClassifyApp = onClassifyApp,
                    onRemoveAppRule = onRemoveAppRule
                )
            }

            // Section 1: Deep Time Intelligence Telemetry
            SectionCard(title = "ENERGY & LEVERAGE") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Peak Leverage",
                        value = "${details.peakLeveragePercent}%",
                        accent = NeuroFlowThemeV2Colors.BioMint,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Goal Alignment",
                        value = "${details.goalAlignmentPercent}%",
                        accent = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Avg Focus Block",
                        value = formatDurationBrief(details.avgFocusBlockMinutes),
                        accent = NeuroFlowThemeV2Colors.ElectricIndigo,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Longest Block",
                        value = formatDurationBrief(details.longestFocusBlockMinutes),
                        accent = NeuroFlowThemeV2Colors.DeepViolet,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (details.dangerHourLabel != null) {
                    DetailLine(
                        label = "Primary Leak Window",
                        value = "${details.dangerHourLabel} (${details.dangerHourSharePercent}% of leaks)"
                    )
                }
                if (details.postFocusCrashCount > 0) {
                    DetailLine(
                        label = "Post-Focus Crashes",
                        value = "${details.postFocusCrashCount}× (${formatDurationBrief(details.postFocusCrashMinutes)})"
                    )
                }
                if (details.sleepWasteIncreasePercent != null) {
                    DetailLine(
                        label = "Short-Sleep Leak Spike",
                        value = "+${details.sleepWasteIncreasePercent}% waste on < 6.5h sleep"
                    )
                }
            }

            // Section 2: Estimation Accuracy & Planning Calibration
            SectionCard(title = "ESTIMATION CALIBRATION") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Weighted sMAPE",
                        value = String.format(Locale.US, "%.0f%%", details.weightedSmape),
                        accent = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Planning Factor",
                        value = String.format(Locale.US, "%.2fx", details.planningCalibrationFactor),
                        accent = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.weight(1f)
                    )
                }
                DetailLine(label = "Calibration Grade", value = details.smapeGrade)
                DetailLine(
                    label = "Under / Over-estimated",
                    value = "${underestimatedPct.toInt()}% under · ${overestimatedPct.toInt()}% over"
                )
            }

            // Section 3: Interruption Telemetry
            SectionCard(title = "FOCUS FRICTION TELEMETRY") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        label = "Pauses",
                        value = "${details.pauseResumeCount}",
                        accent = NeuroFlowThemeV2Colors.WarmAmber,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "App Switches",
                        value = "${details.appSwitchCount}",
                        accent = NeuroFlowThemeV2Colors.PulseCoral,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Bursts",
                        value = "${details.interruptionBurstCount}",
                        accent = NeuroFlowThemeV2Colors.DeepViolet,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            if (appCategoryRules.isEmpty()) {
                SectionCard(title = "SAVED APP RULES (0)") {
                    Text(
                        text = "No custom app rules saved yet. Classify apps in Vault → Teach Your Ledger or tap an app in Top Time Consumers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            OutlinedButton(
                onClick = { showConfirmReset = true },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.PulseCoral.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("vault_reset_estimation_btn")
            ) {
                Text(
                    text = "Reset Estimation Data",
                    color = NeuroFlowThemeV2Colors.PulseCoral,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    if (showConfirmReset) {
        AlertDialog(
            onDismissRequest = { showConfirmReset = false },
            title = { Text("Reset Estimation Data?", fontWeight = FontWeight.Bold) },
            text = {
                Text("This clears historical task estimation errors so Smart Plan recalibrates from future tasks.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmReset = false
                        onResetEstimationData()
                        onDismiss()
                    }
                ) { Text("Reset", color = NeuroFlowThemeV2Colors.PulseCoral, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmReset = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
        border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                ),
                color = NeuroFlowThemeV2Colors.TextTertiary
            )
            content()
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = NeuroFlowThemeV2Colors.SlateSurface,
        border = BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.7f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum"
                ),
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = NeuroFlowThemeV2Colors.TextTertiary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.4f))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = NeuroFlowThemeV2Colors.TextPrimary
        )
    }
}

@Composable
private fun SavedAppRulesSection(
    rules: List<AppCategoryRuleEntity>,
    onClassifyApp: (packageName: String, appLabel: String, bucketCode: String) -> Unit,
    onRemoveAppRule: (packageName: String, appLabel: String) -> Unit
) {
    SectionCard(title = "SAVED APP RULES (${rules.size})") {
        Text(
            text = "Reclassify any app across all days, or tap Reset Rule to restore default behavior.",
            style = MaterialTheme.typography.bodySmall,
            color = NeuroFlowThemeV2Colors.TextSecondary
        )
        rules.forEachIndexed { idx, rule ->
            if (idx > 0) {
                HorizontalDivider(color = NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.45f))
            }
            val iconBitmap = rememberAppIconBitmap(rule.packageName)
            val ruleAccent = appRuleAccentColor(rule.bucket)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("saved_app_rule_${rule.packageName}")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                                contentDescription = rule.appLabel,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(7.dp))
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(ruleAccent.copy(alpha = 0.18f))
                            ) {
                                Text(
                                    text = rule.appLabel.take(1).uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = ruleAccent
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rule.appLabel,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = NeuroFlowThemeV2Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = rule.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = NeuroFlowThemeV2Colors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ruleAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, ruleAccent.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = appRuleBucketDisplayLabel(rule.bucket),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = ruleAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                AppRuleChipBar(
                    currentBucketCode = rule.bucket,
                    hasSavedRule = true,
                    onSelectBucket = { code ->
                        onClassifyApp(rule.packageName, rule.appLabel, code)
                    },
                    onRemoveRule = {
                        onRemoveAppRule(rule.packageName, rule.appLabel)
                    },
                    tagPrefix = "details_rule_${rule.packageName}"
                )
            }
        }
    }
}
