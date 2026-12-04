package com.neuroflow.app.feature.hyperfocus.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.domain.model.RewardTier
import com.neuroflow.app.feature.hyperfocus.HyperFocusViewModel
import com.neuroflow.app.feature.hyperfocus.domain.RewardEngine
import com.neuroflow.app.feature.hyperfocus.domain.UltradianProgressSnapshot
import java.util.Locale

@Composable
fun RewardSection(viewModel: HyperFocusViewModel, modifier: Modifier = Modifier) {
    val prefs by viewModel.hyperFocusPrefs.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val ultradian by viewModel.ultradianProgress.collectAsState()
    val rewardCounts by viewModel.rewardCounts.collectAsState()
    val claimedCode by viewModel.claimedCodeToShow.collectAsState()
    val claimedTier by viewModel.claimedCodeTier.collectAsState()

    if (!prefs.isActive) return

    if (prefs.sessionMode == HyperFocusSessionMode.TIME_BASED) {
        UltradianTimeRewardSection(
            snapshot = ultradian,
            isStrictLock = prefs.strictLockEnabled,
            onClaimBreakPass = { tier -> viewModel.claimRewardForTier(tier) },
            onResumeFocusEarly = { viewModel.resumeFromBreakPassEarly() },
            modifier = modifier
        )
        return
    }

    Column(
        modifier = modifier
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Rewards",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )

        Text(
            text = "${progress.completedSinceActivation} / ${progress.totalTarget} tasks complete",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(4.dp))

        // One row per tier (skip NONE and FULL for display purposes — FULL shown separately)
        val displayTiers = listOf(
            RewardTier.MICRO to "2 min unlock",
            RewardTier.PARTIAL to "10 min unlock",
            RewardTier.EARNED to "30 min unlock",
            RewardTier.FULL to "Full unlock"
        )

        displayTiers.forEach { (tier, label) ->
            val isEarned = RewardEngine.isTierEarned(
                tier = tier,
                completedSinceActivation = progress.completedSinceActivation,
                totalTarget = progress.totalTarget,
                emergencyUsed = prefs.emergencyUsed
            )
            val isReachable = RewardEngine.isTierReachable(
                tier = tier,
                totalTarget = progress.totalTarget,
                emergencyUsed = prefs.emergencyUsed
            )
            val hasUnclaimedCode = (rewardCounts[tier] ?: 0) > 0
            // Hide the FULL tier claim button once planning is pending (code already claimed)
            val isPlanningPending = prefs.state == com.neuroflow.app.domain.model.HyperFocusState.FULL_REWARD_PENDING
            val isAvailable = isReachable && isEarned && hasUnclaimedCode && !(tier == RewardTier.FULL && isPlanningPending)
            val isPendingThisTier = claimedCode != null && claimedTier == tier

            val haptic = LocalHapticFeedback.current

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = when {
                    isPendingThisTier || (isEarned && !hasUnclaimedCode) ->
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    isEarned ->
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else ->
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = label,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = if (isEarned)
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    !isReachable -> "Not available for current target"
                                    !isEarned -> "Not yet earned"
                                    !hasUnclaimedCode -> "Already used"
                                    else -> "Earned — ready to claim"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.claimRewardForTier(tier)
                            },
                            enabled = isAvailable,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Text(if (isPendingThisTier) "Show" else "Claim")
                        }
                    }

                    // Show the claimed code inline under this tier row
                    if (isPendingThisTier && claimedCode != null) {
                        val code = claimedCode ?: return@Column
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "Your code:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = code,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 28.sp,
                                letterSpacing = 4.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.submitCode(code)
                                viewModel.dismissClaimedCode()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Redeem Pass Now")
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.dismissClaimedCode()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UltradianTimeRewardSection(
    snapshot: UltradianProgressSnapshot,
    isStrictLock: Boolean,
    onClaimBreakPass: (RewardTier) -> Unit,
    onResumeFocusEarly: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .padding(vertical = 8.dp)
            .testTag("ultradian_rewards_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Ultradian Focus Rewards",
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp
        )

        // Pure Focus Progress Header Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${snapshot.pureFocusMinutes}m / ${snapshot.sessionDurationMinutes}m focused",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isStrictLock) "Strict Lock" else "Standard",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isStrictLock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }

                LinearProgressIndicator(
                    progress = { snapshot.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    strokeCap = StrokeCap.Round
                )

                val next = snapshot.nextMilestone
                val nextLine = when {
                    snapshot.activeBreakSecondsRemaining != null -> {
                        "Recharge break active — focus accrual paused so breaks never shortcut milestones."
                    }
                    next != null -> {
                        "${snapshot.minutesToNextMilestone}m pure focus until ${next.title} (${next.scienceLabel})"
                    }
                    else -> {
                        "All reachable milestones unlocked — full unlock triggers automatically when timer ends."
                    }
                }
                Text(
                    text = nextLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Active Break Pass Banner
        val activeBreakSecs = snapshot.activeBreakSecondsRemaining
        if (activeBreakSecs != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ultradian_active_break_card"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recharge Break Active",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = formatMinutesSeconds(activeBreakSecs),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = "Blocked apps are unlocked during your break and will re-lock automatically when the timer hits zero.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onResumeFocusEarly()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ultradian_resume_early_btn")
                    ) {
                        Text("Resume Focus Early", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Science-Based Ultradian Milestones (25m / 50m / 90m)
        snapshot.milestones.forEach { status ->
            val milestone = status.milestone
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ultradian_milestone_${milestone.tier.name.lowercase()}"),
                shape = RoundedCornerShape(16.dp),
                color = when {
                    status.isCurrentlyActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    status.canClaimNow -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    status.isClaimed -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                }
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = milestone.title,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = milestone.scienceLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onClaimBreakPass(milestone.tier)
                            },
                            enabled = status.canClaimNow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ultradian_claim_${milestone.tier.name.lowercase()}"),
                            colors = ButtonDefaults.buttonColors(
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            val buttonLabel = when {
                                status.isCurrentlyActive -> "Active"
                                status.isClaimed -> "Used"
                                !status.isReachable -> "Locked"
                                status.canClaimNow -> "Claim ${milestone.breakMinutes}m"
                                else -> "At ${milestone.requiredFocusMinutes}m"
                            }
                            Text(buttonLabel, fontWeight = FontWeight.Bold)
                        }
                    }

                    Text(
                        text = when {
                            !status.isReachable -> "Available on ${milestone.requiredFocusMinutes}m+ sessions. ${milestone.scienceNote}"
                            status.isCurrentlyActive -> "Currently active — enjoy your recharge break."
                            status.isClaimed -> "Break pass completed."
                            status.canClaimNow -> "Earned! Tap Claim to unlock apps for ${milestone.breakMinutes} minutes."
                            else -> {
                                val minsLeft = (milestone.requiredFocusMinutes - snapshot.pureFocusMinutes).coerceAtLeast(1)
                                "${minsLeft}m of pure focus remaining. ${milestone.scienceNote}"
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Full Session Completion Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Full Automatic Unlock",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Text(
                    text = "When your ${snapshot.sessionDurationMinutes}m focus block reaches 100%, HyperFocus ends automatically and restores all apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatMinutesSeconds(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
}
