package se.andynet.skyapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import se.andynet.skyapp.data.ThemeMode

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.AUTO -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/*
 * Colours from sky-history's frontend (sky-history/frontend/src/style.css, :root), so the apps look like one family. Fixed palettes: no
 * Material You, so the app looks the same whatever the wallpaper is.
 *
 * Mapping: --bg → background/surface, --surface → rows/cards (surfaceContainer*),
 * --border → outlineVariant, --text → onSurface, --text-dim → onSurfaceVariant,
 * --accent → primary, --error → error. Containers are the accent blended onto the surface.
 */

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4F8FF7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1E2D4A),
    onPrimaryContainer = Color(0xFFCFE0FD),
    secondary = Color(0xFF8B8FA3),
    onSecondary = Color(0xFF0F1117),
    secondaryContainer = Color(0xFF233456),
    onSecondaryContainer = Color(0xFFE4E6EB),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF0F1117),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFE4E6EB),
    surface = Color(0xFF0F1117),
    onSurface = Color(0xFFE4E6EB),
    // Must differ from surfaceContainer: contentColorFor() checks surfaceVariant first, and a
    // match there gives cards the dim onSurfaceVariant text colour.
    surfaceVariant = Color(0xFF20232E),
    onSurfaceVariant = Color(0xFF8B8FA3),
    surfaceContainerLowest = Color(0xFF0B0D12),
    surfaceContainerLow = Color(0xFF151821),
    surfaceContainer = Color(0xFF1A1D27),
    surfaceContainerHigh = Color(0xFF1A1D27),
    surfaceContainerHighest = Color(0xFF242836),
    // Flat surfaces, like the web: the tint equals the surface, so elevation adds nothing.
    // (Color.Transparent would blend in *black* on raised surfaces and darken them.)
    surfaceTint = Color(0xFF0F1117),
    outline = Color(0xFF4A4E5E),
    outlineVariant = Color(0xFF2A2D3A),
    error = Color(0xFFF87171),
    onError = Color(0xFF0F1117),
    errorContainer = Color(0xFF4A1D1D),
    onErrorContainer = Color(0xFFFDE2E2),
)

/**
 * Light is derived from the dark palette (same slate hue ~225°, the same low ~12–16 %
 * saturation), just lighter. Only the accent is sky-history's light one (#2563EB). Selected
 * things are a neutral slate rather than a saturated pale blue.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9DEEA),
    onPrimaryContainer = Color(0xFF14213D),
    secondary = Color(0xFF5B6072),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3D6DF),
    onSecondaryContainer = Color(0xFF161A22),
    tertiary = Color(0xFF047857),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF3F4F7),
    onBackground = Color(0xFF161A22),
    surface = Color(0xFFF3F4F7),
    onSurface = Color(0xFF161A22),
    // Must differ from the card colour (see the dark scheme).
    surfaceVariant = Color(0xFFE1E3E9),
    onSurfaceVariant = Color(0xFF5B6072),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F9FA),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFDFE1E7),
    surfaceTint = Color(0xFFF3F4F7), // = surface, see the dark scheme
    outline = Color(0xFFA3A8B4),
    outlineVariant = Color(0xFFD1D4DB),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE2E2),
    onErrorContainer = Color(0xFF5F1212),
)

@Composable
fun SkyTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isDark(mode)) DarkScheme else LightScheme, content = content)
}
