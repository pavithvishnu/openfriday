package app.openfriday.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Daily bars with an optional goal line; null days are left empty. */
@Composable
fun BarChart(values: List<Double?>, goal: Double? = null, modifier: Modifier = Modifier) {
    val bar = MaterialTheme.colorScheme.primary
    val met = MaterialTheme.colorScheme.tertiary
    val guide = MaterialTheme.colorScheme.outline
    Canvas(modifier.fillMaxWidth().height(110.dp)) {
        if (values.isEmpty()) return@Canvas
        val max = (values.filterNotNull() + listOfNotNull(goal)).maxOrNull()?.takeIf { it > 0 } ?: return@Canvas
        val slot = size.width / values.size
        val w = (slot * 0.7f).coerceAtMost(28.dp.toPx())
        values.forEachIndexed { i, v ->
            if (v == null || v <= 0) return@forEachIndexed
            val h = (v / max * size.height).toFloat()
            drawRoundRect(
                color = if (goal != null && v >= goal) met else bar,
                topLeft = Offset(i * slot + (slot - w) / 2, size.height - h),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 3, w / 3),
            )
        }
        if (goal != null) {
            val y = (size.height - goal / max * size.height).toFloat()
            drawLine(guide, Offset(0f, y), Offset(size.width, y), strokeWidth = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        }
    }
}

/** A line through the days that have values. */
@Composable
fun LineChart(values: List<Double?>, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(90.dp)) {
        val pts = values.mapIndexedNotNull { i, v -> v?.let { i to it } }
        if (pts.size < 2) return@Canvas
        val min = pts.minOf { it.second }
        val max = pts.maxOf { it.second }.let { if (it == min) min + 1 else it }
        val path = Path()
        pts.forEachIndexed { n, (i, v) ->
            val x = size.width * i / (values.size - 1).coerceAtLeast(1)
            val y = (size.height - (v - min) / (max - min) * size.height * 0.9 - size.height * 0.05).toFloat()
            if (n == 0) path.moveTo(x, y) else path.lineTo(x, y)
            drawCircle(line, 4f, Offset(x, y))
        }
        drawPath(path, line, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}
