package com.neuroflow.app.feature.hyperfocus.surface

import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperFocusBlockPolicyTest {

    private val sampleApps = listOf(
        "com.instagram.android" to "Instagram",
        "com.google.android.youtube" to "YouTube",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.android.chrome" to "Chrome",
        "com.supercell.clashroyale" to "Clash Royale",
        "com.google.android.deskclock" to "Clock",
        "com.google.android.dialer" to "Phone",
        "com.google.android.calendar" to "Calendar",
        "com.google.android.calculator" to "Calculator",
        "com.notion.id" to "Notion"
    )

    @Test
    fun unifiedAllowedPackages_mergesLegacyEssentialAndAllowedSets() {
        val prefs = HyperFocusPreferences(
            essentialPackages = setOf("com.google.android.deskclock", "com.google.android.dialer"),
            allowedPackages = setOf("com.google.android.calendar", "com.notion.id")
        )

        val unified = HyperFocusBlockPolicy.unifiedAllowedPackages(prefs)

        assertEquals(
            setOf(
                "com.google.android.deskclock",
                "com.google.android.dialer",
                "com.google.android.calendar",
                "com.notion.id"
            ),
            unified
        )
    }

    @Test
    fun applyPreset_blockDistractions_blocksSocialVideoBrowserGamesAndKeepsUtilities() {
        val allowed = HyperFocusBlockPolicy.applyPreset(
            HyperFocusAppPreset.BLOCK_DISTRACTIONS,
            sampleApps
        )

        assertFalse(allowed.contains("com.instagram.android"))
        assertFalse(allowed.contains("com.google.android.youtube"))
        assertFalse(allowed.contains("com.zhiliaoapp.musically"))
        assertFalse(allowed.contains("com.android.chrome"))
        assertFalse(allowed.contains("com.supercell.clashroyale"))

        assertTrue(allowed.contains("com.google.android.deskclock"))
        assertTrue(allowed.contains("com.google.android.dialer"))
        assertTrue(allowed.contains("com.google.android.calendar"))
        assertTrue(allowed.contains("com.google.android.calculator"))
        assertTrue(allowed.contains("com.notion.id"))
    }

    @Test
    fun applyPreset_strictUtilities_keepsOnlyCoreUtilities() {
        val allowed = HyperFocusBlockPolicy.applyPreset(
            HyperFocusAppPreset.STRICT_UTILITIES,
            sampleApps
        )

        assertEquals(
            setOf(
                "com.google.android.deskclock",
                "com.google.android.dialer",
                "com.google.android.calendar",
                "com.google.android.calculator"
            ),
            allowed
        )
    }

    @Test
    fun applyPreset_allowAll_unblocksEveryEditableApp() {
        val allowed = HyperFocusBlockPolicy.applyPreset(
            HyperFocusAppPreset.ALLOW_ALL,
            sampleApps
        )
        val editablePackages = sampleApps.map { it.first }.toSet()

        assertEquals(editablePackages, allowed)
        assertEquals(0, HyperFocusBlockPolicy.countBlocked(editablePackages, allowed))
    }

    @Test
    fun toggleBlocked_addsAndRemovesCleanly() {
        val initialAllowed = setOf("com.google.android.deskclock", "com.android.chrome")

        val afterBlocking = HyperFocusBlockPolicy.toggleBlocked(
            currentAllowed = initialAllowed,
            packageName = "com.android.chrome",
            blocked = true
        )
        assertEquals(setOf("com.google.android.deskclock"), afterBlocking)

        val afterAllowing = HyperFocusBlockPolicy.toggleBlocked(
            currentAllowed = afterBlocking,
            packageName = "com.android.chrome",
            blocked = false
        )
        assertEquals(initialAllowed, afterAllowing)
    }

    @Test
    fun resolveFocusShieldMinutes_roundsUpRemainingSecondsAndClampsBounds() {
        assertEquals(25, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 1499L, fallbackMinutes = 25))
        assertEquals(5, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 300L, fallbackMinutes = 25))
        assertEquals(5, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 40L, fallbackMinutes = 25))
        assertEquals(45, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 0L, fallbackMinutes = 45))
        assertEquals(180, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 15000L, fallbackMinutes = 90))
        assertEquals(5, HyperFocusBlockPolicy.resolveFocusShieldMinutes(remainingSeconds = 0L, fallbackMinutes = 2))
    }
}
