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

private val Light = lightColorScheme(primary = Color(0xFF1B5E7A), secondary = Color(0xFFB8860B), tertiary = Color(0xFF2E7D32))
private val Dark = darkColorScheme(primary = Color(0xFF8FD0EC), secondary = Color(0xFFF2C14E), tertiary = Color(0xFF81C784))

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
    val scheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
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
