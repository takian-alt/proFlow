package com.neuroflow.app.presentation.common.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Deprecated(
    message = "Use NeuroFlowThemeV2 instead.",
    replaceWith = ReplaceWith(
        "NeuroFlowThemeV2(darkTheme = darkTheme, amoledDark = amoledDark, dynamicColor = dynamicColor, content = content)",
        "com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2"
    )
)
@Suppress("UNUSED_PARAMETER")
@Composable
fun NeuroFlowTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    amoledDark: Boolean = false,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            }
        }
    }

    NeuroFlowThemeV2(
        darkTheme = darkTheme,
        amoledDark = amoledDark,
        dynamicColor = dynamicColor,
        content = content
    )
}
