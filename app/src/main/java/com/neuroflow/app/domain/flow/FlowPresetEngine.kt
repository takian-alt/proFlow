package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.FlowPresetDao
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.service.StimulantType
import com.neuroflow.app.domain.service.computeLatestSafeStimulantCutoffMinute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-Kotlin Rhythm Preset policy & write-through engine.
 *
 * Enforces:
 * - Zero feature deletions: built-in presets NEVER disable any of the 8 CheckInLogTypes.
 * - Pull-only WOOP separation: writes [UserPreferences.woopAutoPromptOnStart] while preserving [UserPreferences.woopEnabled].
 * - Non-destructive protected slots: replaces only slots owned by prior preset, skips duplicates
 *   overlapping user manual slots of the same category, and detaches manually edited preset slots.
 */
object FlowPresetEngine {

    /**
     * Conservative effective caffeine cutoff minute of day [0..1439]:
     * min(pharmacokinetic safe cutoff, bedtime - caffeineCutoffHoursBeforeBed).
     */
    fun computeEffectiveCaffeineCutoffMinute(
        sleepHour: Int,
        caffeineCutoffHoursBeforeBed: Int,
        doseMg: Double = 100.0,
        type: StimulantType = StimulantType.CAFFEINE
    ): Int {
        val pkCutoff = computeLatestSafeStimulantCutoffMinute(
            sleepHour = sleepHour,
            doseMg = doseMg,
            type = type
        )
        val normalizedSleep = if (sleepHour in 0..4) (sleepHour + 24) * 60 else sleepHour.coerceIn(5, 23) * 60
        val presetCutoffUnwrapped = normalizedSleep - caffeineCutoffHoursBeforeBed.coerceIn(4, 14) * 60
        val presetCutoff = ((presetCutoffUnwrapped % 1440) + 1440) % 1440

        // Compare distances before bedtime so midnight wrap-around stays strictly conservative
        val pkHoursBeforeBed = minutesBeforeBed(pkCutoff, normalizedSleep)
        val presetHoursBeforeBed = minutesBeforeBed(presetCutoff, normalizedSleep)
        return if (presetHoursBeforeBed >= pkHoursBeforeBed) presetCutoff else pkCutoff
    }

    private fun minutesBeforeBed(clockMinute: Int, normalizedSleepMinute: Int): Int {
        val adjusted = if (clockMinute > normalizedSleepMinute) clockMinute - 1440 else clockMinute
        return (normalizedSleepMinute - adjusted).coerceAtLeast(0)
    }

    /**
     * Applies [preset] onto [current] preferences, returning the updated [UserPreferences]
     * and the merged list of [ProtectedTimeSlot]s.
     */
    fun applyPresetToPreferences(
        current: UserPreferences,
        preset: FlowPresetEntity
    ): Pair<UserPreferences, List<ProtectedTimeSlot>> {
        val mergedSlots = mergePresetProtectedSlots(
            existingSlots = current.protectedTimeSlots,
            previousPresetId = current.activePresetId,
            nextPreset = preset
        )

        val updatedCheckInConfigJson = if (!preset.isBuiltIn && !preset.checkInOverrideMaskJson.isNullOrBlank()) {
            applyCustomCheckInMask(current.checkInConfigJson, preset.checkInOverrideMaskJson)
        } else {
            // Built-in presets strictly preserve all 8 check-ins untouched
            current.checkInConfigJson
        }

        val updatedPrefs = current.copy(
            activePresetId = preset.id,
            isPresetCustomized = false,
            flowChainAutoContinueEnabled = preset.flowChainEnabled,
            woopAutoPromptOnStart = preset.woopOnEveryTask,
            // Preserve woopEnabled so pull-only WOOP remains accessible via focus chip
            focusBreakThresholdMinutes = preset.ultradianWaveMinutes.coerceIn(25, 120),
            defaultBreakMinutes = preset.recoveryBreakMinutes.coerceIn(5, 30),
            autoSchedulingBreakAfterCognitiveMinutes = preset.ultradianWaveMinutes.coerceIn(30, 180),
            autoSchedulingBreakDurationMinutes = preset.recoveryBreakMinutes.coerceIn(5, 30),
            autoShieldHyperFocus = preset.autoShieldHyperFocus,
            activeSoundscapeType = preset.soundscapeType.orEmpty(),
            caffeineCutoffHoursBeforeBed = preset.caffeineCutoffHoursBeforeBed.coerceIn(4, 14),
            hydrationTargetCount = preset.hydrationTargetCups.coerceIn(4, 20),
            protectedTimeSlots = mergedSlots,
            checkInConfigJson = updatedCheckInConfigJson
        )
        return updatedPrefs to mergedSlots
    }

    /**
     * Replaces slots tagged with [previousPresetId] (or any built-in preset ID) while keeping
     * all manual / user-edited slots (`originPresetId == null`) untouched and skipping any
     * incoming preset slot that overlaps an existing manual slot of the same category.
     */
    fun mergePresetProtectedSlots(
        existingSlots: List<ProtectedTimeSlot>,
        previousPresetId: String?,
        nextPreset: FlowPresetEntity
    ): List<ProtectedTimeSlot> {
        val retainedManualAndOther = existingSlots.filter { slot ->
            val owner = slot.originPresetId
            owner == null || (owner != previousPresetId && owner !in FlowPresetEntity.BUILT_IN_IDS)
        }
        val incomingTemplate = FlowPresetEntity.decodeTemplateSlots(
            json = nextPreset.protectedSlotsJson,
            presetId = nextPreset.id
        )

        val additions = incomingTemplate.filter { candidate ->
            retainedManualAndOther.none { existing ->
                existing.category == candidate.category && intervalsOverlap(
                    startA = existing.startMinuteOfDay,
                    durA = existing.durationMinutes,
                    startB = candidate.startMinuteOfDay,
                    durB = candidate.durationMinutes
                )
            }
        }
        return retainedManualAndOther + additions
    }

    private fun intervalsOverlap(startA: Int, durA: Int, startB: Int, durB: Int): Boolean {
        val endA = startA + durA.coerceAtLeast(1)
        val endB = startB + durB.coerceAtLeast(1)
        return startA < endB && startB < endA
    }

    /**
     * Detaches a preset-owned slot when the user manually edits it so future preset switches
     * preserve the user's customization.
     */
    fun detachEditedSlotFromPreset(slot: ProtectedTimeSlot): ProtectedTimeSlot =
        if (slot.originPresetId != null) slot.copy(originPresetId = null) else slot

    /**
     * Detects whether mapped user settings have diverged from the active [preset]
     * (Auto-Custom badge detection).
     */
    fun isDivergentFromPreset(prefs: UserPreferences, preset: FlowPresetEntity): Boolean {
        return prefs.flowChainAutoContinueEnabled != preset.flowChainEnabled ||
            prefs.woopAutoPromptOnStart != preset.woopOnEveryTask ||
            prefs.focusBreakThresholdMinutes != preset.ultradianWaveMinutes.coerceIn(25, 120) ||
            prefs.defaultBreakMinutes != preset.recoveryBreakMinutes.coerceIn(5, 30) ||
            prefs.autoShieldHyperFocus != preset.autoShieldHyperFocus ||
            prefs.activeSoundscapeType != preset.soundscapeType.orEmpty() ||
            prefs.caffeineCutoffHoursBeforeBed != preset.caffeineCutoffHoursBeforeBed.coerceIn(4, 14) ||
            prefs.hydrationTargetCount != preset.hydrationTargetCups.coerceIn(4, 20)
    }

    /**
     * Captures the user's current mapped settings as a new user-created [FlowPresetEntity].
     */
    fun snapshotCustomPresetFromPreferences(
        name: String,
        subtitle: String,
        prefs: UserPreferences,
        basePreset: FlowPresetEntity? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): FlowPresetEntity {
        val newId = "preset_custom_${UUID.randomUUID()}"
        val ownedSlots = prefs.protectedTimeSlots
            .filter { it.dateMillis == null }
            .map { it.copy(id = "pts_${newId}_${it.startMinuteOfDay}", originPresetId = newId) }
        return FlowPresetEntity(
            id = newId,
            name = name.trim().ifBlank { "My Flow Rhythm" },
            subtitle = subtitle.trim().ifBlank {
                "${prefs.focusBreakThresholdMinutes}m waves · ${prefs.defaultBreakMinutes}m breaks · ${prefs.hydrationTargetCount} cups"
            },
            isBuiltIn = false,
            soundscapeType = prefs.activeSoundscapeType.takeIf { it.isNotBlank() },
            autoShieldHyperFocus = prefs.autoShieldHyperFocus,
            flowChainEnabled = prefs.flowChainAutoContinueEnabled,
            woopOnEveryTask = prefs.woopAutoPromptOnStart,
            ultradianWaveMinutes = prefs.focusBreakThresholdMinutes.coerceIn(25, 120),
            recoveryBreakMinutes = prefs.defaultBreakMinutes.coerceIn(5, 30),
            burnoutBufferWeight = basePreset?.burnoutBufferWeight ?: 1.15f,
            caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed.coerceIn(4, 14),
            hydrationTargetCups = prefs.hydrationTargetCount.coerceIn(4, 20),
            protectedSlotsJson = FlowPresetEntity.encodeTemplateSlots(ownedSlots),
            checkInOverrideMaskJson = null,
            sortOrder = 100,
            createdAtMillis = nowMillis,
            updatedAtMillis = nowMillis
        )
    }

    private fun applyCustomCheckInMask(existingConfigJson: String, maskJson: String): String {
        val configs = SmartAssistantCodecs.parseCheckInConfigs(existingConfigJson)
        val maskObj = runCatching { JSONObject(maskJson) }.getOrNull() ?: return existingConfigJson
        val updated = configs.map { cfg ->
            if (maskObj.has(cfg.type.name)) {
                val entry = maskObj.opt(cfg.type.name)
                when (entry) {
                    is Boolean -> cfg.copy(enabled = entry)
                    is JSONObject -> cfg.copy(
                        enabled = entry.optBoolean("enabled", cfg.enabled),
                        defaultMinuteOfDay = entry.optInt("minuteOfDay", cfg.defaultMinuteOfDay).coerceIn(0, 1439)
                    )
                    else -> cfg
                }
            } else {
                cfg
            }
        }
        return SmartAssistantCodecs.encodeCheckInConfigs(updated)
    }

    fun resolvePresetById(presets: List<FlowPresetEntity>, id: String): FlowPresetEntity {
        val all = presets.ifEmpty { FlowPresetEntity.builtInSeedPresets() }
        return all.firstOrNull { it.id == id }
            ?: all.firstOrNull { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH }
            ?: all.first()
    }
}

@Singleton
class FlowPresetRepository @Inject constructor(
    private val flowPresetDao: FlowPresetDao,
    private val preferencesDataStore: UserPreferencesDataStore
) {
    fun observeAllPresets(): Flow<List<FlowPresetEntity>> =
        flowPresetDao.observeAll().map { list ->
            if (list.isEmpty()) FlowPresetEntity.builtInSeedPresets() else list
        }

    suspend fun ensureBuiltInsSeeded() {
        flowPresetDao.insertIgnoreAll(FlowPresetEntity.builtInSeedPresets())
    }

    suspend fun getAllPresets(): List<FlowPresetEntity> {
        ensureBuiltInsSeeded()
        return flowPresetDao.getAll()
    }

    suspend fun getActivePreset(): FlowPresetEntity {
        val prefs = preferencesDataStore.preferencesFlow.first()
        return FlowPresetEngine.resolvePresetById(getAllPresets(), prefs.activePresetId)
    }

    suspend fun applyPreset(presetId: String): FlowPresetEntity {
        ensureBuiltInsSeeded()
        val preset = FlowPresetEngine.resolvePresetById(flowPresetDao.getAll(), presetId)
        val current = preferencesDataStore.preferencesFlow.first()
        val (updatedPrefs, mergedSlots) = FlowPresetEngine.applyPresetToPreferences(current, preset)
        preferencesDataStore.updatePreferences { updatedPrefs }
        preferencesDataStore.updateProtectedTimeSlots(mergedSlots)
        return preset
    }

    suspend fun saveCurrentAsCustomPreset(name: String, subtitle: String = ""): FlowPresetEntity {
        ensureBuiltInsSeeded()
        val current = preferencesDataStore.preferencesFlow.first()
        val base = flowPresetDao.getById(current.activePresetId)
        val custom = FlowPresetEngine.snapshotCustomPresetFromPreferences(
            name = name,
            subtitle = subtitle,
            prefs = current,
            basePreset = base
        )
        flowPresetDao.upsert(custom)
        preferencesDataStore.updatePreferences {
            it.copy(activePresetId = custom.id, isPresetCustomized = false)
        }
        return custom
    }

    suspend fun upsertCustomPreset(preset: FlowPresetEntity, activate: Boolean = true): FlowPresetEntity {
        ensureBuiltInsSeeded()
        val safePreset = preset.copy(
            isBuiltIn = false,
            updatedAtMillis = System.currentTimeMillis()
        )
        flowPresetDao.upsert(safePreset)
        if (activate) {
            applyPreset(safePreset.id)
        }
        return safePreset
    }

    suspend fun deleteCustomPreset(id: String) {
        val existing = flowPresetDao.getById(id) ?: return
        if (existing.isBuiltIn) return
        flowPresetDao.deleteCustomById(id)
        val current = preferencesDataStore.preferencesFlow.first()
        if (current.activePresetId == id) {
            applyPreset(FlowPresetEntity.BUILT_IN_BALANCED_HEALTH)
        }
    }

    suspend fun markPresetCustomizedIfDivergent() {
        val current = preferencesDataStore.preferencesFlow.first()
        val preset = flowPresetDao.getById(current.activePresetId) ?: return
        val divergent = FlowPresetEngine.isDivergentFromPreset(current, preset)
        if (divergent != current.isPresetCustomized) {
            preferencesDataStore.updatePreferences { it.copy(isPresetCustomized = divergent) }
        }
    }
}
