package app.openfriday.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text

/** The phone's look on the watch: blue-to-navy backdrop with a warm glow, glossy colour cards and frosted glass. */
object Brand {
    val Blue = Color(0xFF3D7BFF)
    val Cyan = Color(0xFF5AC8FA)
    val Navy = Color(0xFF0B1424)
    val NavyLight = Color(0xFF1A2D4A)
    val Amber = Color(0xFFFF9F43)
    val Teal = Color(0xFF14A3A3)
    val Green = Color(0xFF3E9B4F)
    val Purple = Color(0xFFA455C9)
    val Orange = Color(0xFFE8772E)
    val Pink = Color(0xFFD94F8A)
    val Indigo = Color(0xFF5B5FE0)
}

@Composable
fun FridayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme(
            primary = Brand.Blue, onPrimary = Color.White,
            primaryContainer = Brand.NavyLight, onPrimaryContainer = Color.White,
            secondary = Brand.Cyan, onSecondary = Color.Black,
            secondaryContainer = Color.White.copy(alpha = 0.14f), onSecondaryContainer = Color.White,
            tertiary = Brand.Amber, onTertiary = Color.Black,
            background = Color.Transparent, onBackground = Color.White,
            onSurface = Color.White, onSurfaceVariant = Color(0xFFB8C4D9),
            surfaceContainer = Color.White.copy(alpha = 0.12f),
            surfaceContainerLow = Color.White.copy(alpha = 0.08f),
            surfaceContainerHigh = Color.White.copy(alpha = 0.18f),
            outline = Color.White.copy(alpha = 0.3f),
        ),
    ) { Backdrop(content) }
}

@Composable
private fun Backdrop(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF16336E), Brand.Navy, Color(0xFF060B14))))
            .background(Brush.radialGradient(listOf(Brand.Amber.copy(alpha = 0.22f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(380f, 520f), radius = 320f)),
    ) {
        content()
        // Cards scroll under the clock: fade them out at the top edge.
        Box(Modifier.fillMaxWidth().height(34.dp).background(Brush.verticalGradient(listOf(Color(0xFF0E2350), Color.Transparent))))
    }
}

private fun glossy(c: Color) = Brush.verticalGradient(listOf(lerp(c, Color.White, 0.18f), c, lerp(c, Color.Black, 0.25f)))
private val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 0.45f to Color.White.copy(alpha = 0.04f), 0.46f to Color.Transparent)

/** A glossy colour card: small title, big value, optional note. */
@Composable
fun GlossyCard(
    title: String, value: String, color: Color, modifier: Modifier = Modifier, note: String? = null,
    shape: Shape = RoundedCornerShape(22.dp), onClick: (() -> Unit)? = null,
    valueSize: androidx.compose.ui.unit.TextUnit = 18.sp, valueLines: Int = 1,
) {
    Box(
        modifier.clip(shape).background(glossy(color)).background(sheen)
            .border(1.dp, Color.White.copy(alpha = 0.22f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column {
            Text(title, fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, fontSize = valueSize, lineHeight = valueSize * 1.15f, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = valueLines, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, fontSize = 10.sp, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Two cards side by side. */
@Composable
fun CardRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

/** A frosted-glass row: label, optional second line, optional trailing content. */
@Composable
fun GlassChip(
    label: String, modifier: Modifier = Modifier, secondary: String? = null, leading: String? = null,
    selected: Boolean = false, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
            .background(if (selected) glossy(Brand.Blue) else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.08f))))
            .border(1.dp, Color.White.copy(alpha = if (selected) 0.35f else 0.18f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { androidx.wear.compose.material3.Icon(it, null, Modifier.padding(end = 10.dp).size(18.dp), tint = Color.White) }
            ?: leading?.let { Text(it, fontSize = 16.sp, color = Color.White, modifier = Modifier.padding(end = 10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            secondary?.let { Text(it, fontSize = 11.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        trailing?.invoke()
    }
}

/** A small glossy on/off pill used as a switch. */
@Composable
fun GlossyToggle(on: Boolean) {
    Box(
        Modifier.size(width = 34.dp, height = 20.dp).clip(CircleShape)
            .background(if (on) glossy(Brand.Blue) else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.12f)))),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.padding(2.dp).size(16.dp).clip(CircleShape).background(Color.White)) }
}

/** A big round glossy action button with a symbol and a caption under it. */
@Composable
fun RoundAction(symbol: String, caption: String, color: Color, onClick: () -> Unit, size: Dp = 52.dp, icon: Int? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(CircleShape).background(glossy(color)).background(sheen)
                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) Icon(painterResource(icon), contentDescription = caption, tint = Color.White, modifier = Modifier.size(size * 0.5f))
            else Text(symbol, fontSize = 22.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
        Text(caption, fontSize = 10.sp, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(top = 3.dp))
    }
}

/** A wide glossy button. */
@Composable
fun PillButton(label: String, onClick: () -> Unit, color: Color = Brand.Blue, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxWidth().height(46.dp).clip(shape).background(glossy(color)).background(sheen)
            .border(1.dp, Color.White.copy(alpha = 0.28f), shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White) }
}

/** Screen title with the oF mark. */
@Composable
fun Header(title: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Brand.Blue, Brand.Cyan))), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_stat_friday), null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        sub?.let { Text(it, fontSize = 10.sp, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center) }
    }
}

/** Centered status text in a frosted pill. */
@Composable
fun StatusPill(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

