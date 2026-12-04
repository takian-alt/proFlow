package com.neuroflow.app.presentation.v2.flow

import com.neuroflow.app.domain.model.EnergyPhase
import kotlin.math.roundToInt

/**
 * Pure presentation policy helpers keeping the Flow home screen decluttered:
 * - Prevents duplicate Wind-Down / Overtime banners when the Wind-Down hero card is already visible.
 * - Derives a single concise status badge for the unified Energy & Bio Hub pill.
 */
object FlowLayoutPolicy {

    fun shouldShowSecondaryOvertimeBanner(
        isShutdownCompletedForCycle: Boolean,
        currentPhase: EnergyPhase,
        hasActiveTakeoverSlot: Boolean,
        baseOvertimePolicyAllows: Boolean,
        hasTopTask: Boolean = false
    ): Boolean {
        if (!baseOvertimePolicyAllows) return false
        if (isShutdownCompletedForCycle) return false
        // FlowSpotlightHeroCard renders the empty-queue Wind-Down card (with Overtime & Wrap Up)
        // only when there is no active takeover slot and no top task replacing it.
        val windDownHeroAlreadyShown =
            currentPhase == EnergyPhase.WIND_DOWN && !hasActiveTakeoverSlot && !hasTopTask
        return !windDownHeroAlreadyShown
    }

    fun resolveEnergyHubHighlightBadge(
        boostPoints: Int,
        boosterRecommendationsCount: Int,
        activePlasmaMg: Double,
        simulationState: SimulationState
    ): String? {
        val simDelta = simulationState.outcome?.netEnergyDeltaPercent
        return when {
            simulationState.isActive && simDelta != null -> {
                if (simDelta >= 0) "Sim +${simDelta}%" else "Sim ${simDelta}%"
            }
            boostPoints > 0 -> "+${boostPoints}%"
            boosterRecommendationsCount > 0 -> "$boosterRecommendationsCount Boost"
            activePlasmaMg >= 10.0 -> "${activePlasmaMg.roundToInt()}mg"
            else -> null
        }
    }
}
