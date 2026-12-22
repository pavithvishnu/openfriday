package app.openfriday.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Friday's tile colours: bright, saturated fills that read well with white text. */
object TileColors {
    val Blue = Color(0xFF3466E8)
    val Purple = Color(0xFFA455C9)
    val Green = Color(0xFF3E9B4F)
    val Teal = Color(0xFF0E7C68)
    val Orange = Color(0xFFE5793A)
    val Pink = Color(0xFFD24C7E)
    val Indigo = Color(0xFF4C4FC9)
    // Deep enough that white text on it reads in both themes.
    val Gold = Color(0xFFA86B0A)
    val Red = Color(0xFFD9534F)
    val Sky = Color(0xFF1E88C8)
}

/**
 * A rounded tile. With [color] it is a colour-filled tile with white text and our own ring artwork in the
 * corner; without it, a dark card. [art] is drawn large and faded in the top-right.
 */
@Composable
fun Tile(
    modifier: Modifier = Modifier,
    title: String? = null,
    color: Color? = null,
    art: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    minHeight: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.isDark()
    val fg = if (color != null) Color.White else scheme.onSurface
    val shape = RoundedCornerShape(28.dp)
    // Colour tiles: a glossy fill, lighter at the top with a soft sheen. Plain tiles: frosted glass over the backdrop.
    val fill: Brush = if (color != null) Brush.verticalGradient(listOf(color.lift(0.16f), color, color.dim(0.14f)))
        else Brush.verticalGradient(listOf(glass(dark).lift(if (dark) 0.04f else 0f), glass(dark)))
    Surface(
        modifier = modifier.heightIn(min = minHeight).let { if (onClick != null) it.clip(shape).clickable(onClick = onClick) else it },
        shape = shape,
        color = Color.Transparent,
        contentColor = fg,
        border = androidx.compose.foundation.BorderStroke(1.dp, Brush.verticalGradient(listOf(if (color != null) Color.White.copy(alpha = 0.28f) else if (dark) Color.White.copy(alpha = 0.12f) else Color(0x1A111827), if (color != null || dark) Color.White.copy(alpha = 0.02f) else Color(0x0F111827)))),
    ) {
        Box(Modifier.background(fill, shape)) {
            if (color != null) Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 0.45f to Color.Transparent), shape))
            if (art != null && color != null) TileArt(Modifier.align(Alignment.TopEnd))
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
                val icon = if (color != null) art else null
                if (title != null || icon != null) {
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title ?: "", style = MaterialTheme.typography.titleSmall, color = fg.copy(alpha = if (color != null) 0.92f else 0.85f),
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (icon != null) TileIcon(icon)
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                }
                content()
            }
        }
    }
}

/** Frosted card colour: lets the backdrop glow through a little. */
fun glass(dark: Boolean) = if (dark) Color(0xFF1B2433).copy(alpha = 0.78f) else Color.White.copy(alpha = 0.94f)
fun androidx.compose.material3.ColorScheme.isDark() = (onSurface.red + onSurface.green + onSurface.blue) > 1.5f
fun Color.lift(f: Float) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)
fun Color.dim(f: Float) = Color(red * (1 - f), green * (1 - f), blue * (1 - f), alpha)

/** The whole-app backdrop: deep ocean blue fading to night, with a warm glow on the left (light mode: soft sky to sand). */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.isDark()
    Canvas(modifier.fillMaxSize()) {
        if (dark) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF173A5A), Color(0xFF0F2238), Color(0xFF0A111C), Color(0xFF080B12))))
            drawRect(Brush.radialGradient(listOf(Color(0xFFB7772A).copy(alpha = 0.30f), Color.Transparent), center = Offset(0f, size.height * 0.42f), radius = size.width * 0.9f))
            drawRect(Brush.radialGradient(listOf(Color(0xFF2E6FB0).copy(alpha = 0.22f), Color.Transparent), center = Offset(size.width, size.height * 0.08f), radius = size.width * 0.8f))
        } else {
            drawRect(Brush.verticalGradient(listOf(Color(0xFFC9DCF4), Color(0xFFDDE7F4), Color(0xFFEDF1F7), Color(0xFFF3EFE8))))
            drawRect(Brush.radialGradient(listOf(Color(0xFFFFC98A).copy(alpha = 0.28f), Color.Transparent), center = Offset(0f, size.height * 0.45f), radius = size.width * 0.9f))
        }
    }
}

/** Space the floating tab bar takes at the bottom of tab screens; lists add it so their end can scroll clear of the bar. */
val LocalBarInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** A labelled shortcut for [ShortcutRail]. */
class Shortcut(val label: String, val icon: ImageVector, val color: Color, val selected: Boolean = false, val onClick: () -> Unit)

/** Glass pill holding round, glossy shortcut icons with small labels. */
@Composable
fun ShortcutRail(items: List<Shortcut>, modifier: Modifier = Modifier) {
    // Samsung Health-style category bar: a frosted pill of plain outline icons; the current page sits on a lighter rounded square.
    val dark = MaterialTheme.colorScheme.isDark()
    val fg = MaterialTheme.colorScheme.onSurface
    Surface(shape = RoundedCornerShape(30.dp), color = glass(dark).copy(alpha = if (dark) 0.55f else 0.85f), modifier = modifier.fillMaxWidth(),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.10f) else Color(0x14111827))) {
        LazyRow(Modifier.padding(vertical = 4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(items) { _, it ->
                Box(
                    Modifier.size(width = 60.dp, height = 40.dp).clip(RoundedCornerShape(20.dp))
                        .background(if (it.selected) fg.copy(alpha = if (dark) 0.14f else 0.08f) else Color.Transparent)
                        .clickable(onClickLabel = it.label, onClick = it.onClick)
                        .semantics { contentDescription = it.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(it.icon, null, tint = fg.copy(alpha = if (it.selected) 1f else 0.85f), modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** Concentric rings with a bright icon in the middle: Friday's own corner artwork for colour tiles. */
@Composable
private fun TileArt(modifier: Modifier) {
    // Faint rings tucked into the corner, mostly outside the tile, so they never sit under text.
    Canvas(modifier.size(120.dp).offset(x = 48.dp, y = (-48).dp)) {
        listOf(0.98f, 0.72f, 0.46f).forEachIndexed { i, r ->
            drawCircle(Color.White.copy(alpha = 0.05f + i * 0.025f), radius = size.minDimension / 2 * r)
        }
    }
}

/** Small glossy icon disc that sits at the end of a colour tile's title row. */
@Composable
private fun TileIcon(icon: ImageVector) {
    Box(
        Modifier.size(34.dp).clip(CircleShape)
            .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.16f)))),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(19.dp), tint = Color.White) }
}

/** Two tiles side by side with equal height. */
@Composable
fun TileRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** Big number and a smaller caption, for tiles. */
@Composable
fun TileValue(value: String, caption: String? = null, big: Boolean = true) {
    Text(value, style = if (big) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    if (caption != null) Text(caption, style = MaterialTheme.typography.bodyMedium, color = androidx.compose.material3.LocalContentColor.current.copy(alpha = 0.8f))
}

/** A thin rounded progress bar for use on tiles. */
@Composable
fun TileBar(fraction: Float, color: Color, track: Color = Color.White.copy(alpha = 0.18f), modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(5.dp)).background(color))
    }
}

/** A ring gauge (budget used, steps to goal). */
@Composable
fun Ring(fraction: Float, color: Color, modifier: Modifier = Modifier, stroke: Dp = 12.dp, track: Color = Color.White.copy(alpha = 0.18f), center: @Composable BoxScope.() -> Unit = {}) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val d = size.minDimension - w
            val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
            drawArc(track, -90f, 360f, false, tl, Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
            drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
        }
        center()
    }
}

/** The pill row of category icons at the top of a page; the selected one sits on a lighter pill. */
@Composable
fun CategoryRail(items: List<Pair<ImageVector, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(50), color = glass(scheme.isDark()), modifier = modifier.fillMaxWidth()) {
        LazyRow(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(items) { i, (icon, label) ->
                val on = i == selected
                Box(
                    Modifier.size(width = 58.dp, height = 46.dp).clip(RoundedCornerShape(50))
                        .background(if (on) scheme.surfaceContainerHighest else Color.Transparent)
                        .clickable(onClickLabel = label) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, label, Modifier.size(24.dp), tint = if (on) scheme.onSurface else scheme.onSurfaceVariant) }
            }
        }
    }
}

/** One UI-style settings group: rounded card holding rows, thin dividers between them, a small header above. */
@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp))
        val dark = MaterialTheme.colorScheme.isDark()
        Surface(shape = RoundedCornerShape(26.dp), color = glass(dark), modifier = Modifier.fillMaxWidth(),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.08f) else Color(0x14111827))) {
            val scheme = MaterialTheme.colorScheme
            // ListItems paint colorScheme.surface; make it clear so rows sit on the glass card.
            MaterialTheme(colorScheme = scheme.copy(surface = Color.Transparent)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalOnCard provides true) {
                    Column(Modifier.padding(vertical = 6.dp), content = content)
                }
            }
        }
    }
}

@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
