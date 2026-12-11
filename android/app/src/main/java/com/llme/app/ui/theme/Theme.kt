package com.llme.app.ui.theme

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// Minimalist Monochrome Palette: Pure White Light & Pitch-Black Dark
private val LightColors = lightColorScheme(
    primary = Color(0xFF0D0D0D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF3F3F3),
    onPrimaryContainer = Color(0xFF0D0D0D),
    secondary = Color(0xFF5D5D5D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF3F3F3),
    onSecondaryContainer = Color(0xFF0D0D0D),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0D0D0D),
    surface = Color(0xFFF7F7F8),
    onSurface = Color(0xFF0D0D0D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainer = Color(0xFFF7F7F8),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEFEFF1),
    surfaceVariant = Color(0xFFF3F3F3),
    onSurfaceVariant = Color(0xFF5D5D5D),
    outline = Color(0xFFE5E5E7),
    outlineVariant = Color(0xFFEFEFF1),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEF2F2),
    onErrorContainer = Color(0xFFB91C1C)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF1B1B1B),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFA1A1A1),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF1E1E1E),
    onSecondaryContainer = Color(0xFFFFFFFF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF161616),
    onSurface = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF1E1E1E),
    surfaceContainerHighest = Color(0xFF262626),
    surfaceVariant = Color(0xFF1B1B1B),
    onSurfaceVariant = Color(0xFFA1A1A1),
    outline = Color(0xFF262626),
    outlineVariant = Color(0xFF1A1A1A),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF2A0F0F),
    errorContainer = Color(0xFF2A0F0F),
    onErrorContainer = Color(0xFFFCA5A5)
)

object CategoryColors {
    val VideoLightBg = Color(0xFFE8F1FE)
    val VideoLightFg = Color(0xFF2563EB)
    val VideoDarkBg = Color(0xFF14223B)
    val VideoDarkFg = Color(0xFF60A5FA)

    val AudioLightBg = Color(0xFFECFDF5)
    val AudioLightFg = Color(0xFF059669)
    val AudioDarkBg = Color(0xFF0F2920)
    val AudioDarkFg = Color(0xFF34D399)

    val SubLightBg = Color(0xFFFEF9EC)
    val SubLightFg = Color(0xFFD97706)
    val SubDarkBg = Color(0xFF2E220D)
    val SubDarkFg = Color(0xFFFBBF24)

    val SuccessLightBg = Color(0xFFECFDF5)
    val SuccessLightFg = Color(0xFF047857)
    val SuccessDarkBg = Color(0xFF072219)
    val SuccessDarkFg = Color(0xFF6EE7B7)

    val WarnLightBg = Color(0xFFFEF9EC)
    val WarnLightFg = Color(0xFF92400E)
    val WarnDarkBg = Color(0xFF2A1E08)
    val WarnDarkFg = Color(0xFFFCD34D)
}

@Composable
fun LlmeTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>()
                .firstOrNull()
            val window = activity?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
                val bgColor = if (darkTheme) DarkColors.background else LightColors.background
                window.setBackgroundDrawable(ColorDrawable(bgColor.toArgb()))
            }
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
