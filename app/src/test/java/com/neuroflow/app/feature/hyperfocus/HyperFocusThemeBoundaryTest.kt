package com.neuroflow.app.feature.hyperfocus

import androidx.compose.ui.graphics.Color
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.presentation.v2.theme.resolveOnAccentColor
import com.neuroflow.app.presentation.v2.theme.resolveThemePalettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class HyperFocusThemeBoundaryTest {

    private fun resolveSourceFile(relativePathFromJava: String): File {
        val moduleRelative = File("src/main/java/$relativePathFromJava")
        val rootRelative = File("app/src/main/java/$relativePathFromJava")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    private fun resolveHyperFocusRootDir(): File {
        val moduleRelative = File("src/main/java/com/neuroflow/app/feature/hyperfocus")
        val rootRelative = File("app/src/main/java/com/neuroflow/app/feature/hyperfocus")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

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

    @Test
    fun hostDarkThemeResolutionFollowsAppThemeAndSystemPreference() {
        assertTrue(resolveHyperFocusHostDarkTheme(AppTheme.DARK, systemIsDark = false))
        assertTrue(resolveHyperFocusHostDarkTheme(AppTheme.DARK, systemIsDark = true))
        assertFalse(resolveHyperFocusHostDarkTheme(AppTheme.LIGHT, systemIsDark = false))
        assertFalse(resolveHyperFocusHostDarkTheme(AppTheme.LIGHT, systemIsDark = true))
        assertFalse(resolveHyperFocusHostDarkTheme(AppTheme.SYSTEM, systemIsDark = false))
        assertTrue(resolveHyperFocusHostDarkTheme(AppTheme.SYSTEM, systemIsDark = true))
        assertFalse(resolveHyperFocusHostDarkTheme(null, systemIsDark = false))
        assertTrue(resolveHyperFocusHostDarkTheme(null, systemIsDark = true))
    }

    @Test
    fun interceptorAndHomeBoundariesPreserveDarkContrastAcrossAllPresets() {
        for (scheme in AppColorScheme.entries) {
            for (amoled in listOf(false, true)) {
                // Full-screen interceptors always pass darkTheme = true even when host is Light
                val (interceptorPalette, interceptorExtended) = resolveThemePalettes(
                    colorScheme = scheme,
                    darkTheme = true,
                    amoledDark = amoled,
                )
                assertTrue("$scheme/amoled=$amoled interceptor must stay dark", interceptorPalette.isDark)

                // Text readability on Obsidian and SurfaceCard
                assertTrue(
                    "$scheme/amoled=$amoled textPrimary on Obsidian < 4.5",
                    contrastRatio(interceptorPalette.textPrimary, interceptorPalette.background) >= 4.5,
                )
                assertTrue(
                    "$scheme/amoled=$amoled textSecondary on Obsidian < 4.5",
                    contrastRatio(interceptorPalette.textSecondary, interceptorPalette.background) >= 4.5,
                )
                assertTrue(
                    "$scheme/amoled=$amoled textPrimary on SurfaceCard < 4.5",
                    contrastRatio(interceptorPalette.textPrimary, interceptorPalette.surface) >= 4.5,
                )
                assertTrue(
                    "$scheme/amoled=$amoled textSecondary on SurfaceCard < 4.5",
                    contrastRatio(interceptorPalette.textSecondary, interceptorPalette.surface) >= 4.5,
                )

                // Semantic badges and emergency control contrast
                assertTrue(
                    "$scheme/amoled=$amoled SolarAmber on WarmAmberContainer < 4.5",
                    contrastRatio(interceptorExtended.energyModerate, interceptorExtended.energyModerateContainer) >= 4.5,
                )
                assertTrue(
                    "$scheme/amoled=$amoled BioMint on SageGreenContainer < 4.5",
                    contrastRatio(interceptorExtended.energyPeak, interceptorExtended.energyPeakContainer) >= 4.5,
                )
                assertTrue(
                    "$scheme/amoled=$amoled RoseCoral on RoseCoralContainer < 4.5",
                    contrastRatio(interceptorExtended.energyLow, interceptorExtended.energyLowContainer) >= 4.5,
                )

                val onCoral = resolveOnAccentColor(interceptorPalette.energyLowCoral, interceptorPalette.background)
                assertTrue(
                    "$scheme/amoled=$amoled onAccent(RoseCoral) < 4.5",
                    contrastRatio(onCoral, interceptorPalette.energyLowCoral) >= 4.5,
                )
                val onMint = resolveOnAccentColor(interceptorPalette.energyPeakMint, interceptorPalette.background)
                assertTrue(
                    "$scheme/amoled=$amoled onAccent(BioMint) < 4.5",
                    contrastRatio(onMint, interceptorPalette.energyPeakMint) >= 4.5,
                )
            }

            // HyperFocusHomeActivity always wraps with darkTheme = true, amoledDark = true
            val (homePalette, _) = resolveThemePalettes(
                colorScheme = scheme,
                darkTheme = true,
                amoledDark = true,
            )
            assertTrue(homePalette.isDark)
            assertEquals(Color.Black, homePalette.background)

            // Setup/sheet-hosted screens adapt cleanly when host AppTheme.LIGHT is active
            val (lightPalette, _) = resolveThemePalettes(
                colorScheme = scheme,
                darkTheme = false,
                amoledDark = true,
            )
            assertFalse("$scheme Light setup screens must ignore amoledDark", lightPalette.isDark)
            assertTrue(
                "$scheme Light textPrimary on Obsidian < 4.5",
                contrastRatio(lightPalette.textPrimary, lightPalette.background) >= 4.5,
            )
            assertTrue(
                "$scheme Light textSecondary on Obsidian < 4.5",
                contrastRatio(lightPalette.textSecondary, lightPalette.background) >= 4.5,
            )
            assertTrue(
                "$scheme Light ElectricIndigo on Obsidian < 4.5",
                contrastRatio(lightPalette.primaryIndigo, lightPalette.background) >= 4.5,
            )
            assertTrue(
                "$scheme Light OnPrimary on ElectricIndigo < 4.5",
                contrastRatio(lightPalette.onPrimary, lightPalette.primaryIndigo) >= 4.5,
            )
        }
    }

    @Test
    fun hyperFocusActivityWrapsInterceptorAndHostScreensWithCorrectThemeBoundaries() {
        val activityFile = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/HyperFocusActivity.kt")
        assertTrue("HyperFocusActivity.kt must exist", activityFile.exists())
        val content = activityFile.readText()

        assertTrue(
            "HyperFocusActivity must inject UserPreferencesDataStore",
            content.contains("@Inject lateinit var preferencesDataStore: UserPreferencesDataStore"),
        )
        assertTrue(
            "HyperFocusActivity must observe theme, amoledDarkEnabled, and colorScheme",
            content.contains("old.theme == new.theme") &&
                content.contains("old.amoledDarkEnabled == new.amoledDarkEnabled") &&
                content.contains("old.colorScheme == new.colorScheme"),
        )

        val darkWrappedCall = Regex(
            """composable\(DESTINATION_OVERLAY\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*true,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?BlockingOverlayScreen""",
        )
        assertTrue("DESTINATION_OVERLAY must wrap BlockingOverlayScreen in dark-only NeuroFlowThemeV2", darkWrappedCall.containsMatchIn(content))

        val gateWrappedCall = Regex(
            """composable\(DESTINATION_GATE\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*true,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?GateTaskScreen""",
        )
        assertTrue("DESTINATION_GATE must wrap GateTaskScreen in dark-only NeuroFlowThemeV2", gateWrappedCall.containsMatchIn(content))

        val gatewayWrappedCall = Regex(
            """composable\(DESTINATION_GATEWAY\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*true,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?GatewayScreen""",
        )
        assertTrue("DESTINATION_GATEWAY must wrap GatewayScreen in dark-only NeuroFlowThemeV2", gatewayWrappedCall.containsMatchIn(content))

        val setupWrappedCall = Regex(
            """composable\(DESTINATION_SETUP\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*isDark,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?AllowlistSettingsScreen""",
        )
        assertTrue("DESTINATION_SETUP must wrap AllowlistSettingsScreen in host-adaptive NeuroFlowThemeV2", setupWrappedCall.containsMatchIn(content))

        val rewardsWrappedCall = Regex(
            """composable\(DESTINATION_REWARDS\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*isDark,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?RewardsScreen""",
        )
        assertTrue("DESTINATION_REWARDS must wrap RewardsScreen in host-adaptive NeuroFlowThemeV2", rewardsWrappedCall.containsMatchIn(content))

        val planningWrappedCall = Regex(
            """composable\(DESTINATION_PLANNING\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*isDark,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?PlanningPromptScreen""",
        )
        assertTrue("DESTINATION_PLANNING must wrap PlanningPromptScreen in host-adaptive NeuroFlowThemeV2", planningWrappedCall.containsMatchIn(content))

        val sheetWrappedCall = Regex(
            """if\s*\(showActivationSheet\)[\s\S]*?NeuroFlowThemeV2\(darkTheme\s*=\s*isDark,\s*amoledDark\s*=\s*amoledDark,\s*colorScheme\s*=\s*colorScheme\)[\s\S]*?HyperFocusActivationSheet""",
        )
        assertTrue("HyperFocusActivationSheet must be wrapped in host-adaptive NeuroFlowThemeV2", sheetWrappedCall.containsMatchIn(content))

        // ViewModel constructor signatures must stay untouched
        val hfVm = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/HyperFocusViewModel.kt").readText()
        val homeVm = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/home/HyperFocusHomeViewModel.kt").readText()
        assertFalse("HyperFocusViewModel must not inject UserPreferencesDataStore", hfVm.contains("UserPreferencesDataStore"))
        assertFalse("HyperFocusHomeViewModel must not inject UserPreferencesDataStore", homeVm.contains("UserPreferencesDataStore"))
    }

    @Test
    fun hyperFocusHomeActivityWrapsSetContentAndPreservesFocusShieldBackground() {
        val homeActivityFile = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/home/HyperFocusHomeActivity.kt")
        assertTrue("HyperFocusHomeActivity.kt must exist", homeActivityFile.exists())
        val activityContent = homeActivityFile.readText()

        assertTrue(
            "HyperFocusHomeActivity must inject UserPreferencesDataStore",
            activityContent.contains("@Inject lateinit var preferencesDataStore: UserPreferencesDataStore"),
        )
        assertTrue(
            "HyperFocusHomeActivity must observe theme, amoledDarkEnabled, and colorScheme",
            activityContent.contains("old.theme == new.theme") &&
                activityContent.contains("old.amoledDarkEnabled == new.amoledDarkEnabled") &&
                activityContent.contains("old.colorScheme == new.colorScheme"),
        )
        assertTrue(
            "HyperFocusHomeActivity must wrap content in NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = colorScheme)",
            activityContent.contains("NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = colorScheme)"),
        )

        val homeScreenFile = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/home/HyperFocusHomeScreen.kt")
        assertTrue("HyperFocusHomeScreen.kt must exist", homeScreenFile.exists())
        val screenContent = homeScreenFile.readText()
        assertTrue(
            "HyperFocusHomeScreen must preserve intentional Color(0xFF050505) focus-shield background",
            screenContent.contains("Color(0xFF050505)"),
        )
    }

    @Test
    fun fullScreenHyperFocusScreensUseObsidianRootSurfaceAndContainZeroLegacyHexLiterals() {
        val rootSurfaceFiles = listOf(
            "com/neuroflow/app/feature/hyperfocus/gate/GateTaskScreen.kt",
            "com/neuroflow/app/feature/hyperfocus/gate/GatewayScreen.kt",
            "com/neuroflow/app/feature/hyperfocus/home/EndSessionGateScreen.kt",
            "com/neuroflow/app/feature/hyperfocus/screens/BlockingOverlayScreen.kt",
            "com/neuroflow/app/feature/hyperfocus/screens/HomeRoleSetupScreen.kt",
            "com/neuroflow/app/feature/hyperfocus/screens/PermissionSetupScreen.kt",
        )
        val obsidianSurfaceRegex = Regex("""Surface\s*\([\s\S]*?fillMaxSize\(\)[\s\S]*?color\s*=\s*NeuroFlowThemeV2Colors\.Obsidian""")
        for (path in rootSurfaceFiles) {
            val file = resolveSourceFile(path)
            assertTrue("$path must exist", file.exists())
            assertTrue(
                "$path must wrap root in Surface(..., color = NeuroFlowThemeV2Colors.Obsidian)",
                obsidianSurfaceRegex.containsMatchIn(file.readText()),
            )
        }

        val emergencyFile = resolveSourceFile("com/neuroflow/app/feature/hyperfocus/screens/EmergencyControl.kt")
        assertTrue("EmergencyControl.kt must exist", emergencyFile.exists())
        assertFalse(
            "EmergencyControl is an inline footer control and must not wrap in fillMaxSize()",
            emergencyFile.readText().contains("fillMaxSize()"),
        )

        val legacyLiterals = listOf(
            "80CBC4",
            "1A1A2E",
            "4A90E2",
            "FF6B6B",
            "69F0AE",
            "8C9EFF",
            "1A1D26",
            "2D3342",
            "23252C",
            "2E3554",
            "0xFF0A0A0A",
            "0xFF333333",
            "0xFF444444",
            "0xFFAAAAAA",
            "0xFFB0B0B0",
            "0xFF6D4C41",
            "0xFF1B5E20",
            "0xFFA5D6A7",
            "0xFF81C784",
            "0xFF2D1F1F",
            "0xFF3E1B1B",
            "0xFFB71C1C",
            "0xFFD32F2F",
            "0xFFFFB74D",
            "0xFFE53935",
            "0xFFFF8A80",
            "0xFF1A1A1A",
            "Color.White",
            "Color.Black",
            "Color.Gray",
            "NeuroFlowColors",
        )

        val hyperFocusRoot = resolveHyperFocusRootDir()
        assertTrue("HyperFocus directory must exist", hyperFocusRoot.exists())
        val allKotlinFiles = hyperFocusRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected HyperFocus Kotlin files", allKotlinFiles.isNotEmpty())

        for (file in allKotlinFiles) {
            val text = file.readText()
            for (forbidden in legacyLiterals) {
                assertFalse(
                    "${file.name} must not contain legacy literal '$forbidden'",
                    text.contains(forbidden, ignoreCase = true),
                )
            }

            // Only HyperFocusHomeScreen.kt may retain Color(0xFF050505); no other Color(0x literals anywhere in feature/hyperfocus
            val colorHexMatches = Regex("""Color\(0x[0-9A-Fa-f]+""").findAll(text).map { it.value }.toList()
            if (file.name == "HyperFocusHomeScreen.kt") {
                for (match in colorHexMatches) {
                    assertEquals(
                        "HyperFocusHomeScreen.kt may only contain Color(0xFF050505)",
                        "Color(0xFF050505",
                        match,
                    )
                }
            } else {
                assertTrue(
                    "${file.name} must not contain raw Color(0x literals, found: $colorHexMatches",
                    colorHexMatches.isEmpty(),
                )
            }
        }
    }
}
