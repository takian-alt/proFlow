package com.neuroflow.app.presentation.v2.focus

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import java.util.Locale

/**
 * Slim, single-row HyperFocus shield toggle pill placed directly beneath the focus timer.
 * Keeps vertical footprint minimal while enabling 1-tap instant shielding tied to the active timer
 * plus quick access to the Allow/Block app rules screen.
 */
@Composable
fun FocusHyperFocusShieldChip(
    isActive: Boolean,
    remainingSeconds: Long?,
    blockedCount: Int,
    isBlockerEnabled: Boolean,
    feedbackMessage: String?,
    onToggleShield: () -> Unit,
    onOpenRules: () -> Unit,
    isStrictLockActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val accentColor by animateColorAsState(
        targetValue = when {
            isActive && isStrictLockActive -> NeuroFlowThemeV2Colors.RoseCoral
            isActive -> NeuroFlowPaletteV2.OptimalEmerald
            !isBlockerEnabled -> NeuroFlowThemeV2Colors.WarmAmber
            else -> NeuroFlowThemeV2Colors.ElectricIndigoGlow
        },
        animationSpec = tween(durationMillis = 250),
        label = "hf_chip_accent"
    )
    val containerColor by animateColorAsState(
        targetValue = when {
            isActive && isStrictLockActive -> NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.14f)
            isActive -> NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.14f)
            !isBlockerEnabled -> NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.10f)
            else -> NeuroFlowThemeV2Colors.SlateSurfaceAlt.copy(alpha = 0.90f)
        },
        animationSpec = tween(durationMillis = 250),
        label = "hf_chip_container"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isActive && isStrictLockActive -> NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.55f)
            isActive -> NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.55f)
            !isBlockerEnabled -> NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.40f)
            else -> NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.70f)
        },
        animationSpec = tween(durationMillis = 250),
        label = "hf_chip_border"
    )

    val labelText = buildString {
        when {
            isActive -> {
                append(if (isStrictLockActive) "Strict Lock" else "HyperFocus On")
                if (remainingSeconds != null && remainingSeconds > 0L) {
                    append(" · ")
                    append(formatHyperFocusCountdown(remainingSeconds))
                }
                if (blockedCount > 0) {
                    append(" · $blockedCount blocked")
                }
            }
            !isBlockerEnabled -> append("HyperFocus · Setup")
            blockedCount > 0 -> append("HyperFocus · Off · $blockedCount blocked")
            else -> append("HyperFocus · Off")
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("focus_hyperfocus_chip")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 4.dp, end = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 50.dp, bottomStart = 50.dp))
                        .clickable(
                            role = Role.Switch,
                            onClickLabel = when {
                                isActive && isStrictLockActive -> "Strict Lock active"
                                isActive -> "Turn off HyperFocus shield"
                                else -> "Turn on HyperFocus shield"
                            },
                            onClick = onToggleShield
                        )
                        .heightIn(min = 48.dp)
                        .padding(start = 12.dp, end = 10.dp)
                        .testTag("focus_hyperfocus_toggle")
                ) {
                    Icon(
                        imageVector = if (isActive) Icons.Default.Shield else Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isActive) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowThemeV2Colors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(borderColor.copy(alpha = 0.6f))
                )

                IconButton(
                    onClick = onOpenRules,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("focus_hyperfocus_rules_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Manage HyperFocus blocked apps",
                        tint = if (isActive) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowThemeV2Colors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = !feedbackMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(50),
                color = NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.40f)),
                modifier = Modifier.testTag("focus_hyperfocus_feedback_pill")
            ) {
                Text(
                    text = feedbackMessage.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/**
 * Lightweight 1-tap readiness prompt when user taps the Focus HyperFocus shield
 * before enabling Accessibility Guard or selecting blocked apps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusHyperFocusSetupSheet(
    isBlockerEnabled: Boolean,
    blockedCount: Int,
    onAutoBlockAndStart: () -> Unit,
    onStartAnyway: () -> Unit,
    onOpenRules: () -> Unit,
    onDismiss: () -> Unit,
    strictLockSelected: Boolean = true,
    onSelectStrictLock: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NeuroFlowThemeV2Colors.SlateSurface,
        modifier = Modifier.testTag("focus_hyperfocus_setup_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = NeuroFlowThemeV2Colors.ElectricIndigoGlow,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Quick HyperFocus Setup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "Block distracting apps for this focus sprint",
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
                        contentDescription = "Close setup sheet",
                        tint = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }

            // Accessibility Guard status card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isBlockerEnabled) {
                    NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.12f)
                } else {
                    NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.12f)
                },
                border = BorderStroke(
                    1.dp,
                    if (isBlockerEnabled) {
                        NeuroFlowPaletteV2.OptimalEmerald.copy(alpha = 0.40f)
                    } else {
                        NeuroFlowThemeV2Colors.WarmAmber.copy(alpha = 0.45f)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isBlockerEnabled) Icons.Default.CheckCircle else Icons.Default.Shield,
                            contentDescription = null,
                            tint = if (isBlockerEnabled) NeuroFlowPaletteV2.OptimalEmerald else NeuroFlowThemeV2Colors.WarmAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (isBlockerEnabled) {
                                "Accessibility Guard is Ready"
                            } else {
                                "Enable Accessibility Guard"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                    }
                    Text(
                        text = if (isBlockerEnabled) {
                            "Blocked apps will be intercepted immediately while HyperFocus is on."
                        } else {
                            "Turn on NeuroFlow in Android Accessibility settings so distracting apps can be blocked automatically."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                    if (!isBlockerEnabled) {
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NeuroFlowThemeV2Colors.WarmAmber,
                                contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowThemeV2Colors.WarmAmber)
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("focus_hf_open_accessibility_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Open Accessibility Settings",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Strict Lock vs Standard selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = { onSelectStrictLock(true) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (strictLockSelected) {
                        NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.14f)
                    } else {
                        NeuroFlowThemeV2Colors.SlateSurfaceAlt
                    },
                    border = BorderStroke(
                        width = if (strictLockSelected) 1.5.dp else 1.dp,
                        color = if (strictLockSelected) {
                            NeuroFlowThemeV2Colors.RoseCoral.copy(alpha = 0.65f)
                        } else {
                            NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f)
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("focus_hf_mode_strict")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Strict Lock",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (strictLockSelected) NeuroFlowThemeV2Colors.RoseCoral else NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "No early exit · Freezes apps & Settings",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }

                Surface(
                    onClick = { onSelectStrictLock(false) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (!strictLockSelected) {
                        NeuroFlowThemeV2Colors.ElectricIndigo.copy(alpha = 0.16f)
                    } else {
                        NeuroFlowThemeV2Colors.SlateSurfaceAlt
                    },
                    border = BorderStroke(
                        width = if (!strictLockSelected) 1.5.dp else 1.dp,
                        color = if (!strictLockSelected) {
                            NeuroFlowThemeV2Colors.ElectricIndigoGlow.copy(alpha = 0.7f)
                        } else {
                            NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.6f)
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("focus_hf_mode_standard")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Standard",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (!strictLockSelected) NeuroFlowThemeV2Colors.ElectricIndigoGlow else NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "Flexible · Turn off anytime",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }
            }

            // App Rules action card / primary CTA
            if (blockedCount == 0) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = NeuroFlowThemeV2Colors.SlateSurfaceAlt,
                    border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "No distracting apps are blocked yet",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = NeuroFlowThemeV2Colors.TextPrimary
                        )
                        Text(
                            text = "Auto-block social, video, gaming, and browser apps in 1 tap while keeping utilities like Phone, Clock, and Calendar allowed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeuroFlowThemeV2Colors.TextSecondary
                        )
                    }
                }

                Button(
                    onClick = onAutoBlockAndStart,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                        contentColor = NeuroFlowThemeV2Colors.OnPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("focus_hf_auto_block_start_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Auto-Block Distractions & Start",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (isBlockerEnabled) {
                Button(
                    onClick = onStartAnyway,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeuroFlowPaletteV2.OptimalEmerald,
                        contentColor = NeuroFlowPaletteV2.onAccentColorForTheme(NeuroFlowPaletteV2.OptimalEmerald)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("focus_hf_start_ready_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Start HyperFocus ($blockedCount Blocked)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            OutlinedButton(
                onClick = {
                    onDismiss()
                    onOpenRules()
                },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, NeuroFlowThemeV2Colors.SlateBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("focus_hf_pick_apps_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = NeuroFlowThemeV2Colors.TextPrimary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (blockedCount > 0) "Edit Blocked Apps ($blockedCount)" else "Pick Apps Manually",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = NeuroFlowThemeV2Colors.TextPrimary
                )
            }

            if (!isBlockerEnabled && blockedCount > 0) {
                TextButton(
                    onClick = onStartAnyway,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(min = 48.dp)
                        .testTag("focus_hf_start_anyway_btn")
                ) {
                    Text(
                        text = "Start Shield Anyway",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeuroFlowThemeV2Colors.TextSecondary
                    )
                }
            }
        }
    }
}

private fun formatHyperFocusCountdown(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
}
