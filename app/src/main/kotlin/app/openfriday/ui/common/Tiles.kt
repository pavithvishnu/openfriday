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
    val Gold = Color(0xFFC9942B)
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
    val bg = color ?: scheme.surfaceContainer
    val fg = if (color != null) Color.White else scheme.onSurface
    Surface(
        modifier = modifier.heightIn(min = minHeight).let { if (onClick != null) it.clip(RoundedCornerShape(28.dp)).clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(28.dp),
        color = bg,
        contentColor = fg,
    ) {
        Box {
            if (art != null && color != null) TileArt(art, Modifier.align(Alignment.TopEnd))
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                if (title != null) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = fg.copy(alpha = if (color != null) 0.92f else 0.85f),
                        fontWeight = FontWeight.Medium, modifier = Modifier.padding(end = if (art != null && color != null) 64.dp else 0.dp))
                    androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
                }
                content()
            }
        }
    }
}

/** Concentric rings with a bright icon in the middle: Friday's own corner artwork for colour tiles. */
@Composable
private fun TileArt(icon: ImageVector, modifier: Modifier) {
    Box(modifier.size(124.dp).offset(x = 22.dp, y = (-18).dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            listOf(0.98f, 0.76f, 0.54f).forEachIndexed { i, r ->
                drawCircle(Color.White.copy(alpha = 0.07f + i * 0.03f), radius = size.minDimension / 2 * r)
            }
        }
        Box(
            Modifier.size(46.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.18f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(26.dp), tint = Color.White) }
    }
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
    Surface(shape = RoundedCornerShape(50), color = scheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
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
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            val scheme = MaterialTheme.colorScheme
            // ListItems paint colorScheme.surface; make that the group colour so rows sit on the card.
            MaterialTheme(colorScheme = scheme.copy(surface = scheme.surfaceContainer)) {
                Column(Modifier.padding(vertical = 6.dp), content = content)
            }
        }
    }
}

@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
