package com.neuroflow.app.presentation.v2

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2ColorTokenAuditTest {

    private val auditedV2Files = listOf(
        // Task 4 core files
        "com/neuroflow/app/presentation/v2/flow/EnhancedCircadianEnergyGraph.kt",
        "com/neuroflow/app/presentation/v2/plan/PlanScreenV2.kt",
        "com/neuroflow/app/presentation/v2/focus/FocusScreenV2.kt",
        "com/neuroflow/app/presentation/v2/focus/FocusHyperFocusChip.kt",
        "com/neuroflow/app/presentation/v2/flow/FlowBioQuickPopups.kt",
        "com/neuroflow/app/presentation/v2/flow/FlowRemindersAndShutdown.kt",
        "com/neuroflow/app/presentation/v2/flow/CircadianHeroBarometer.kt",
        "com/neuroflow/app/presentation/v2/common/SecondaryScreensUpgradesV2.kt",
        "com/neuroflow/app/presentation/v2/settings/HyperFocusNotesAndSettingsUpgradesV2.kt",
        // Task 4 CTA foreground audit files
        "com/neuroflow/app/presentation/v2/flow/FlowScreenV2.kt",
        "com/neuroflow/app/presentation/v2/goals/GoalsHubScreenV2.kt",
        "com/neuroflow/app/presentation/v2/composer/SmartTaskComposerSheetV2.kt",
        "com/neuroflow/app/presentation/v2/plan/DailyBlueprintBottomSheet.kt",
        // Additional V2 filled CTA files migrated to OnPrimary / onAccentColorForTheme
        "com/neuroflow/app/presentation/v2/composer/ComposerSmartControls.kt",
        "com/neuroflow/app/presentation/v2/flow/EnergyTimelineStream.kt",
        "com/neuroflow/app/presentation/v2/flow/FlowHubUpgradesV2.kt",
        "com/neuroflow/app/presentation/v2/focus/FocusAndRegulationUpgradesV2.kt",
        "com/neuroflow/app/presentation/v2/goals/GoalEditorSheet.kt",
        "com/neuroflow/app/presentation/v2/goals/GoalWorkspaceSheets.kt",
        "com/neuroflow/app/presentation/v2/plan/CalmPlanComponentsV2.kt",
        "com/neuroflow/app/presentation/v2/plan/PlanAndComposerUpgradesV2.kt",
        "com/neuroflow/app/presentation/v2/plan/PredictedDailyEnergyChart.kt",
        "com/neuroflow/app/presentation/v2/insights/VaultTimeUsageTab.kt",
        "com/neuroflow/app/presentation/v2/insights/VaultCalibrationDetailsSheet.kt",
        "com/neuroflow/app/presentation/v2/insights/VaultHourlyDaySheet.kt",
        "com/neuroflow/app/presentation/common/LogTimeBlockSheet.kt",
    )

    private fun resolveSourceFile(relativePathFromJava: String): File {
        val moduleRelative = File("src/main/java/$relativePathFromJava")
        val rootRelative = File("app/src/main/java/$relativePathFromJava")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    @Test
    fun auditedV2FilesContainZeroRawHexColorLiterals() {
        val rawHexPattern = Regex("""Color\s*\(\s*0x""")
        val violations = mutableListOf<String>()

        for (relativePath in auditedV2Files) {
            val file = resolveSourceFile(relativePath)
            assertTrue("Missing audited file: $relativePath", file.exists())
            file.readLines().forEachIndexed { idx, line ->
                if (rawHexPattern.containsMatchIn(line)) {
                    violations += "$relativePath:${idx + 1}: ${line.trim()}"
                }
            }
        }

        assertTrue(
            "Found raw Color(0x...) literals in V2 files:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun auditedV2FilesContainZeroStaticDarkAccentTokens() {
        val staticDarkTokenPattern = Regex("""\b(ElectricIndigoDark|SageGreenDark)\b""")
        val violations = mutableListOf<String>()

        for (relativePath in auditedV2Files) {
            val file = resolveSourceFile(relativePath)
            assertTrue("Missing audited file: $relativePath", file.exists())
            file.readLines().forEachIndexed { idx, line ->
                if (staticDarkTokenPattern.containsMatchIn(line)) {
                    violations += "$relativePath:${idx + 1}: ${line.trim()}"
                }
            }
        }

        assertTrue(
            "Found legacy static dark tokens (ElectricIndigoDark/SageGreenDark) in V2 files:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun auditedV2FilesUseThemeAwareCtaForegroundsWithoutHardcodedWhite() {
        val hardcodedWhiteCtaPattern = Regex("""(contentColor|selectedLabelColor)\s*=\s*Color\.White\b""")
        val violations = mutableListOf<String>()

        for (relativePath in auditedV2Files) {
            val file = resolveSourceFile(relativePath)
            assertTrue("Missing audited file: $relativePath", file.exists())
            file.readLines().forEachIndexed { idx, line ->
                if (hardcodedWhiteCtaPattern.containsMatchIn(line)) {
                    violations += "$relativePath:${idx + 1}: ${line.trim()}"
                }
            }
        }

        assertTrue(
            "Found hardcoded Color.White CTA foregrounds in V2 files:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )

        val composerText = resolveSourceFile(
            "com/neuroflow/app/presentation/v2/composer/SmartTaskComposerSheetV2.kt"
        ).readText()
        assertTrue(
            "SmartTaskComposerSheetV2 save CTA must resolve accessible contentColor via onAccentColorForTheme",
            composerText.contains("NeuroFlowPaletteV2.onAccentColorForTheme("),
        )
    }

    @Test
    fun phaseGraphsAndMiniBarDelegateToSemanticPhaseAccentHelpers() {
        val graphText = resolveSourceFile(
            "com/neuroflow/app/presentation/v2/flow/EnhancedCircadianEnergyGraph.kt"
        ).readText()
        assertTrue(
            "EnhancedCircadianEnergyGraph must delegate to phaseAccentColor(...)",
            graphText.contains("phaseAccentColor("),
        )
        assertTrue(
            "EnhancedCircadianEnergyGraph must not define local resolvePhaseColor switch",
            !graphText.contains("fun resolvePhaseColor("),
        )

        val planText = resolveSourceFile(
            "com/neuroflow/app/presentation/v2/plan/PlanScreenV2.kt"
        ).readText()
        assertTrue(
            "PlanScreenV2 CircadianHorizonMiniBar must use NeuroFlowPaletteV2.accentForPhase(...)",
            planText.contains("NeuroFlowPaletteV2.accentForPhase(snap.phase)"),
        )
        assertTrue(
            "PlanScreenV2 must not contain inline EnergyPhase.SURGE -> color switch",
            !planText.contains("EnergyPhase.SURGE ->"),
        )

        val popupsText = resolveSourceFile(
            "com/neuroflow/app/presentation/v2/flow/FlowBioQuickPopups.kt"
        ).readText()
        assertTrue(
            "FlowBioQuickPopups must resolve wind-down inertia accent via phaseAccentColor(EnergyPhase.INERTIA)",
            popupsText.contains("phaseAccentColor(EnergyPhase.INERTIA)"),
        )

        val barometerText = resolveSourceFile(
            "com/neuroflow/app/presentation/v2/flow/CircadianHeroBarometer.kt"
        ).readText()
        assertTrue(
            "CircadianHeroBarometer must resolve surge accent via phaseAccentColor(EnergyPhase.SURGE)",
            barometerText.contains("phaseAccentColor(EnergyPhase.SURGE)"),
        )
    }
}
