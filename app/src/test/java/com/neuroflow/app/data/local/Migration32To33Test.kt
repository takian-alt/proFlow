package com.neuroflow.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Migration32To33Test {

    @Test
    fun `built-in presets seed 4 rhythms with null checkInOverrideMaskJson and round-trip protected slots`() {
        val presets = FlowPresetEntity.builtInSeedPresets()
        assertEquals(4, presets.size)
        assertEquals(FlowPresetEntity.BUILT_IN_IDS, presets.map { it.id }.toSet())

        presets.forEach { preset ->
            assertTrue("${preset.id} must be built-in", preset.isBuiltIn)
            assertNull(
                "Built-in preset ${preset.id} must keep checkInOverrideMaskJson == null",
                preset.checkInOverrideMaskJson
            )
            val decoded = FlowPresetEntity.decodeTemplateSlots(preset.protectedSlotsJson, preset.id)
            assertTrue("Built-in preset ${preset.id} should define template protected slots", decoded.isNotEmpty())
            assertTrue(
                "Decoded template slots must be stamped with originPresetId=${preset.id}",
                decoded.all { it.originPresetId == preset.id }
            )
            val reEncoded = FlowPresetEntity.encodeTemplateSlots(decoded)
            val reDecoded = FlowPresetEntity.decodeTemplateSlots(reEncoded, preset.id)
            assertEquals(decoded, reDecoded)
        }
    }

    @Test
    fun `MIGRATION_32_33 creates flow_presets table and upgrades protected_slots non-destructively`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        assertEquals(32, MIGRATION_32_33.startVersion)
        assertEquals(33, MIGRATION_32_33.endVersion)

        MIGRATION_32_33.migrate(db)

        verify {
            db.execSQL(match { sql ->
                sql.contains("CREATE TABLE IF NOT EXISTS `flow_presets`")
            })
        }
        verify {
            db.execSQL(match { sql ->
                sql.contains("ALTER TABLE `protected_slots` ADD COLUMN `originPresetId`")
            })
        }
        verify {
            db.execSQL(match { sql ->
                sql.contains("ALTER TABLE `protected_slots` ADD COLUMN `dateMillis`")
            })
        }
        verify(atLeast = 4) {
            db.execSQL(
                match { sql ->
                    sql.contains("INSERT OR IGNORE INTO `flow_presets`")
                },
                any()
            )
        }
    }
}
