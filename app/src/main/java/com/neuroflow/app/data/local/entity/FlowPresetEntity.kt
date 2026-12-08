package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import com.neuroflow.app.domain.model.PtsRecurrence
import org.json.JSONArray
import org.json.JSONObject

/**
 * Room v33 entity storing built-in and user-created Rhythm Presets.
 *
 * Built-in presets ALWAYS keep [checkInOverrideMaskJson] == null so all 8
 * physiological check-in popups remain active by default (zero feature deletions).
 */
@Entity(tableName = "flow_presets")
data class FlowPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val subtitle: String = "",
    val isBuiltIn: Boolean = false,
    val soundscapeType: String? = null,
    val autoShieldHyperFocus: Boolean = false,
    val flowChainEnabled: Boolean = true,
    val woopOnEveryTask: Boolean = false,
    val ultradianWaveMinutes: Int = 60,
    val recoveryBreakMinutes: Int = 10,
    val burnoutBufferWeight: Float = 1.0f,
    val caffeineCutoffHoursBeforeBed: Int = 9,
    val hydrationTargetCups: Int = 10,
    val protectedSlotsJson: String = "[]",
    val checkInOverrideMaskJson: String? = null,
    val sortOrder: Int = 0,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
) {
    companion object {
        const val BUILT_IN_DEEP_FLOW = "preset_deep_flow"
        const val BUILT_IN_BALANCED_HEALTH = "preset_balanced_health"
        const val BUILT_IN_LOW_WILL_RESCUE = "preset_low_will_rescue"
        const val BUILT_IN_SLEEP_REPAIR = "preset_sleep_repair"

        val BUILT_IN_IDS: Set<String> = setOf(
            BUILT_IN_DEEP_FLOW,
            BUILT_IN_BALANCED_HEALTH,
            BUILT_IN_LOW_WILL_RESCUE,
            BUILT_IN_SLEEP_REPAIR
        )

        fun encodeTemplateSlots(slots: List<ProtectedTimeSlot>): String {
            val arr = JSONArray()
            slots.forEach { slot ->
                arr.put(
                    JSONObject().apply {
                        put("id", slot.id)
                        put("label", slot.label)
                        put("startMinuteOfDay", slot.startMinuteOfDay)
                        put("durationMinutes", slot.durationMinutes)
                        put("recurrence", slot.recurrence.name)
                        put("weekdayBitmask", slot.weekdayBitmask)
                        put("category", slot.category.name)
                        put("recoveryBufferMinutes", slot.recoveryBufferMinutes)
                        put("isEnabled", slot.isEnabled)
                        if (slot.originPresetId != null) {
                            put("originPresetId", slot.originPresetId)
                        }
                    }
                )
            }
            return arr.toString()
        }

        fun decodeTemplateSlots(json: String, presetId: String): List<ProtectedTimeSlot> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        add(
                            ProtectedTimeSlot(
                                id = obj.optString("id", "pts_${presetId}_$i"),
                                label = obj.optString("label", "Protected Reset"),
                                startMinuteOfDay = obj.optInt("startMinuteOfDay", 720).coerceIn(0, 1439),
                                durationMinutes = obj.optInt("durationMinutes", 15).coerceIn(10, 360),
                                recurrence = runCatching {
                                    PtsRecurrence.valueOf(obj.optString("recurrence", "DAILY"))
                                }.getOrDefault(PtsRecurrence.DAILY),
                                weekdayBitmask = obj.optInt("weekdayBitmask", 0b1111111),
                                category = runCatching {
                                    PtsCategory.valueOf(obj.optString("category", "BREAK"))
                                }.getOrDefault(PtsCategory.BREAK),
                                recoveryBufferMinutes = obj.optInt("recoveryBufferMinutes", 0).coerceIn(0, 120),
                                isEnabled = obj.optBoolean("isEnabled", true),
                                dateMillis = null,
                                originPresetId = obj.optString("originPresetId", presetId).ifBlank { presetId }
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun builtInSeedPresets(nowMillis: Long = 0L): List<FlowPresetEntity> {
            val deepFlowSlots = encodeTemplateSlots(
                listOf(
                    ProtectedTimeSlot(
                        id = "pts_preset_deep_midday_reset",
                        label = "Midday Decompression",
                        startMinuteOfDay = 13 * 60,
                        durationMinutes = 15,
                        category = PtsCategory.BREAK,
                        originPresetId = BUILT_IN_DEEP_FLOW
                    )
                )
            )
            val balancedSlots = encodeTemplateSlots(
                listOf(
                    ProtectedTimeSlot(
                        id = "pts_preset_balanced_sunlight",
                        label = "Morning Sunlight Walk",
                        startMinuteOfDay = 8 * 60,
                        durationMinutes = 15,
                        category = PtsCategory.EXERCISE,
                        originPresetId = BUILT_IN_BALANCED_HEALTH
                    ),
                    ProtectedTimeSlot(
                        id = "pts_preset_balanced_lunch",
                        label = "Protected Lunch & Hydrate",
                        startMinuteOfDay = 12 * 60 + 30,
                        durationMinutes = 30,
                        category = PtsCategory.MEAL,
                        originPresetId = BUILT_IN_BALANCED_HEALTH
                    ),
                    ProtectedTimeSlot(
                        id = "pts_preset_balanced_afternoon_reset",
                        label = "Ultradian Stretch & Water",
                        startMinuteOfDay = 15 * 60 + 30,
                        durationMinutes = 10,
                        category = PtsCategory.BREAK,
                        originPresetId = BUILT_IN_BALANCED_HEALTH
                    )
                )
            )
            val rescueSlots = encodeTemplateSlots(
                listOf(
                    ProtectedTimeSlot(
                        id = "pts_preset_rescue_sigh",
                        label = "Physiological Sigh & Reset",
                        startMinuteOfDay = 11 * 60,
                        durationMinutes = 10,
                        category = PtsCategory.MINDFULNESS,
                        originPresetId = BUILT_IN_LOW_WILL_RESCUE
                    ),
                    ProtectedTimeSlot(
                        id = "pts_preset_rescue_decompression",
                        label = "Low-Friction Afternoon Pause",
                        startMinuteOfDay = 15 * 60,
                        durationMinutes = 15,
                        category = PtsCategory.BREAK,
                        originPresetId = BUILT_IN_LOW_WILL_RESCUE
                    )
                )
            )
            val sleepRepairSlots = encodeTemplateSlots(
                listOf(
                    ProtectedTimeSlot(
                        id = "pts_preset_sleep_nsdr",
                        label = "Afternoon NSDR Recovery",
                        startMinuteOfDay = 14 * 60,
                        durationMinutes = 20,
                        category = PtsCategory.MINDFULNESS,
                        originPresetId = BUILT_IN_SLEEP_REPAIR
                    ),
                    ProtectedTimeSlot(
                        id = "pts_preset_sleep_winddown",
                        label = "Evening Wind-Down",
                        startMinuteOfDay = 21 * 60 + 30,
                        durationMinutes = 30,
                        category = PtsCategory.MINDFULNESS,
                        originPresetId = BUILT_IN_SLEEP_REPAIR
                    )
                )
            )

            return listOf(
                FlowPresetEntity(
                    id = BUILT_IN_DEEP_FLOW,
                    name = "Deep Flow",
                    subtitle = "90m ultradian waves · Continuous Flow Chains · Shielded audio",
                    isBuiltIn = true,
                    soundscapeType = "BROWN_NOISE",
                    autoShieldHyperFocus = true,
                    flowChainEnabled = true,
                    woopOnEveryTask = false,
                    ultradianWaveMinutes = 90,
                    recoveryBreakMinutes = 15,
                    burnoutBufferWeight = 1.0f,
                    caffeineCutoffHoursBeforeBed = 8,
                    hydrationTargetCups = 10,
                    protectedSlotsJson = deepFlowSlots,
                    checkInOverrideMaskJson = null,
                    sortOrder = 0,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                ),
                FlowPresetEntity(
                    id = BUILT_IN_BALANCED_HEALTH,
                    name = "Balanced Health & Flow",
                    subtitle = "60m steady waves · Sunlight walk, meal & hydration anchors",
                    isBuiltIn = true,
                    soundscapeType = null,
                    autoShieldHyperFocus = false,
                    flowChainEnabled = true,
                    woopOnEveryTask = false,
                    ultradianWaveMinutes = 60,
                    recoveryBreakMinutes = 10,
                    burnoutBufferWeight = 1.15f,
                    caffeineCutoffHoursBeforeBed = 9,
                    hydrationTargetCups = 11,
                    protectedSlotsJson = balancedSlots,
                    checkInOverrideMaskJson = null,
                    sortOrder = 1,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                ),
                FlowPresetEntity(
                    id = BUILT_IN_LOW_WILL_RESCUE,
                    name = "Overwhelmed / Low-Will Rescue",
                    subtitle = "2m Doorways first · 45m gentle waves · High burnout guard",
                    isBuiltIn = true,
                    soundscapeType = "RAIN_STORM",
                    autoShieldHyperFocus = false,
                    flowChainEnabled = true,
                    woopOnEveryTask = false,
                    ultradianWaveMinutes = 45,
                    recoveryBreakMinutes = 15,
                    burnoutBufferWeight = 1.4f,
                    caffeineCutoffHoursBeforeBed = 9,
                    hydrationTargetCups = 9,
                    protectedSlotsJson = rescueSlots,
                    checkInOverrideMaskJson = null,
                    sortOrder = 2,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                ),
                FlowPresetEntity(
                    id = BUILT_IN_SLEEP_REPAIR,
                    name = "Sleep & Recovery Repair",
                    subtitle = "10h caffeine cutoff · Evening wind-down · NSDR recovery bias",
                    isBuiltIn = true,
                    soundscapeType = "BINAURAL_ALPHA",
                    autoShieldHyperFocus = false,
                    flowChainEnabled = true,
                    woopOnEveryTask = false,
                    ultradianWaveMinutes = 50,
                    recoveryBreakMinutes = 20,
                    burnoutBufferWeight = 1.5f,
                    caffeineCutoffHoursBeforeBed = 10,
                    hydrationTargetCups = 10,
                    protectedSlotsJson = sleepRepairSlots,
                    checkInOverrideMaskJson = null,
                    sortOrder = 3,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }
    }
}
