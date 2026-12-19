package app.openfriday.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Light: cool sky backdrop, crisp white cards with a hairline edge, deep navy text, vivid accents. */
private val Light = lightColorScheme(
    primary = Color(0xFF2F6BF0), onPrimary = Color.White, primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Color(0xFF0B2A73),
    secondary = Color(0xFFB8860B), secondaryContainer = Color(0x1A1F3B73), onSecondaryContainer = Color(0xFF14213D),
    tertiary = Color(0xFF7B3FD0), tertiaryContainer = Color(0xFF7B3FD0), onTertiaryContainer = Color.White,
    background = Color(0xFFEAF0F8), surface = Color(0xFFEAF0F8), onSurface = Color(0xFF111827), onBackground = Color(0xFF111827),
    onSurfaceVariant = Color(0xFF4B5563), outline = Color(0x33111827), outlineVariant = Color(0x1A111827),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF7F9FC), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF1F4F9), surfaceContainerHighest = Color(0xFFE6EBF3),
)

/** Deep, near-black navy with lifted cards, so the colour tiles stand out (Samsung Health-like). */
private val Dark = darkColorScheme(
    primary = Color(0xFF3D7BFF), onPrimary = Color.White, primaryContainer = Color(0xFF2A4BB8), onPrimaryContainer = Color(0xFFE3EAFF),
    secondary = Color(0xFFFFC857), tertiary = Color(0xFFC59BFF), tertiaryContainer = Color(0xFF5B3A9A), onTertiaryContainer = Color(0xFFF1E6FF),
    secondaryContainer = Color(0x29FFFFFF), onSecondaryContainer = Color(0xFFF1F3F8),
    background = Color(0xFF0B0E14), surface = Color(0xFF0B0E14),
    surfaceContainerLowest = Color(0xFF07090D), surfaceContainerLow = Color(0xFF12151C), surfaceContainer = Color(0xFF181C24),
    surfaceContainerHigh = Color(0xFF20252F), surfaceContainerHighest = Color(0xFF2A303C),
    onSurface = Color(0xFFF1F3F8), onSurfaceVariant = Color(0xFFB4BCCC), outline = Color(0x40FFFFFF), outlineVariant = Color(0x22FFFFFF),
)

/** Material 3 with the wallpaper colours (One UI supports dynamic colour). */
@Composable
fun OpenfridayTheme(
    mode: app.openfriday.core.settings.ThemeMode = app.openfriday.core.settings.ThemeMode.SYSTEM,
    dynamic: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        app.openfriday.core.settings.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        app.openfriday.core.settings.ThemeMode.DARK -> true
        app.openfriday.core.settings.ThemeMode.LIGHT -> false
    }
    val context = LocalContext.current
    val base = if (dark) Dark else Light
    // Wallpaper colours tint the accents only; backgrounds and cards keep the deep neutral look.
    val scheme = if (dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val d = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        // Buttons keep Friday's vivid blue on the glossy backdrop; the wallpaper only tints the softer accents.
        base.copy(tertiary = d.primary)
    } else base
    // Screens are clear so the app-wide glossy backdrop (ui/common/Backdrop) shows through; dialogs and sheets keep solid containers.
    // Status and navigation bar icons: dark on the light theme, light on the dark one.
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            (view.context as? android.app.Activity)?.window?.let { w ->
                androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
    // Material Cards paint surfaceContainerHighest: make it the frosted glass colour so any remaining Card matches the tiles.
    MaterialTheme(colorScheme = scheme.copy(background = Color.Transparent, surface = Color.Transparent, surfaceContainerHighest = app.openfriday.ui.common.glass(dark)), typography = AppTypography, content = content)
}

/** Slightly bolder headings than the Material defaults, for a clearer hierarchy. */
private val AppTypography = androidx.compose.material3.Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        headlineMedium = t.headlineMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
    )
}
