package com.neuroflow.app.presentation.v2.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.neuroflow.app.R
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.presentation.common.theme.LocalIsDarkTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@Immutable
data class NeuroFlowSemanticPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val primaryIndigo: Color,
    val energyPeakMint: Color,
    val energyModerateAmber: Color,
    val energyLowCoral: Color,
    val hyperFocusViolet: Color,
    val onPrimary: Color = Color.White,
    val ambientTopAlphaDark: Float = 0.16f,
    val ambientTopAlphaLight: Float = 0.09f,
    val ambientMidAlphaDark: Float = 0.05f,
    val ambientMidAlphaLight: Float = 0.025f,
    val useSpecularBorders: Boolean = true,
    val surgeAccent: Color = Color(0xFF06B6D4),
    val windDownAccent: Color = Color(0xFFD97706),
    val crashAccent: Color = Color(0xFFEA580C),
    val troughAccent: Color = Color(0xFF8898AF),
)

// =========================================================================
// Preset 3: CLASSIC (Original Indigo & Bioluminescent Mint)
// =========================================================================

val DarkSemanticPalette = NeuroFlowSemanticPalette(
    isDark = true,
    background = Color(0xFF0A0B0E),
    surface = Color(0xFF13151B),
    surfaceElevated = Color(0xFF1C2029),
    border = Color(0xFF2A2E3B),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textTertiary = Color(0xFF7A899E),
    primaryIndigo = Color(0xFF6366F1),
    energyPeakMint = Color(0xFF10B981),
    energyModerateAmber = Color(0xFFF59E0B),
    energyLowCoral = Color(0xFFF43F5E),
    hyperFocusViolet = Color(0xFF8B5CF6),
    troughAccent = Color(0xFF8898AF),
)

val AmoledSemanticPalette = DarkSemanticPalette.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0B0D12),
    surfaceElevated = Color(0xFF141720),
    border = Color(0xFF222634),
    primaryIndigo = Color(0xFF818CF8),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textTertiary = Color(0xFF8190A6),
    troughAccent = Color(0xFF8E9EB5),
)

val LightSemanticPalette = NeuroFlowSemanticPalette(
    isDark = false,
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF1F5F9),
    border = Color(0xFFCBD5E1),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textTertiary = Color(0xFF556275),
    primaryIndigo = Color(0xFF4F46E5),
    energyPeakMint = Color(0xFF059669),
    energyModerateAmber = Color(0xFFB45309),
    energyLowCoral = Color(0xFFE11D48),
    hyperFocusViolet = Color(0xFF7C3AED),
    surgeAccent = Color(0xFF0E7490),
    windDownAccent = Color(0xFF9A5008),
    crashAccent = Color(0xFFC2410C),
    troughAccent = Color(0xFF475569),
)

// =========================================================================
// Preset 1: NORDIC_INK (Default — Crisp Graphite & Cobalt Ink)
// =========================================================================

val NordicDarkSemanticPalette = NeuroFlowSemanticPalette(
    isDark = true,
    background = Color(0xFF101215),
    surface = Color(0xFF171A1F),
    surfaceElevated = Color(0xFF20242B),
    border = Color(0xFF2E343E),
    textPrimary = Color(0xFFF2F4F7),
    textSecondary = Color(0xFF9AA2AE),
    textTertiary = Color(0xFF838D9B),
    primaryIndigo = Color(0xFF6B98F8),
    energyPeakMint = Color(0xFF42A37C),
    energyModerateAmber = Color(0xFFDBA03B),
    energyLowCoral = Color(0xFFE57069),
    hyperFocusViolet = Color(0xFF9A8CF0),
    onPrimary = Color(0xFF0B1220),
    ambientTopAlphaDark = 0.045f,
    ambientTopAlphaLight = 0.03f,
    ambientMidAlphaDark = 0.015f,
    ambientMidAlphaLight = 0.01f,
    useSpecularBorders = false,
    surgeAccent = Color(0xFF3CA7B8),
    windDownAccent = Color(0xFFD49648),
    crashAccent = Color(0xFFE27852),
    troughAccent = Color(0xFF8B9BB4),
)

val NordicAmoledSemanticPalette = NordicDarkSemanticPalette.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0B0D10),
    surfaceElevated = Color(0xFF15181D),
    border = Color(0xFF252A33),
    textPrimary = Color(0xFFF2F4F7),
    textSecondary = Color(0xFF9AA2AE),
    textTertiary = Color(0xFF87919F),
    primaryIndigo = Color(0xFF7AA4FA),
    onPrimary = Color(0xFF09101C),
    energyPeakMint = Color(0xFF4BB289),
    energyModerateAmber = Color(0xFFE3AA46),
    energyLowCoral = Color(0xFFE66C65),
    hyperFocusViolet = Color(0xFF9B8CF0),
    windDownAccent = Color(0xFFDCA054),
    crashAccent = Color(0xFFE67E58),
    troughAccent = Color(0xFF94A3B8),
)

val NordicLightSemanticPalette = NeuroFlowSemanticPalette(
    isDark = false,
    background = Color(0xFFF7F8FA),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFEEF0F4),
    border = Color(0xFFDBE0E7),
    textPrimary = Color(0xFF12151A),
    textSecondary = Color(0xFF57606D),
    textTertiary = Color(0xFF5E6774),
    primaryIndigo = Color(0xFF2356D8),
    energyPeakMint = Color(0xFF196F4D),
    energyModerateAmber = Color(0xFF8F5A08),
    energyLowCoral = Color(0xFFBF332E),
    hyperFocusViolet = Color(0xFF6250C9),
    onPrimary = Color(0xFFFFFFFF),
    ambientTopAlphaDark = 0.045f,
    ambientTopAlphaLight = 0.03f,
    ambientMidAlphaDark = 0.015f,
    ambientMidAlphaLight = 0.01f,
    useSpecularBorders = false,
    surgeAccent = Color(0xFF1D6D7E),
    windDownAccent = Color(0xFF8A5310),
    crashAccent = Color(0xFFB24620),
    troughAccent = Color(0xFF475569),
)

// =========================================================================
// Preset 2: EUCALYPTUS_STONE (Calm Forest Charcoal & Sage)
// =========================================================================

val EucalyptusDarkSemanticPalette = NeuroFlowSemanticPalette(
    isDark = true,
    background = Color(0xFF101412),
    surface = Color(0xFF181E1B),
    surfaceElevated = Color(0xFF212925),
    border = Color(0xFF2E3934),
    textPrimary = Color(0xFFEFF3F0),
    textSecondary = Color(0xFF9BA8A1),
    textTertiary = Color(0xFF85948C),
    primaryIndigo = Color(0xFF54A886),
    energyPeakMint = Color(0xFF70B86E),
    energyModerateAmber = Color(0xFFD49D42),
    energyLowCoral = Color(0xFFDC7970),
    hyperFocusViolet = Color(0xFF8D9CD0),
    onPrimary = Color(0xFF0A1A13),
    ambientTopAlphaDark = 0.045f,
    ambientTopAlphaLight = 0.03f,
    ambientMidAlphaDark = 0.015f,
    ambientMidAlphaLight = 0.01f,
    useSpecularBorders = false,
    surgeAccent = Color(0xFF54A89B),
    windDownAccent = Color(0xFFCF9748),
    crashAccent = Color(0xFFDA785C),
    troughAccent = Color(0xFF89A196),
)

val EucalyptusAmoledSemanticPalette = EucalyptusDarkSemanticPalette.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0B0F0D),
    surfaceElevated = Color(0xFF141A17),
    border = Color(0xFF242E29),
    textPrimary = Color(0xFFEFF3F0),
    textSecondary = Color(0xFF9BA8A1),
    textTertiary = Color(0xFF8A9991),
    primaryIndigo = Color(0xFF5EB693),
    onPrimary = Color(0xFF08150F),
    energyPeakMint = Color(0xFF7BC379),
    energyModerateAmber = Color(0xFFDEA84D),
    energyLowCoral = Color(0xFFD8756B),
    hyperFocusViolet = Color(0xFF98A6DA),
    windDownAccent = Color(0xFFD8A154),
    crashAccent = Color(0xFFDF8064),
    troughAccent = Color(0xFF93ABA0),
)

val EucalyptusLightSemanticPalette = NeuroFlowSemanticPalette(
    isDark = false,
    background = Color(0xFFF3F4EE),
    surface = Color(0xFFFCFDF9),
    surfaceElevated = Color(0xFFE8ECE2),
    border = Color(0xFFD3D9CB),
    textPrimary = Color(0xFF171C19),
    textSecondary = Color(0xFF546059),
    textTertiary = Color(0xFF5A6760),
    primaryIndigo = Color(0xFF226D50),
    energyPeakMint = Color(0xFF2F702F),
    energyModerateAmber = Color(0xFF8C5C0A),
    energyLowCoral = Color(0xFFAD3D34),
    hyperFocusViolet = Color(0xFF566598),
    onPrimary = Color(0xFFFFFFFF),
    ambientTopAlphaDark = 0.045f,
    ambientTopAlphaLight = 0.03f,
    ambientMidAlphaDark = 0.015f,
    ambientMidAlphaLight = 0.01f,
    useSpecularBorders = false,
    surgeAccent = Color(0xFF226A5F),
    windDownAccent = Color(0xFF875512),
    crashAccent = Color(0xFFA8482E),
    troughAccent = Color(0xFF44574F),
)

val LocalNeuroFlowPalette = staticCompositionLocalOf { NordicDarkSemanticPalette }

/**
 * Extended semantic color tokens for ADR-008 UI/UX components.
 */
@Immutable
data class NeuroFlowExtendedColors(
    val surfaceElevated: Color,
    val surfaceSubtle: Color,
    val borderMuted: Color,
    val energyPeak: Color,
    val energyPeakContainer: Color,
    val energyModerate: Color,
    val energyModerateContainer: Color,
    val energyLow: Color,
    val energyLowContainer: Color,
    val energyRecovery: Color,
    val energyRecoveryContainer: Color,
    val energyDepleted: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val glowColor: Color,
)

val DarkExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFF161A22),
    surfaceSubtle = Color(0xFF0F1218),
    borderMuted = Color(0xFF21262D),
    energyPeak = Color(0xFF00E699),
    energyPeakContainer = Color(0xFF003820),
    energyModerate = Color(0xFFFFB800),
    energyModerateContainer = Color(0xFF382800),
    energyLow = Color(0xFFFF6B6B),
    energyLowContainer = Color(0xFF381010),
    energyRecovery = Color(0xFF818CF8),
    energyRecoveryContainer = Color(0xFF1E1B4B),
    energyDepleted = Color(0xFF6B7280),
    textPrimary = Color(0xFFF0F6FC),
    textSecondary = Color(0xFF8B949E),
    textTertiary = Color(0xFF484F58),
    glowColor = Color(0x3300E699),
)

val AmoledExtendedColors = DarkExtendedColors.copy(
    surfaceSubtle = Color(0xFF000000),
    surfaceElevated = Color(0xFF0B0D12),
    borderMuted = Color(0xFF222634),
)

val LightExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFFF6F8FA),
    surfaceSubtle = Color(0xFFFFFFFF),
    borderMuted = Color(0xFFD0D7DE),
    energyPeak = Color(0xFF059669),
    energyPeakContainer = Color(0xFFD1FAE5),
    energyModerate = Color(0xFFD97706),
    energyModerateContainer = Color(0xFFFEF3C7),
    energyLow = Color(0xFFE11D48),
    energyLowContainer = Color(0xFFFFE4E6),
    energyRecovery = Color(0xFF6366F1),
    energyRecoveryContainer = Color(0xFFEEF2FF),
    energyDepleted = Color(0xFF9CA3AF),
    textPrimary = Color(0xFF1F2328),
    textSecondary = Color(0xFF656D76),
    textTertiary = Color(0xFF8C959F),
    glowColor = Color(0x1A059669),
)

val NordicDarkExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFF20242B),
    surfaceSubtle = Color(0xFF171A1F),
    borderMuted = Color(0xFF2E343E),
    energyPeak = Color(0xFF42A37C),
    energyPeakContainer = Color(0xFF132B22),
    energyModerate = Color(0xFFDBA03B),
    energyModerateContainer = Color(0xFF302410),
    energyLow = Color(0xFFE57069),
    energyLowContainer = Color(0xFF331717),
    energyRecovery = Color(0xFF699EC4),
    energyRecoveryContainer = Color(0xFF152533),
    energyDepleted = Color(0xFF8B9BB4),
    textPrimary = Color(0xFFF2F4F7),
    textSecondary = Color(0xFF9AA2AE),
    textTertiary = Color(0xFF838D9B),
    glowColor = Color(0x1A42A37C),
)

val NordicAmoledExtendedColors = NordicDarkExtendedColors.copy(
    surfaceElevated = Color(0xFF15181D),
    surfaceSubtle = Color(0xFF000000),
    borderMuted = Color(0xFF252A33),
    energyPeak = Color(0xFF4BB289),
    energyPeakContainer = Color(0xFF10261D),
    energyModerate = Color(0xFFE3AA46),
    energyModerateContainer = Color(0xFF2B200D),
    energyLow = Color(0xFFE66C65),
    energyLowContainer = Color(0xFF2E1313),
    energyRecovery = Color(0xFF6BA0C7),
    energyRecoveryContainer = Color(0xFF111F2B),
    energyDepleted = Color(0xFF94A3B8),
    textTertiary = Color(0xFF87919F),
    glowColor = Color(0x1A4BB289),
)

val NordicLightExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFFEEF0F4),
    surfaceSubtle = Color(0xFFFFFFFF),
    borderMuted = Color(0xFFDBE0E7),
    energyPeak = Color(0xFF196F4D),
    energyPeakContainer = Color(0xFFE0F2EA),
    energyModerate = Color(0xFF8F5A08),
    energyModerateContainer = Color(0xFFFAF0DC),
    energyLow = Color(0xFFBF332E),
    energyLowContainer = Color(0xFFFBE5E4),
    energyRecovery = Color(0xFF31658B),
    energyRecoveryContainer = Color(0xFFE4EFF7),
    energyDepleted = Color(0xFF475569),
    textPrimary = Color(0xFF12151A),
    textSecondary = Color(0xFF57606D),
    textTertiary = Color(0xFF5E6774),
    glowColor = Color(0x14196F4D),
)

val EucalyptusDarkExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFF212925),
    surfaceSubtle = Color(0xFF181E1B),
    borderMuted = Color(0xFF2E3934),
    energyPeak = Color(0xFF70B86E),
    energyPeakContainer = Color(0xFF172B19),
    energyModerate = Color(0xFFD49D42),
    energyModerateContainer = Color(0xFF302411),
    energyLow = Color(0xFFDC7970),
    energyLowContainer = Color(0xFF321917),
    energyRecovery = Color(0xFF5CB0AB),
    energyRecoveryContainer = Color(0xFF132828),
    energyDepleted = Color(0xFF89A196),
    textPrimary = Color(0xFFEFF3F0),
    textSecondary = Color(0xFF9BA8A1),
    textTertiary = Color(0xFF85948C),
    glowColor = Color(0x1A70B86E),
)

val EucalyptusAmoledExtendedColors = EucalyptusDarkExtendedColors.copy(
    surfaceElevated = Color(0xFF141A17),
    surfaceSubtle = Color(0xFF000000),
    borderMuted = Color(0xFF242E29),
    energyPeak = Color(0xFF7BC379),
    energyPeakContainer = Color(0xFF132615),
    energyModerate = Color(0xFFDEA84D),
    energyModerateContainer = Color(0xFF2B200E),
    energyLow = Color(0xFFD8756B),
    energyLowContainer = Color(0xFF2D1513),
    energyRecovery = Color(0xFF64B8B3),
    energyRecoveryContainer = Color(0xFF102323),
    energyDepleted = Color(0xFF93ABA0),
    textTertiary = Color(0xFF8A9991),
    glowColor = Color(0x1A7BC379),
)

val EucalyptusLightExtendedColors = NeuroFlowExtendedColors(
    surfaceElevated = Color(0xFFE8ECE2),
    surfaceSubtle = Color(0xFFFCFDF9),
    borderMuted = Color(0xFFD3D9CB),
    energyPeak = Color(0xFF2F702F),
    energyPeakContainer = Color(0xFFE4F0E3),
    energyModerate = Color(0xFF8C5C0A),
    energyModerateContainer = Color(0xFFF8EEDC),
    energyLow = Color(0xFFAD3D34),
    energyLowContainer = Color(0xFFF9E6E4),
    energyRecovery = Color(0xFF256561),
    energyRecoveryContainer = Color(0xFFE2F0EF),
    energyDepleted = Color(0xFF44574F),
    textPrimary = Color(0xFF171C19),
    textSecondary = Color(0xFF546059),
    textTertiary = Color(0xFF5A6760),
    glowColor = Color(0x143B823B),
)

val LocalNeuroFlowColors = staticCompositionLocalOf { NordicDarkExtendedColors }

internal fun wcagRelativeLuminance(color: Color): Double {
    fun linearize(channel: Float): Double {
        val c = channel.toDouble().coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * linearize(color.red) +
        0.7152 * linearize(color.green) +
        0.0722 * linearize(color.blue)
}

internal fun wcagContrastRatio(foreground: Color, background: Color): Double {
    val l1 = wcagRelativeLuminance(foreground)
    val l2 = wcagRelativeLuminance(background)
    val brighter = max(l1, l2)
    val darker = min(l1, l2)
    return (brighter + 0.05) / (darker + 0.05)
}

internal fun resolveOnAccentColor(accent: Color, darkInk: Color): Color {
    val whiteContrast = wcagContrastRatio(Color.White, accent)
    val darkContrast = wcagContrastRatio(darkInk, accent)
    return if (whiteContrast >= darkContrast) Color.White else darkInk
}

fun resolveThemePalettes(
    colorScheme: AppColorScheme,
    darkTheme: Boolean,
    amoledDark: Boolean,
): Pair<NeuroFlowSemanticPalette, NeuroFlowExtendedColors> {
    val effectiveAmoled = darkTheme && amoledDark
    return when (colorScheme) {
        AppColorScheme.NORDIC_INK -> when {
            !darkTheme -> NordicLightSemanticPalette to NordicLightExtendedColors
            effectiveAmoled -> NordicAmoledSemanticPalette to NordicAmoledExtendedColors
            else -> NordicDarkSemanticPalette to NordicDarkExtendedColors
        }
        AppColorScheme.EUCALYPTUS_STONE -> when {
            !darkTheme -> EucalyptusLightSemanticPalette to EucalyptusLightExtendedColors
            effectiveAmoled -> EucalyptusAmoledSemanticPalette to EucalyptusAmoledExtendedColors
            else -> EucalyptusDarkSemanticPalette to EucalyptusDarkExtendedColors
        }
        AppColorScheme.CLASSIC -> when {
            !darkTheme -> LightSemanticPalette to LightExtendedColors
            effectiveAmoled -> AmoledSemanticPalette to AmoledExtendedColors
            else -> DarkSemanticPalette to DarkExtendedColors
        }
    }
}

fun buildMaterialColorScheme(
    colorScheme: AppColorScheme,
    darkTheme: Boolean,
    amoledDark: Boolean,
): ColorScheme {
    val (palette, extendedColors) = resolveThemePalettes(colorScheme, darkTheme, amoledDark)
    val darkInk = if (palette.isDark) palette.background else palette.textPrimary
    val onSecondary = resolveOnAccentColor(palette.energyPeakMint, darkInk)
    val onTertiary = resolveOnAccentColor(palette.energyModerateAmber, darkInk)
    val onError = resolveOnAccentColor(palette.energyLowCoral, darkInk)
    val onSecondaryContainer =
        if (wcagContrastRatio(extendedColors.energyPeak, extendedColors.energyPeakContainer) >= 4.5) {
            extendedColors.energyPeak
        } else {
            palette.textPrimary
        }
    val onTertiaryContainer =
        if (wcagContrastRatio(extendedColors.energyModerate, extendedColors.energyModerateContainer) >= 4.5) {
            extendedColors.energyModerate
        } else {
            palette.textPrimary
        }
    val onErrorContainer =
        if (wcagContrastRatio(extendedColors.energyLow, extendedColors.energyLowContainer) >= 4.5) {
            extendedColors.energyLow
        } else {
            palette.textPrimary
        }

    return if (darkTheme) {
        darkColorScheme(
            primary = palette.primaryIndigo,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.surfaceElevated,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.energyPeakMint,
            onSecondary = onSecondary,
            secondaryContainer = extendedColors.energyPeakContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = palette.energyModerateAmber,
            onTertiary = onTertiary,
            tertiaryContainer = extendedColors.energyModerateContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            outlineVariant = extendedColors.borderMuted,
            error = palette.energyLowCoral,
            onError = onError,
            errorContainer = extendedColors.energyLowContainer,
            onErrorContainer = onErrorContainer,
        )
    } else {
        val onPrimaryContainer =
            if (wcagContrastRatio(palette.primaryIndigo, palette.surfaceElevated) >= 4.5) {
                palette.primaryIndigo
            } else {
                palette.textPrimary
            }
        lightColorScheme(
            primary = palette.primaryIndigo,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.surfaceElevated,
            onPrimaryContainer = onPrimaryContainer,
            secondary = palette.energyPeakMint,
            onSecondary = onSecondary,
            secondaryContainer = extendedColors.energyPeakContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = palette.energyModerateAmber,
            onTertiary = onTertiary,
            tertiaryContainer = extendedColors.energyModerateContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            outlineVariant = extendedColors.borderMuted,
            error = palette.energyLowCoral,
            onError = onError,
            errorContainer = extendedColors.energyLowContainer,
            onErrorContainer = onErrorContainer,
        )
    }
}

fun phaseAccentColor(
    phase: EnergyPhase,
    palette: NeuroFlowSemanticPalette,
    colors: NeuroFlowExtendedColors,
): Color = when (phase) {
    EnergyPhase.SURGE -> palette.surgeAccent
    EnergyPhase.PEAK -> colors.energyPeak
    EnergyPhase.MORNING_RAMP -> colors.energyPeak
    EnergyPhase.REBOUND -> palette.primaryIndigo
    EnergyPhase.DIP -> colors.energyModerate
    EnergyPhase.WIND_DOWN -> palette.windDownAccent
    EnergyPhase.TROUGH -> palette.troughAccent
    EnergyPhase.RECOVERY -> colors.energyRecovery
    EnergyPhase.RECOVERY_NEEDED -> colors.energyLow
    EnergyPhase.INERTIA -> palette.hyperFocusViolet
    EnergyPhase.CRASH -> palette.crashAccent
}

@Composable
@ReadOnlyComposable
fun phaseAccentColor(phase: EnergyPhase, colors: NeuroFlowExtendedColors): Color =
    phaseAccentColor(phase, LocalNeuroFlowPalette.current, colors)

@Composable
@ReadOnlyComposable
fun phaseAccentColor(phase: EnergyPhase): Color =
    phaseAccentColor(phase, LocalNeuroFlowPalette.current, LocalNeuroFlowColors.current)

val SpaceGroteskFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal)
)

val PlusJakartaSansFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal)
)

val NeuroFlowTypographyV2 = Typography(
    displayLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 54.sp,
        letterSpacing = (-1.2).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.8).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.25.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.35.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.45.sp,
    ),
)

/**
 * Reactive semantic token bridge: existing V2 composables referencing NeuroFlowThemeV2Colors
 * automatically adapt to Light, Dark, and AMOLED modes without breaking call sites.
 */
object NeuroFlowThemeV2Colors {
    // Static base tokens (for non-composable JVM tests, DrawScopes, or outside CompositionLocal)
    val StaticObsidian = Color(0xFF0A0B0E)
    val StaticSlateSurface = Color(0xFF13151B)
    val StaticElectricIndigo = Color(0xFF6366F1)
    val StaticTextPrimary = Color(0xFFF8FAFC)
    val StaticTextSecondary = Color(0xFF94A3B8)

    val current: NeuroFlowSemanticPalette
        @Composable @ReadOnlyComposable get() = LocalNeuroFlowPalette.current

    val Obsidian: Color
        @Composable @ReadOnlyComposable get() = current.background
    val SlateSurface: Color
        @Composable @ReadOnlyComposable get() = current.surface
    val SlateSurfaceAlt: Color
        @Composable @ReadOnlyComposable get() = current.surfaceElevated
    val SlateBorder: Color
        @Composable @ReadOnlyComposable get() = current.border
    val SlateDivider: Color
        @Composable @ReadOnlyComposable get() = current.border.copy(alpha = 0.6f)

    // Bioluminescent Accents
    val ElectricIndigo: Color
        @Composable @ReadOnlyComposable get() = current.primaryIndigo
    val OnPrimary: Color
        @Composable @ReadOnlyComposable get() = current.onPrimary
    val ElectricIndigoDark = Color(0xFF4F46E5)
    val ElectricIndigoGlow: Color
        @Composable @ReadOnlyComposable get() = LocalNeuroFlowColors.current.energyRecovery

    val BioMint: Color
        @Composable @ReadOnlyComposable get() = current.energyPeakMint
    val SageGreen: Color
        @Composable @ReadOnlyComposable get() = current.energyPeakMint
    val SageGreenDark = Color(0xFF059669)
    val SageGreenContainer: Color
        @Composable @ReadOnlyComposable get() = LocalNeuroFlowColors.current.energyPeakContainer

    val SolarAmber: Color
        @Composable @ReadOnlyComposable get() = current.energyModerateAmber
    val WarmAmber: Color
        @Composable @ReadOnlyComposable get() = current.energyModerateAmber
    val WarmAmberContainer: Color
        @Composable @ReadOnlyComposable get() = LocalNeuroFlowColors.current.energyModerateContainer

    val PulseCoral: Color
        @Composable @ReadOnlyComposable get() = current.energyLowCoral
    val MutedCoral: Color
        @Composable @ReadOnlyComposable get() = current.energyLowCoral
    val RoseCoral: Color
        @Composable @ReadOnlyComposable get() = current.energyLowCoral
    val RoseCoralContainer: Color
        @Composable @ReadOnlyComposable get() = LocalNeuroFlowColors.current.energyLowContainer
    val DeepViolet: Color
        @Composable @ReadOnlyComposable get() = current.hyperFocusViolet

    // Neutral Typography
    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = current.textPrimary
    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = current.textSecondary
    val TextTertiary: Color
        @Composable @ReadOnlyComposable get() = current.textTertiary
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun NeuroFlowThemeV2(
    darkTheme: Boolean = isSystemInDarkTheme(),
    amoledDark: Boolean = false,
    dynamicColor: Boolean = false,
    colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK,
    content: @Composable () -> Unit
) {
    val (palette, extendedColors) = resolveThemePalettes(
        colorScheme = colorScheme,
        darkTheme = darkTheme,
        amoledDark = amoledDark
    )
    val materialColorScheme = buildMaterialColorScheme(
        colorScheme = colorScheme,
        darkTheme = darkTheme,
        amoledDark = amoledDark
    )

    CompositionLocalProvider(
        LocalNeuroFlowPalette provides palette,
        LocalNeuroFlowColors provides extendedColors,
        LocalIsDarkTheme provides darkTheme // LocalIsDarkTheme provides true
    ) {
        MaterialTheme(
            colorScheme = materialColorScheme,
            typography = NeuroFlowTypographyV2,
            content = content
        )
    }
}
