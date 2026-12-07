package fr.zukan.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** One line of a chart: dated values, oldest first. */
data class ChartSeries(val name: String, val points: List<Pair<LocalDate, Double>>)

/** Where the lines lie: first and last day, lowest and highest value (a flat line gets
 * some room above and below). Null without any point. */
data class ChartBounds(val start: LocalDate, val end: LocalDate, val low: Double, val high: Double) {
    val days get() = maxOf(1L, end.toEpochDay() - start.toEpochDay())

    /** 0..1 across, 0..1 up. */
    fun x(date: LocalDate) = (date.toEpochDay() - start.toEpochDay()).toFloat() / days
    fun y(value: Double) = ((value - low) / (high - low)).toFloat()

    companion object {
        fun of(series: List<ChartSeries>): ChartBounds? {
            val points = series.flatMap { it.points }
            if (points.isEmpty()) return null
            var low = points.minOf { it.second }
            var high = points.maxOf { it.second }
            if (high - low < 1e-9) {
                val room = maxOf(1.0, kotlin.math.abs(high) * 0.1)
                low -= room
                high += room
            }
            return ChartBounds(points.minOf { it.first }, points.maxOf { it.first }, low, high)
        }
    }
}

/** Colors of the lines, readable on paper and chocolate. */
private val SERIES_COLORS = listOf(Color(0xFFD9A21B), Color(0xFF4C8BF5), Color(0xFFE0533D), Color(0xFF3DA35D), Color(0xFF9C6ADE))

/** Value lines over time (price history, collection value): highest and lowest value on
 * the left, first and last day below, a legend when there are several lines. */
@Composable
fun LineChart(series: List<ChartSeries>, currency: String?, modifier: Modifier = Modifier, description: String = "") {
    val shown = series.filter { it.points.isNotEmpty() }
    val bounds = ChartBounds.of(shown) ?: return
    val grid = MaterialTheme.colorScheme.outline
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(money(bounds.high.toString(), currency), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = description }) {
            val w = size.width
            val h = size.height
            for (i in 0..2) {
                val y = h * i / 2f
                drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            shown.forEachIndexed { index, s ->
                val color = SERIES_COLORS[index % SERIES_COLORS.size]
                val path = Path()
                s.points.forEachIndexed { i, (date, value) ->
                    val p = Offset(bounds.x(date) * w, h - bounds.y(value) * h)
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                if (s.points.size == 1) {
                    val (date, value) = s.points.first()
                    drawCircle(color, 4.dp.toPx(), Offset(bounds.x(date) * w, h - bounds.y(value) * h))
                } else {
                    drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(money(bounds.low.toString(), currency), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(bounds.start.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(bounds.end.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (shown.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                shown.forEachIndexed { index, s ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(SERIES_COLORS[index % SERIES_COLORS.size]))
                        Text(s.name, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Horizontal bar per share (Finance breakdowns): label, value, bar of its part of the total. */
@Composable
fun ShareBars(rows: List<Triple<String, String, Double>>, modifier: Modifier = Modifier) {
    val max = rows.maxOfOrNull { it.third }?.takeIf { it > 0 } ?: return
    val bar = MaterialTheme.colorScheme.primaryContainer
    val track = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (label, value, amount) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                    drawRoundRect(
                        bar,
                        size = size.copy(width = size.width * (amount / max).toFloat()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                    )
                }
            }
        }
    }
}
