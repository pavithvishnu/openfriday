package app.openfriday.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Friday's own buttons and switch. Screens import these in place of Material's, e.g.
 * `import app.openfriday.ui.common.GlossyButton as Button`, so every screen gets the same glossy look.
 */

private val Pill = RoundedCornerShape(50)

/** Main action: a vivid blue pill with a top sheen and a bright edge, like the colour tiles. */
@Composable
fun GlossyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = Pill,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
    color: Color = TileColors.Blue,
    content: @Composable RowScope.() -> Unit,
) {
    val base = colors?.containerColor?.takeIf { it != Color.Unspecified && it.alpha > 0f } ?: color
    Surface(
        onClick = onClick, enabled = enabled, shape = shape, color = Color.Transparent, contentColor = Color.White,
        shadowElevation = if (enabled) 4.dp else 0.dp,
        border = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f)))),
        modifier = modifier.defaultMinSize(minHeight = 52.dp).alpha(if (enabled) 1f else 0.45f),
    ) {
        Box(Modifier.clip(shape).background(Brush.verticalGradient(listOf(base.lift(0.22f), base, base.dim(0.18f))))) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 0.5f to Color.Transparent)))
            ButtonRow(contentPadding, content)
        }
    }
}

/** Secondary action: frosted glass with a light edge, tinted by the screen. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = Pill,
    colors: ButtonColors? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val dark = MaterialTheme.colorScheme.isDark()
    val fg = colors?.contentColor?.takeIf { it != Color.Unspecified } ?: if (dark) Color.White else Color(0xFF14213D)
    Surface(
        onClick = onClick, enabled = enabled, shape = shape, contentColor = fg,
        color = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.92f),
        border = border ?: BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.22f) else Color(0x22111827)),
        shadowElevation = if (dark) 0.dp else 2.dp,
        modifier = modifier.defaultMinSize(minHeight = 52.dp).alpha(if (enabled) 1f else 0.45f),
    ) { ButtonRow(contentPadding, content) }
}

@Composable
private fun ButtonRow(padding: PaddingValues, content: @Composable RowScope.() -> Unit) {
    ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
        Row(Modifier.padding(padding), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** A switch that reads on colour tiles as well as on glass: white thumb, blue (on) or translucent (off) track. */
@Composable
fun GlossySwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val onTile = LocalContentColor.current == Color.White
    val dark = MaterialTheme.colorScheme.isDark()
    androidx.compose.material3.Switch(
        checked, onCheckedChange, modifier, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = if (onTile) Color.White.copy(alpha = 0.45f) else TileColors.Blue, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = if (onTile || dark) Color.White.copy(alpha = 0.9f) else Color(0xFF6B7280),
            uncheckedTrackColor = if (onTile || dark) Color.White.copy(alpha = 0.18f) else Color(0x1F111827),
            uncheckedBorderColor = if (onTile || dark) Color.White.copy(alpha = 0.45f) else Color(0x33111827),
        ),
    )
}

/** Round glossy add button, used in place of Material's square FAB. */
@Composable
fun GlossyFab(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    GlossyButton(onClick = onClick, modifier = modifier.size(60.dp), shape = androidx.compose.foundation.shape.CircleShape, contentPadding = PaddingValues(0.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides Color.White) { content() }
    }
}

/** Glossy pill with an icon and a label, used in place of Material's extended FAB. */
@Composable
fun GlossyExtendedFab(onClick: () -> Unit, modifier: Modifier = Modifier, expanded: Boolean = true, icon: @Composable () -> Unit, text: @Composable () -> Unit) {
    GlossyButton(onClick = onClick, modifier = modifier.height(58.dp), contentPadding = PaddingValues(start = 18.dp, end = 22.dp)) {
        icon()
        if (expanded) { androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp)); text() }
    }
}

