package com.neuroflow.app.presentation.common

import androidx.compose.ui.graphics.Color
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.presentation.notes.NoteColors
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.resolveThemePalettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class NoteColorsAndLegacyAuditTest {

    private val expectedNoteColorIds = listOf(
        "DEFAULT",
        "BUTTER",
        "PEACH",
        "CORAL",
        "MINT",
        "TEAL",
        "SKY",
        "LAVENDER",
        "ROSE",
    )

    private val legacyFilesZeroHex = listOf(
        "com/neuroflow/app/presentation/common/TimeUtils.kt",
        "com/neuroflow/app/presentation/common/WeeklyPlanUtils.kt",
        "com/neuroflow/app/presentation/common/FrogConfetti.kt",
        "com/neuroflow/app/presentation/analytics/AnalyticsScreen.kt",
        "com/neuroflow/app/presentation/history/HistoryScreen.kt",
        "com/neuroflow/app/presentation/settings/MEQQuizScreen.kt",
        "com/neuroflow/app/presentation/settings/PriorityWeightsScreen.kt",
        "com/neuroflow/app/presentation/settings/SleepLogsScreen.kt",
        "com/neuroflow/app/presentation/settings/SettingsEnergyAndFocusSubPages.kt",
        "com/neuroflow/app/presentation/schedule/WeeklyScheduleScreen.kt",
        "com/neuroflow/app/presentation/onboarding/OnboardingScreen.kt",
        "com/neuroflow/app/presentation/onboarding/AppGuideScreen.kt",
        "com/neuroflow/app/presentation/common/theme/Theme.kt",
    )

    private fun resolveSourceRoot(): File {
        val moduleRelative = File("src/main/java")
        val rootRelative = File("app/src/main/java")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    private fun resolveSourceFile(relativePathFromJava: String): File =
        File(resolveSourceRoot(), relativePathFromJava)

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val cd = c.toDouble().coerceIn(0.0, 1.0)
            return if (cd <= 0.03928) cd / 12.92 else ((cd + 0.055) / 1.055).pow(2.4)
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

    @Test
    fun noteColorsDarkAndAmoledMeetLuminanceAndContrastAcrossAllPresets() {
        assertEquals(expectedNoteColorIds, NoteColors.items.map { it.id })

        val darkAndAmoledModes = listOf(
            "Dark" to false,
            "AMOLED" to true,
        )

        for (item in NoteColors.items) {
            val darkColor = NoteColors.getColor(item.id, isDark = true)
            assertEquals(item.darkColor, darkColor)

            val darkLum = relativeLuminance(darkColor)
            assertTrue(
                "Dark note swatch ${item.id} luminance $darkLum must be <= 0.05",
                darkLum <= 0.05,
            )

            val staticPrimaryRatio = contrastRatio(NeuroFlowThemeV2Colors.StaticTextPrimary, darkColor)
            assertTrue(
                "StaticTextPrimary vs ${item.id} dark contrast $staticPrimaryRatio < 7.0",
                staticPrimaryRatio >= 7.0,
            )
            val staticSecondaryRatio = contrastRatio(NeuroFlowThemeV2Colors.StaticTextSecondary, darkColor)
            assertTrue(
                "StaticTextSecondary vs ${item.id} dark contrast $staticSecondaryRatio < 4.5",
                staticSecondaryRatio >= 4.5,
            )

            for (scheme in AppColorScheme.entries) {
                for ((modeLabel, amoledDark) in darkAndAmoledModes) {
                    val (palette, _) = resolveThemePalettes(
                        colorScheme = scheme,
                        darkTheme = true,
                        amoledDark = amoledDark,
                    )
                    val primaryRatio = contrastRatio(palette.textPrimary, darkColor)
                    assertTrue(
                        "$scheme/$modeLabel textPrimary vs ${item.id} dark contrast $primaryRatio < 7.0",
                        primaryRatio >= 7.0,
                    )
                    val secondaryRatio = contrastRatio(palette.textSecondary, darkColor)
                    assertTrue(
                        "$scheme/$modeLabel textSecondary vs ${item.id} dark contrast $secondaryRatio < 4.5",
                        secondaryRatio >= 4.5,
                    )
                }
            }
        }
    }

    @Test
    fun noteColorsLightMeetLuminanceGlareAndContrastAcrossAllPresets() {
        for (item in NoteColors.items) {
            val lightColor = NoteColors.getColor(item.id, isDark = false)
            assertEquals(item.lightColor, lightColor)

            val lightLum = relativeLuminance(lightColor)
            assertTrue(
                "Light note swatch ${item.id} luminance $lightLum must be > 0.50",
                lightLum > 0.50,
            )

            // Preserve Milestone1ParityAdversarialTest anti-case invariant
            val staticDarkTextGlareRatio = contrastRatio(NeuroFlowThemeV2Colors.StaticTextPrimary, lightColor)
            assertTrue(
                "StaticTextPrimary vs ${item.id} light glare ratio $staticDarkTextGlareRatio must stay < 2.0",
                staticDarkTextGlareRatio < 2.0,
            )

            for (scheme in AppColorScheme.entries) {
                val (lightPalette, _) = resolveThemePalettes(
                    colorScheme = scheme,
                    darkTheme = false,
                    amoledDark = false,
                )
                val primaryRatio = contrastRatio(lightPalette.textPrimary, lightColor)
                assertTrue(
                    "$scheme/Light textPrimary vs ${item.id} light contrast $primaryRatio < 7.0",
                    primaryRatio >= 7.0,
                )
                val secondaryRatio = contrastRatio(lightPalette.textSecondary, lightColor)
                assertTrue(
                    "$scheme/Light textSecondary vs ${item.id} light contrast $secondaryRatio < 4.5",
                    secondaryRatio >= 4.5,
                )
            }
        }
    }

    @Test
    fun presentationContainsZeroNeuroFlowColorsUsagesOutsideDeprecatedDefinition() {
        val presentationDir = resolveSourceFile("com/neuroflow/app/presentation")
        assertTrue("presentation directory must exist", presentationDir.exists())

        val wordPattern = Regex("""\bNeuroFlowColors\b""")
        val violations = mutableListOf<String>()

        presentationDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val normalizedPath = file.invariantSeparatorsPath
                if (normalizedPath.endsWith("presentation/common/theme/Color.kt")) {
                    return@forEach
                }
                file.readLines().forEachIndexed { idx, line ->
                    if (wordPattern.containsMatchIn(line)) {
                        violations += "${file.relativeTo(resolveSourceRoot())}:${idx + 1}: ${line.trim()}"
                    }
                }
            }

        assertTrue(
            "Found leftover NeuroFlowColors references in presentation/:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun migratedLegacyFilesContainZeroRawHexColorLiteralsAndZeroHardcodedWhiteBlack() {
        val rawHexPattern = Regex("""Color\s*\(\s*0x""")
        val hardcodedNeutralPattern = Regex("""\bColor\.(White|Black|Gray)\b""")
        val violations = mutableListOf<String>()

        for (relativePath in legacyFilesZeroHex) {
            val file = resolveSourceFile(relativePath)
            assertTrue("Missing migrated file: $relativePath", file.exists())
            file.readLines().forEachIndexed { idx, line ->
                if (rawHexPattern.containsMatchIn(line) || hardcodedNeutralPattern.containsMatchIn(line)) {
                    violations += "$relativePath:${idx + 1}: ${line.trim()}"
                }
            }
        }

        // ProtectedSlotBottomSheet.kt retains only @Deprecated getPtsCategoryColor(...) for ProtectedTimeSlotTest parity;
        // everything outside that deprecated function must have zero raw hex or hardcoded Color.White/Black/Gray.
        val protectedSheetPath = "com/neuroflow/app/presentation/schedule/ProtectedSlotBottomSheet.kt"
        val protectedSheetFile = resolveSourceFile(protectedSheetPath)
        assertTrue("Missing $protectedSheetPath", protectedSheetFile.exists())
        val protectedSheetLines = protectedSheetFile.readLines()
        var insideDeprecatedPtsFn = false
        var braceDepth = 0
        protectedSheetLines.forEachIndexed { idx, line ->
            if (line.contains("fun getPtsCategoryColor(")) {
                insideDeprecatedPtsFn = true
                braceDepth = 0
            }
            if (insideDeprecatedPtsFn) {
                braceDepth += line.count { it == '{' }
                braceDepth -= line.count { it == '}' }
                if (braceDepth <= 0 && line.contains('}')) {
                    insideDeprecatedPtsFn = false
                }
                return@forEachIndexed
            }
            if (rawHexPattern.containsMatchIn(line) || hardcodedNeutralPattern.containsMatchIn(line)) {
                violations += "$protectedSheetPath:${idx + 1}: ${line.trim()}"
            }
        }

        assertTrue(
            "Found raw Color(0x...) or Color.White/Black/Gray in migrated files:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun migratedUtilitiesAndDeprecatedThemeBridgeUseActiveThemeTokens() {
        val timeUtils = resolveSourceFile("com/neuroflow/app/presentation/common/TimeUtils.kt").readText()
        assertTrue(timeUtils.contains("NeuroFlowPaletteV2.SurfaceElevated"))
        assertTrue(timeUtils.contains("NeuroFlowThemeV2Colors.SlateBorder"))
        assertTrue(timeUtils.contains("NeuroFlowThemeV2Colors.TextPrimary"))

        val weeklyPlanUtils = resolveSourceFile("com/neuroflow/app/presentation/common/WeeklyPlanUtils.kt").readText()
        assertTrue(weeklyPlanUtils.contains("LocalNeuroFlowColors.current"))
        assertTrue(weeklyPlanUtils.contains("colors.energyLowContainer"))
        assertTrue(weeklyPlanUtils.contains("colors.energyPeakContainer"))
        assertTrue(weeklyPlanUtils.contains("colors.energyModerateContainer"))
        assertTrue(weeklyPlanUtils.contains("colors.surfaceElevated"))

        val frogConfetti = resolveSourceFile("com/neuroflow/app/presentation/common/FrogConfetti.kt").readText()
        assertTrue(frogConfetti.contains("NeuroFlowThemeV2Colors.BioMint"))
        assertTrue(frogConfetti.contains("NeuroFlowThemeV2Colors.SolarAmber"))
        assertTrue(frogConfetti.contains("NeuroFlowThemeV2Colors.ElectricIndigo"))
        assertTrue(frogConfetti.contains("NeuroFlowThemeV2Colors.DeepViolet"))
        assertTrue(frogConfetti.contains("NeuroFlowThemeV2Colors.PulseCoral"))
        val paletteIndex = frogConfetti.indexOf("val paletteColors")
        val rememberIndex = frogConfetti.indexOf("remember(paletteColors)")
        assertTrue(
            "FrogConfetti must resolve NeuroFlowThemeV2Colors in composable scope before remember(...)",
            paletteIndex in 0 until rememberIndex,
        )

        val protectedSheet = resolveSourceFile("com/neuroflow/app/presentation/schedule/ProtectedSlotBottomSheet.kt").readText()
        assertTrue(protectedSheet.contains("@Deprecated"))
        assertTrue(protectedSheet.contains("fun resolvePtsCategoryColor(category: PtsCategory): Color"))
        assertTrue(protectedSheet.contains("resolvePtsCategoryColor(slot.category)"))

        val weeklySchedule = resolveSourceFile("com/neuroflow/app/presentation/schedule/WeeklyScheduleScreen.kt").readText()
        assertTrue(weeklySchedule.contains("resolvePtsCategoryColor(slot.category)"))
        assertTrue(weeklySchedule.contains("NeuroFlowPaletteV2.onAccentColorForTheme(categoryColor)"))

        val colorKt = resolveSourceFile("com/neuroflow/app/presentation/common/theme/Color.kt").readText()
        assertTrue(colorKt.contains("@Deprecated"))

        val themeKt = resolveSourceFile("com/neuroflow/app/presentation/common/theme/Theme.kt").readText()
        assertTrue(themeKt.contains("@Deprecated"))
        assertTrue(themeKt.contains("val LocalIsDarkTheme"))
        assertTrue(themeKt.contains("NeuroFlowThemeV2("))
        assertFalse(themeKt.contains("dynamicDarkColorScheme"))
        assertFalse(themeKt.contains("dynamicLightColorScheme"))
    }
}
