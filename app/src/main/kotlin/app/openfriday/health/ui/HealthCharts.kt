package app.openfriday.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val tipFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** X-axis labels: weekday initials for a week, a date every week for longer ranges. */
@Composable
private fun AxisLabels(dates: List<LocalDate>) {
    if (dates.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        dates.forEachIndexed { i, d ->
            val show = dates.size <= 7 || i % 7 == (dates.size - 1) % 7
            Text(
                if (!show) "" else if (dates.size <= 7) d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH).take(3) else "${d.dayOfMonth}/${d.monthValue}",
                modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Daily bars with an optional dashed goal line. Days at goal are solid, days below are paler.
 * Tap a bar to see its value. Null days are left empty.
 */
@Composable
fun BarChart(values: List<Double?>, dates: List<LocalDate>, goal: Double?, format: (Double) -> String, modifier: Modifier = Modifier) {
    val bar = MaterialTheme.colorScheme.primary
    val guide = MaterialTheme.colorScheme.outline
    val today = LocalDate.now()
    var selected by remember(values) { mutableStateOf(values.indexOfLast { it != null }) }
    Column(modifier) {
        val sel = selected.takeIf { it in values.indices }
        Text(
            sel?.let { i -> values[i]?.let { v -> "${if (dates[i] == today) "Today" else dates[i].format(tipFmt)}: ${format(v)}" } } ?: " ",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        )
        Canvas(
            Modifier.fillMaxWidth().height(120.dp).padding(top = 6.dp).pointerInput(values) {
                detectTapGestures { o -> selected = (o.x / (size.width / values.size.coerceAtLeast(1))).toInt().coerceIn(0, values.size - 1) }
            },
        ) {
            if (values.isEmpty()) return@Canvas
            val max = (values.filterNotNull() + listOfNotNull(goal)).maxOrNull()?.takeIf { it > 0 }?.times(1.08) ?: return@Canvas
            val slot = size.width / values.size
            val w = (slot * 0.62f).coerceAtMost(26.dp.toPx())
            values.forEachIndexed { i, v ->
                if (v == null || v <= 0) return@forEachIndexed
                val h = (v / max * size.height).toFloat().coerceAtLeast(4f)
                val met = goal == null || v >= goal
                drawRoundRect(
                    color = bar.copy(alpha = when { i == selected -> 1f; met -> 0.85f; else -> 0.4f }),
                    topLeft = Offset(i * slot + (slot - w) / 2, size.height - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(w / 2.5f, w / 2.5f),
                )
            }
            if (goal != null) {
                val y = (size.height - goal / max * size.height).toFloat()
                drawLine(guide, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
            }
        }
        AxisLabels(dates)
    }
}

/** A line through the days that have values; tap to read a day. */
@Composable
fun LineChart(values: List<Double?>, dates: List<LocalDate>, format: (Double) -> String, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    var selected by remember(values) { mutableStateOf(values.indexOfLast { it != null }) }
    Column(modifier) {
        val sel = selected.takeIf { it in values.indices }
        Text(sel?.let { i -> values[i]?.let { v -> "${dates[i].format(tipFmt)}: ${format(v)}" } } ?: " ",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Canvas(
            Modifier.fillMaxWidth().height(100.dp).padding(top = 6.dp).pointerInput(values) {
                detectTapGestures { o ->
                    val i = (o.x / size.width * (values.size - 1)).let { kotlin.math.round(it).toInt() }.coerceIn(0, values.size - 1)
                    selected = (0 until values.size).filter { values[it] != null }.minByOrNull { kotlin.math.abs(it - i) } ?: i
                }
            },
        ) {
            val pts = values.mapIndexedNotNull { i, v -> v?.let { i to it } }
            if (pts.size < 2) return@Canvas
            val min = pts.minOf { it.second }
            val max = pts.maxOf { it.second }.let { if (it == min) min + 1 else it }
            val path = Path()
            pts.forEachIndexed { n, (i, v) ->
                val x = size.width * i / (values.size - 1).coerceAtLeast(1)
                val y = (size.height - (v - min) / (max - min) * size.height * 0.85 - size.height * 0.075).toFloat()
                if (n == 0) path.moveTo(x, y) else path.lineTo(x, y)
                drawCircle(if (i == selected) line else line.copy(alpha = 0.6f), if (i == selected) 8f else 4f, Offset(x, y))
            }
            drawPath(path, line, style = Stroke(width = 4f, cap = StrokeCap.Round))
        }
        AxisLabels(dates)
    }
}

/** A progress ring for the Today card. */
@Composable
fun Ring(progress: Float, colour: Color, modifier: Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier) {
        val stroke = size.minDimension * 0.12f
        val inset = stroke / 2
        val s = Size(size.width - stroke, size.height - stroke)
        drawArc(track, -90f, 360f, false, Offset(inset, inset), s, style = Stroke(stroke, cap = StrokeCap.Round))
        drawArc(colour, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(inset, inset), s, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}
