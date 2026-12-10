package com.llme.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Monochrome Charcoal Palette (Fixed — no Dynamic Color per v1.0_locked spec)
private val LightColors = lightColorScheme(
    primary = Color(0xFF181A1F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3E6EC),
    onPrimaryContainer = Color(0xFF121418),
    secondary = Color(0xFF474D59),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9ECF2),
    onSecondaryContainer = Color(0xFF1A1D24),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF14171C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14171C),
    surfaceVariant = Color(0xFFECEEF3),
    onSurfaceVariant = Color(0xFF525866),
    outline = Color(0xFFC5CBD6),
    outlineVariant = Color(0xFFE2E6EE),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE8ECF2),
    onPrimary = Color(0xFF121418),
    primaryContainer = Color(0xFF2B303A),
    onPrimaryContainer = Color(0xFFF0F3F8),
    secondary = Color(0xFFB8C0CE),
    onSecondary = Color(0xFF1B1F26),
    secondaryContainer = Color(0xFF262B34),
    onSecondaryContainer = Color(0xFFE2E6EE),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFECEFF4),
    surfaceVariant = Color(0xFF22262F),
    onSurfaceVariant = Color(0xFFA2AAB8),
    outline = Color(0xFF3E4552),
    outlineVariant = Color(0xFF2A2F3A),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410)
)

object CategoryColors {
    // Video: Blue, Audio: Teal/Green, Subtitles: Amber
    val VideoLightBg = Color(0xFFE8F1FE)
    val VideoLightFg = Color(0xFF1557B0)
    val VideoDarkBg = Color(0xFF172B47)
    val VideoDarkFg = Color(0xFF8AB8FF)

    val AudioLightBg = Color(0xFFE4F6F0)
    val AudioLightFg = Color(0xFF0E6B50)
    val AudioDarkBg = Color(0xFF13382D)
    val AudioDarkFg = Color(0xFF72DFBE)

    val SubLightBg = Color(0xFFFEF4E2)
    val SubLightFg = Color(0xFF8F5400)
    val SubDarkBg = Color(0xFF3B2910)
    val SubDarkFg = Color(0xFFFFCA73)
}

@Composable
fun LlmeTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
