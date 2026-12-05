package com.neuroflow.app.presentation.settings

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.presentation.v2.theme.resolveThemePalettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppearanceSettingsLogicTest {

    private fun resolveSourceFile(relativePathFromJava: String): File {
        val moduleRelative = File("src/main/java/$relativePathFromJava")
        val rootRelative = File("app/src/main/java/$relativePathFromJava")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    @Test
    fun formatAppearanceSubtitleIncludesPresetThemeAmoledAndIdentity() {
        val defaultNordic = formatAppearanceSubtitle(
            UserPreferences(
                colorScheme = AppColorScheme.NORDIC_INK,
                theme = AppTheme.SYSTEM,
                amoledDarkEnabled = false,
            )
        )
        assertEquals("Nordic Ink · System theme", defaultNordic)

        val eucalyptusAmoledWithIdentity = formatAppearanceSubtitle(
            UserPreferences(
                colorScheme = AppColorScheme.EUCALYPTUS_STONE,
                theme = AppTheme.DARK,
                amoledDarkEnabled = true,
                identityLabel = "Builder",
            )
        )
        assertEquals("Eucalyptus & Stone · Dark theme · AMOLED · Builder", eucalyptusAmoledWithIdentity)

        val classicLightBlankIdentity = formatAppearanceSubtitle(
            UserPreferences(
                colorScheme = AppColorScheme.CLASSIC,
                theme = AppTheme.LIGHT,
                amoledDarkEnabled = false,
                identityLabel = "   ",
            )
        )
        assertEquals("Classic · Light theme", classicLightBlankIdentity)
    }

    @Test
    fun resolveThemePalettesSuppliesDistinctFourSwatchSetsPerColorScheme() {
        val modeCases = listOf(
            false to false, // Light
            true to false,  // Dark
            true to true,   // AMOLED
        )

        for ((darkTheme, amoledDark) in modeCases) {
            val swatchSets = AppColorScheme.entries.map { scheme ->
                val (palette, _) = resolveThemePalettes(
                    colorScheme = scheme,
                    darkTheme = darkTheme,
                    amoledDark = amoledDark,
                )
                val swatches = listOf(
                    palette.background,
                    palette.surface,
                    palette.primaryIndigo,
                    palette.energyPeakMint,
                )
                assertEquals(
                    "4-swatch preview for $scheme (dark=$darkTheme, amoled=$amoledDark) must contain 4 distinct colors",
                    4,
                    swatches.toSet().size,
                )
                swatches
            }

            assertEquals(
                "All ${AppColorScheme.entries.size} presets must have distinct 4-swatch preview sets (dark=$darkTheme, amoled=$amoledDark)",
                AppColorScheme.entries.size,
                swatchSets.toSet().size,
            )

            val primarySwatches = swatchSets.map { it[2] }.toSet()
            assertEquals(
                "Primary accent swatches must be distinct across all presets (dark=$darkTheme, amoled=$amoledDark)",
                AppColorScheme.entries.size,
                primarySwatches.size,
            )
        }
    }

    @Test
    fun entryPointsAndSettingsSourcesWireColorSchemeWithoutLegacyTokens() {
        val mainActivity = resolveSourceFile("com/neuroflow/app/MainActivity.kt").readText()
        assertTrue(
            "MainActivity must track colorScheme in distinctUntilChanged",
            mainActivity.contains("old.colorScheme == new.colorScheme"),
        )
        assertTrue(
            "MainActivity must pass colorScheme into NeuroFlowThemeV2 and NeuroFlowAppV2",
            mainActivity.contains("colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK"),
        )

        val appV2 = resolveSourceFile("com/neuroflow/app/presentation/v2/navigation/NeuroFlowAppV2.kt").readText()
        assertTrue(
            "NeuroFlowAppV2 must accept colorScheme with NORDIC_INK default",
            appV2.contains("colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK"),
        )
        assertTrue(
            "NeuroFlowAppV2 must resolve ToolsSheet Surge accent via phaseAccentColor(EnergyPhase.SURGE)",
            appV2.contains("phaseAccentColor(EnergyPhase.SURGE)"),
        )
        assertFalse("NeuroFlowAppV2 must not contain hardcoded Color(0x literals", appV2.contains("Color(0x"))

        val settingsScreen = resolveSourceFile("com/neuroflow/app/presentation/settings/SettingsScreen.kt").readText()
        assertFalse("SettingsScreen must not reference NeuroFlowColors", settingsScreen.contains("NeuroFlowColors"))
        assertTrue(
            "SettingsScreen must pass onSetColorScheme into SettingsAppearanceAndIdentitySubPage",
            settingsScreen.contains("onSetColorScheme = { viewModel.setColorScheme(it) }"),
        )

        val subPages = resolveSourceFile("com/neuroflow/app/presentation/settings/SettingsSystemSubPages.kt").readText()
        assertFalse("SettingsSystemSubPages must not reference NeuroFlowColors", subPages.contains("NeuroFlowColors"))
        assertFalse("SettingsSystemSubPages must not contain hardcoded Color(0x literals", subPages.contains("Color(0x"))
        assertFalse("SettingsSystemSubPages must not render a Material You toggle", subPages.contains("Material You", ignoreCase = true))
        assertTrue(
            "SettingsSystemSubPages must tag each preset card for UI verification",
            subPages.contains("testTag(\"color_scheme_\${scheme.name}\")"),
        )
        assertTrue(
            "SettingsSystemSubPages must resolve live swatches via resolveThemePalettes",
            subPages.contains("resolveThemePalettes("),
        )
    }
}
