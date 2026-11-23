package local.solwatch.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import local.solwatch.app.watch.Accents
import local.solwatch.app.watch.LookSettings
import local.solwatch.app.watch.ThemeMode

/** A dark "control room" palette, or a light one, with the accent the user picked (the game's own colour names). */
@Composable
fun SolWatchTheme(look: LookSettings = LookSettings(), content: @Composable () -> Unit) {
    val dark = when (look.mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val accent = Color(0xFF000000.toInt() or Accents.byId(look.accent).rgb)
    val colors = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color(0xFF10131C),
            primaryContainer = lerp(Color(0xFF141B2B), accent, 0.28f),
            onPrimaryContainer = Color(0xFFF1F3F8),
            secondary = accent,
            secondaryContainer = lerp(Color(0xFF141B2B), accent, 0.30f),
            onSecondaryContainer = Color(0xFFF1F3F8),
            tertiary = accent,
            background = Color(0xFF0A0E17),
            onBackground = Color(0xFFE6E9F0),
            surface = Color(0xFF0A0E17),
            onSurface = Color(0xFFE6E9F0),
            surfaceVariant = Color(0xFF1A2236),
            onSurfaceVariant = Color(0xFFA9B1C3),
            surfaceContainer = Color(0xFF121827),
            surfaceContainerHigh = Color(0xFF1A2236),
            surfaceContainerHighest = Color(0xFF212A40),
            outline = Color(0xFF5A6480),
            outlineVariant = Color(0xFF2B344D),
        )
    } else {
        val deep = lerp(accent, Color.Black, 0.45f)
        lightColorScheme(
            primary = deep,
            onPrimary = Color.White,
            primaryContainer = lerp(Color.White, deep, 0.50f),
            onPrimaryContainer = Color(0xFF14171F),
            secondary = deep,
            secondaryContainer = lerp(Color.White, deep, 0.50f),
            onSecondaryContainer = Color(0xFF0B0D12),
            tertiary = deep,
            background = Color(0xFFF7F8FB),
            onBackground = Color(0xFF14171F),
            surface = Color(0xFFF7F8FB),
            onSurface = Color(0xFF14171F),
            surfaceVariant = Color(0xFFE2E6EF),
            onSurfaceVariant = Color(0xFF383F52),
            surfaceContainer = Color(0xFFE9ECF4),
            surfaceContainerHigh = Color(0xFFE6E9F1),
            surfaceContainerHighest = Color(0xFFDFE3EC),
            outline = Color(0xFF50586C),
            outlineVariant = Color(0xFF9BA3B6),
        )
    }
    MaterialTheme(colorScheme = colors, typography = Typography, content = content)
}
