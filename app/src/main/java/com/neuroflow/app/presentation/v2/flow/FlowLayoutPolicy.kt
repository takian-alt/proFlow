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
        baseOvertimePolicyAllows: Boolean
    ): Boolean {
        if (!baseOvertimePolicyAllows) return false
        if (isShutdownCompletedForCycle) return false
        // FlowSpotlightHeroCard already renders WIND-DOWN ACTIVE with Overtime & Wrap Up actions.
        val windDownHeroAlreadyShown = currentPhase == EnergyPhase.WIND_DOWN && !hasActiveTakeoverSlot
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
