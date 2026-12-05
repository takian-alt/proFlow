package com.neuroflow.app.presentation.v2.theme

import androidx.compose.ui.graphics.Color
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class NeuroFlowThemeV2ContrastTest {

    private data class ThemeModeCase(
        val label: String,
        val darkTheme: Boolean,
        val amoledDark: Boolean,
    )

    private val allModes = listOf(
        ThemeModeCase("Light", darkTheme = false, amoledDark = false),
        ThemeModeCase("Dark", darkTheme = true, amoledDark = false),
        ThemeModeCase("AMOLED", darkTheme = true, amoledDark = true),
    )

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val cd = c.toDouble().coerceIn(0.0, 1.0)
            return if (cd <= 0.04045) cd / 12.92 else ((cd + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    private fun contrastRatio(c1: Color, c2: Color): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun resolveSourceFile(relativePathFromJava: String): File {
        val moduleRelative = File("src/main/java/$relativePathFromJava")
        val rootRelative = File("app/src/main/java/$relativePathFromJava")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    @Test
    fun allPresetsAndModesMeetWcagTextContrastOnAllSurfaces() {
        for (scheme in AppColorScheme.entries) {
            for (mode in allModes) {
                val (palette, extended) = resolveThemePalettes(
                    colorScheme = scheme,
                    darkTheme = mode.darkTheme,
                    amoledDark = mode.amoledDark,
                )

                assertEquals(
                    "Palette isDark mismatch for $scheme/${mode.label}",
                    mode.darkTheme,
                    palette.isDark,
                )
                if (mode.darkTheme && mode.amoledDark) {
                    assertEquals(
                        "AMOLED background must be pure black for $scheme",
                        Color.Black,
                        palette.background,
                    )
                } else {
                    assertNotEquals(
                        "Non-AMOLED mode must not use pure black background for $scheme/${mode.label}",
                        Color.Black,
                        palette.background,
                    )
                }

                val surfaces = listOf(
                    "background" to palette.background,
                    "surface" to palette.surface,
                    "surfaceElevated" to palette.surfaceElevated,
                )
                for ((surfaceName, surfaceColor) in surfaces) {
                    val primaryRatio = contrastRatio(palette.textPrimary, surfaceColor)
                    assertTrue(
                        "$scheme/${mode.label}: textPrimary on $surfaceName contrast $primaryRatio < 4.5",
                        primaryRatio >= 4.5,
                    )
                    val secondaryRatio = contrastRatio(palette.textSecondary, surfaceColor)
                    assertTrue(
                        "$scheme/${mode.label}: textSecondary on $surfaceName contrast $secondaryRatio < 4.5",
                        secondaryRatio >= 4.5,
                    )
                }

                val extendedPrimaryRatio = contrastRatio(extended.textPrimary, extended.surfaceElevated)
                assertTrue(
                    "$scheme/${mode.label}: extended.textPrimary on extended.surfaceElevated contrast $extendedPrimaryRatio < 4.5",
                    extendedPrimaryRatio >= 4.5,
                )
                val extendedSecondaryRatio = contrastRatio(extended.textSecondary, extended.surfaceElevated)
                assertTrue(
                    "$scheme/${mode.label}: extended.textSecondary on extended.surfaceElevated contrast $extendedSecondaryRatio < 4.5",
                    extendedSecondaryRatio >= 4.5,
                )

                if (scheme != AppColorScheme.CLASSIC || !mode.darkTheme) {
                    val onPrimaryRatio = contrastRatio(palette.onPrimary, palette.primaryIndigo)
                    assertTrue(
                        "$scheme/${mode.label}: onPrimary on primaryIndigo contrast $onPrimaryRatio < 4.5",
                        onPrimaryRatio >= 4.5,
                    )
                }
            }
        }
    }

    @Test
    fun lightModeWithAmoledDarkEnabledIgnoresAmoledAndReturnsLightPalette() {
        for (scheme in AppColorScheme.entries) {
            val lightNormal = resolveThemePalettes(scheme, darkTheme = false, amoledDark = false)
            val lightWithAmoled = resolveThemePalettes(scheme, darkTheme = false, amoledDark = true)

            assertEquals("Light + amoledDark must equal Light palette for $scheme", lightNormal, lightWithAmoled)
            assertFalse("Light + amoledDark must keep isDark = false for $scheme", lightWithAmoled.first.isDark)
            assertNotEquals("Light + amoledDark must never turn background black for $scheme", Color.Black, lightWithAmoled.first.background)

            val schemeNormal = buildMaterialColorScheme(scheme, darkTheme = false, amoledDark = false)
            val schemeWithAmoled = buildMaterialColorScheme(scheme, darkTheme = false, amoledDark = true)
            assertEquals("Light Material ColorScheme primary must ignore amoledDark for $scheme", schemeNormal.primary, schemeWithAmoled.primary)
            assertEquals("Light Material ColorScheme onPrimary must ignore amoledDark for $scheme", schemeNormal.onPrimary, schemeWithAmoled.onPrimary)
            assertEquals("Light Material ColorScheme background must ignore amoledDark for $scheme", schemeNormal.background, schemeWithAmoled.background)
            assertEquals("Light Material ColorScheme surface must ignore amoledDark for $scheme", schemeNormal.surface, schemeWithAmoled.surface)
            assertEquals("Light Material ColorScheme secondaryContainer must ignore amoledDark for $scheme", schemeNormal.secondaryContainer, schemeWithAmoled.secondaryContainer)
            assertEquals("Light Material ColorScheme tertiaryContainer must ignore amoledDark for $scheme", schemeNormal.tertiaryContainer, schemeWithAmoled.tertiaryContainer)
            assertEquals("Light Material ColorScheme must ignore amoledDark for $scheme", schemeNormal.toString(), schemeWithAmoled.toString())
        }
    }

    @Test
    fun buildMaterialColorSchemeMapsPresetPrimaryOnPrimaryAndContainersAndBypassesDynamicColor() {
        for (scheme in AppColorScheme.entries) {
            for (mode in allModes) {
                val (palette, extended) = resolveThemePalettes(scheme, mode.darkTheme, mode.amoledDark)
                val colorScheme = buildMaterialColorScheme(scheme, mode.darkTheme, mode.amoledDark)

                assertEquals("$scheme/${mode.label}: primary mismatch", palette.primaryIndigo, colorScheme.primary)
                assertEquals("$scheme/${mode.label}: onPrimary mismatch", palette.onPrimary, colorScheme.onPrimary)
                assertEquals("$scheme/${mode.label}: background mismatch", palette.background, colorScheme.background)
                assertEquals("$scheme/${mode.label}: surface mismatch", palette.surface, colorScheme.surface)
                assertEquals("$scheme/${mode.label}: secondary mismatch", palette.energyPeakMint, colorScheme.secondary)
                assertEquals("$scheme/${mode.label}: secondaryContainer mismatch", extended.energyPeakContainer, colorScheme.secondaryContainer)
                assertEquals("$scheme/${mode.label}: tertiary mismatch", palette.energyModerateAmber, colorScheme.tertiary)
                assertEquals("$scheme/${mode.label}: tertiaryContainer mismatch", extended.energyModerateContainer, colorScheme.tertiaryContainer)
                assertEquals("$scheme/${mode.label}: error mismatch", palette.energyLowCoral, colorScheme.error)
                assertEquals("$scheme/${mode.label}: errorContainer mismatch", extended.energyLowContainer, colorScheme.errorContainer)

                assertTrue(
                    "$scheme/${mode.label}: onSecondaryContainer contrast < 4.5",
                    contrastRatio(colorScheme.onSecondaryContainer, colorScheme.secondaryContainer) >= 4.5,
                )
                assertTrue(
                    "$scheme/${mode.label}: onTertiaryContainer contrast < 4.5",
                    contrastRatio(colorScheme.onTertiaryContainer, colorScheme.tertiaryContainer) >= 4.5,
                )
                assertTrue(
                    "$scheme/${mode.label}: onErrorContainer contrast < 4.5",
                    contrastRatio(colorScheme.onErrorContainer, colorScheme.errorContainer) >= 4.5,
                )
            }
        }

        val themeFile = resolveSourceFile("com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2.kt")
        assertTrue("NeuroFlowThemeV2.kt must exist", themeFile.exists())
        val content = themeFile.readText()
        assertTrue("NeuroFlowThemeV2 must retain dynamicColor parameter", content.contains("dynamicColor: Boolean = false"))
        assertTrue("NeuroFlowThemeV2 must default to AppColorScheme.NORDIC_INK", content.contains("colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK"))
        assertFalse("NeuroFlowThemeV2 must never invoke dynamicDarkColorScheme", content.contains("dynamicDarkColorScheme"))
        assertFalse("NeuroFlowThemeV2 must never invoke dynamicLightColorScheme", content.contains("dynamicLightColorScheme"))
        assertTrue("NeuroFlowThemeV2 must keep LocalIsDarkTheme compatibility comment", content.contains("LocalIsDarkTheme provides true"))
    }

    @Test
    fun onAccentColorAchievesWcagAaAcrossNordicAndEucalyptusAndPreservesClassicIndigoWhite() {
        for (scheme in listOf(AppColorScheme.NORDIC_INK, AppColorScheme.EUCALYPTUS_STONE)) {
            for (mode in allModes) {
                val (palette, _) = resolveThemePalettes(scheme, mode.darkTheme, mode.amoledDark)
                val themeDarkInk = if (palette.isDark) palette.background else palette.textPrimary
                val accents = listOf(
                    "primaryIndigo" to palette.primaryIndigo,
                    "energyPeakMint" to palette.energyPeakMint,
                    "energyModerateAmber" to palette.energyModerateAmber,
                    "energyLowCoral" to palette.energyLowCoral,
                )
                for ((accentName, accentColor) in accents) {
                    val onAccent = NeuroFlowPaletteV2.onAccentColor(accentColor)
                    val ratio = contrastRatio(onAccent, accentColor)
                    assertTrue(
                        "$scheme/${mode.label}: onAccentColor($accentName) contrast $ratio < 4.5",
                        ratio >= 4.5,
                    )

                    val onAccentTheme = resolveOnAccentColor(accentColor, themeDarkInk)
                    val themeRatio = contrastRatio(onAccentTheme, accentColor)
                    assertTrue(
                        "$scheme/${mode.label}: resolveOnAccentColor($accentName) contrast $themeRatio < 4.5",
                        themeRatio >= 4.5,
                    )
                }
            }
        }

        // CLASSIC Indigo near-tie (White 4.47:1 >= #0A0B0E 4.41:1) preserves Color.White
        assertEquals(Color.White, NeuroFlowPaletteV2.onAccentColor(Color(0xFF6366F1)))

        // Light-mode amber must select dark ink rather than white
        val nordicLightAmber = NordicLightSemanticPalette.energyModerateAmber
        val eucalyptusLightAmber = EucalyptusLightSemanticPalette.energyModerateAmber
        assertEquals(NeuroFlowThemeV2Colors.StaticObsidian, NeuroFlowPaletteV2.onAccentColor(nordicLightAmber))
        assertEquals(NeuroFlowThemeV2Colors.StaticObsidian, NeuroFlowPaletteV2.onAccentColor(eucalyptusLightAmber))
    }

    @Test
    fun washAlphasBorderFlagsAndBackwardCompatibleDefaultsMatchSpec() {
        for (scheme in listOf(AppColorScheme.NORDIC_INK, AppColorScheme.EUCALYPTUS_STONE)) {
            for (mode in allModes) {
                val (palette, _) = resolveThemePalettes(scheme, mode.darkTheme, mode.amoledDark)
                assertEquals(0.045f, palette.ambientTopAlphaDark, 0.0001f)
                assertEquals(0.03f, palette.ambientTopAlphaLight, 0.0001f)
                assertEquals(0.015f, palette.ambientMidAlphaDark, 0.0001f)
                assertEquals(0.01f, palette.ambientMidAlphaLight, 0.0001f)
                assertFalse("$scheme must disable specular borders", palette.useSpecularBorders)
            }
        }

        for (mode in allModes) {
            val (classic, _) = resolveThemePalettes(AppColorScheme.CLASSIC, mode.darkTheme, mode.amoledDark)
            assertEquals(0.16f, classic.ambientTopAlphaDark, 0.0001f)
            assertEquals(0.09f, classic.ambientTopAlphaLight, 0.0001f)
            assertEquals(0.05f, classic.ambientMidAlphaDark, 0.0001f)
            assertEquals(0.025f, classic.ambientMidAlphaLight, 0.0001f)
            assertTrue("CLASSIC must keep specular borders enabled", classic.useSpecularBorders)
        }

        // Verify backward-compatible 13-arg NeuroFlowSemanticPalette defaults match CLASSIC
        val legacyConstructed = NeuroFlowSemanticPalette(
            isDark = true,
            background = Color(0xFF0A0B0E),
            surface = Color(0xFF13151B),
            surfaceElevated = Color(0xFF1C2029),
            border = Color(0xFF2A2E3B),
            textPrimary = Color(0xFFF8FAFC),
            textSecondary = Color(0xFF94A3B8),
            textTertiary = Color(0xFF64748B),
            primaryIndigo = Color(0xFF6366F1),
            energyPeakMint = Color(0xFF10B981),
            energyModerateAmber = Color(0xFFF59E0B),
            energyLowCoral = Color(0xFFF43F5E),
            hyperFocusViolet = Color(0xFF8B5CF6),
        )
        assertEquals(Color.White, legacyConstructed.onPrimary)
        assertEquals(0.16f, legacyConstructed.ambientTopAlphaDark, 0.0001f)
        assertEquals(0.09f, legacyConstructed.ambientTopAlphaLight, 0.0001f)
        assertEquals(0.05f, legacyConstructed.ambientMidAlphaDark, 0.0001f)
        assertEquals(0.025f, legacyConstructed.ambientMidAlphaLight, 0.0001f)
        assertTrue(legacyConstructed.useSpecularBorders)
        assertEquals(Color(0xFF06B6D4), legacyConstructed.surgeAccent)
        assertEquals(Color(0xFFD97706), legacyConstructed.windDownAccent)
        assertEquals(Color(0xFFEA580C), legacyConstructed.crashAccent)
    }

    @Test
    fun phaseAccentColorCoversAllEnergyPhaseEntriesAcrossAllPresetsAndModes() {
        for (scheme in AppColorScheme.entries) {
            for (mode in allModes) {
                val (palette, extended) = resolveThemePalettes(scheme, mode.darkTheme, mode.amoledDark)
                for (phase in EnergyPhase.entries) {
                    val accent = phaseAccentColor(phase, palette, extended)
                    assertNotEquals(
                        "$scheme/${mode.label}: phaseAccentColor($phase) must not be Unspecified",
                        Color.Unspecified,
                        accent,
                    )
                    assertTrue(
                        "$scheme/${mode.label}: phaseAccentColor($phase) must be visible (alpha > 0)",
                        accent.alpha > 0f,
                    )
                }

                assertEquals(palette.surgeAccent, phaseAccentColor(EnergyPhase.SURGE, palette, extended))
                assertEquals(palette.windDownAccent, phaseAccentColor(EnergyPhase.WIND_DOWN, palette, extended))
                assertEquals(palette.crashAccent, phaseAccentColor(EnergyPhase.CRASH, palette, extended))
                assertEquals(
                    if (palette.isDark) palette.surfaceElevated else extended.energyDepleted,
                    phaseAccentColor(EnergyPhase.TROUGH, palette, extended),
                )
            }
        }

        // Static helper must also cover all phases and preserve WindDownAmber
        for (phase in EnergyPhase.entries) {
            val staticAccent = NeuroFlowPaletteV2.staticAccentForPhase(phase)
            assertNotEquals(Color.Unspecified, staticAccent)
        }
        assertEquals(NeuroFlowPaletteV2.WindDownAmber, NeuroFlowPaletteV2.staticAccentForPhase(EnergyPhase.WIND_DOWN))

        // Presets must be visually distinct
        val nordicDark = resolveThemePalettes(AppColorScheme.NORDIC_INK, darkTheme = true, amoledDark = false).first
        val eucalyptusDark = resolveThemePalettes(AppColorScheme.EUCALYPTUS_STONE, darkTheme = true, amoledDark = false).first
        val classicDark = resolveThemePalettes(AppColorScheme.CLASSIC, darkTheme = true, amoledDark = false).first
        assertEquals(3, setOf(nordicDark.primaryIndigo, eucalyptusDark.primaryIndigo, classicDark.primaryIndigo).size)
        assertEquals(3, setOf(nordicDark.surgeAccent, eucalyptusDark.surgeAccent, classicDark.surgeAccent).size)
    }

    @Test
    fun componentsFileContainsNoHardcodedHexLiterals() {
        val componentsFile = resolveSourceFile("com/neuroflow/app/presentation/v2/theme/NeuroFlowComponentsV2.kt")
        assertTrue("NeuroFlowComponentsV2.kt must exist", componentsFile.exists())
        assertFalse(
            "NeuroFlowComponentsV2.kt must not contain hardcoded Color(0x literals",
            componentsFile.readText().contains("Color(0x"),
        )
    }
}
