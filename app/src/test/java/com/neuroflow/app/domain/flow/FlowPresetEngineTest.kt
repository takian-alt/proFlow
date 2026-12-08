package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowPresetEngineTest {

    @Test
    fun `applying built-in preset preserves woopEnabled and all 8 check-ins while toggling woopAutoPromptOnStart`() {
        val deepFlow = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_DEEP_FLOW }
        val initial = UserPreferences(
            woopEnabled = true,
            woopAutoPromptOnStart = true,
            checkInsMasterEnabled = true
        )

        val (updated, _) = FlowPresetEngine.applyPresetToPreferences(initial, deepFlow)

        assertTrue("Pull-only WOOP capability must remain enabled", updated.woopEnabled)
        assertFalse("Deep Flow disables automatic WOOP start gate", updated.woopAutoPromptOnStart)
        assertEquals(FlowPresetEntity.BUILT_IN_DEEP_FLOW, updated.activePresetId)
        assertFalse(updated.isPresetCustomized)
        assertEquals(90, updated.focusBreakThresholdMinutes)
        assertEquals(15, updated.defaultBreakMinutes)
        assertEquals(true, updated.autoShieldHyperFocus)
        assertEquals("BROWN_NOISE", updated.activeSoundscapeType)

        // All 8 check-in configs must remain enabled and untouched
        val configs = SmartAssistantCodecs.parseCheckInConfigs(updated.checkInConfigJson)
        assertEquals(CheckInLogType.entries.size, configs.size)
        assertTrue("Built-in preset must never disable check-ins", configs.all { it.enabled })
    }

    @Test
    fun `effective caffeine cutoff takes conservative earlier of PK model and bedtime minus preset hours`() {
        // 23:00 bedtime: 10h cutoff = 13:00 (780m); PK 100mg cutoff is ~15:26 (926m) -> 13:00 is more conservative
        val sleepRepairCutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = 23,
            caffeineCutoffHoursBeforeBed = 10,
            doseMg = 100.0
        )
        assertEquals(13 * 60, sleepRepairCutoff)

        // 23:00 bedtime with large 300mg dose & loose 4h preset -> PK cutoff is much earlier than 19:00
        val heavyDoseCutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = 23,
            caffeineCutoffHoursBeforeBed = 4,
            doseMg = 300.0
        )
        assertTrue(
            "Heavy dose PK cutoff ($heavyDoseCutoff) must be earlier than 19:00 (1140m)",
            heavyDoseCutoff < 19 * 60
        )
    }

    @Test
    fun `mergePresetProtectedSlots replaces old preset slots, keeps manual slots, and avoids same-category overlaps`() {
        val balanced = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH }
        val deepFlow = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_DEEP_FLOW }

        val manualLunch = ProtectedTimeSlot(
            id = "manual_lunch",
            label = "My Own Lunch",
            startMinuteOfDay = 12 * 60 + 15, // Overlaps Balanced preset lunch (12:30-13:00)
            durationMinutes = 45,
            category = PtsCategory.MEAL,
            originPresetId = null
        )
        val oldPresetSlot = ProtectedTimeSlot(
            id = "pts_old_deep",
            label = "Old Deep Reset",
            startMinuteOfDay = 13 * 60,
            durationMinutes = 15,
            category = PtsCategory.BREAK,
            originPresetId = deepFlow.id
        )

        val merged = FlowPresetEngine.mergePresetProtectedSlots(
            existingSlots = listOf(manualLunch, oldPresetSlot),
            previousPresetId = deepFlow.id,
            nextPreset = balanced
        )

        assertTrue("Manual lunch must be preserved", merged.any { it.id == "manual_lunch" })
        assertFalse("Old Deep Flow preset slot must be replaced", merged.any { it.id == "pts_old_deep" })
        assertEquals(
            "Balanced preset MEAL overlapping manual MEAL must not duplicate",
            1,
            merged.count { it.category == PtsCategory.MEAL }
        )
        assertTrue(
            "Non-overlapping Balanced EXERCISE & BREAK slots should be added",
            merged.any { it.category == PtsCategory.EXERCISE && it.originPresetId == balanced.id } &&
                merged.any { it.category == PtsCategory.BREAK && it.originPresetId == balanced.id }
        )
    }

    @Test
    fun `detachEditedSlotFromPreset clears originPresetId and isDivergentFromPreset detects manual overrides`() {
        val presetSlot = ProtectedTimeSlot(
            id = "pts_1",
            label = "Reset",
            startMinuteOfDay = 900,
            durationMinutes = 15,
            category = PtsCategory.BREAK,
            originPresetId = FlowPresetEntity.BUILT_IN_BALANCED_HEALTH
        )
        val detached = FlowPresetEngine.detachEditedSlotFromPreset(presetSlot)
        assertNull(detached.originPresetId)

        val balanced = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH }
        val (synced, _) = FlowPresetEngine.applyPresetToPreferences(UserPreferences(), balanced)
        assertFalse(FlowPresetEngine.isDivergentFromPreset(synced, balanced))

        val customized = synced.copy(focusBreakThresholdMinutes = 75)
        assertTrue(FlowPresetEngine.isDivergentFromPreset(customized, balanced))
    }
}
