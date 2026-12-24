package com.jcolle.runner.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jcolle.runner.core.ChartPoint
import com.jcolle.runner.core.DistanceUnit
import kotlin.math.roundToInt

/**
 * How [points] change over the run. Touch it to read off a value. With [lowOnTop] small values are
 * at the top, which puts fast running above slow running in a pace chart. The values between top
 * and bottom always span at least [minRange], so small wobbles don't look like mountains.
 */
@Composable
fun LineChart(
    title: String,
    points: List<ChartPoint>,
    unit: DistanceUnit,
    minRange: Double,
    lowOnTop: Boolean = false,
    format: (Double) -> String,
) {
    var touched by remember(points) { mutableStateOf<Int?>(null) }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    val low = points.minOf { it.value }
    val high = points.maxOf { it.value }
    val spare = ((minRange - (high - low)) / 2).coerceAtLeast(0.0)
    // Room for the line itself, so it never touches the edge.
    val from = low - spare
    val range = (high - low + 2 * spare).coerceAtLeast(1e-9)
    val total = points.last().distanceM

    Panel {
        Row(Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            touched?.let { points[it] }?.let {
                Text("${format(it.value)} at ${unit.distance(it.distanceM)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Column {
            Text(format(if (lowOnTop) low else high), style = small, color = quiet)
            Canvas(
                Modifier.fillMaxWidth().height(120.dp).padding(vertical = 4.dp)
                    .semantics { contentDescription = "$title along the run, from ${format(low)} to ${format(high)}" }
                    .pointerInput(points) {
                        fun pick(x: Float) {
                            touched = (x / size.width * points.lastIndex).roundToInt().coerceIn(0, points.lastIndex)
                        }
                        detectTapGestures(onPress = { pick(it.x) })
                    }
                    .pointerInput(points) {
                        detectHorizontalDragGestures { change, _ ->
                            touched = (change.position.x / size.width * points.lastIndex).roundToInt().coerceIn(0, points.lastIndex)
                            change.consume()
                        }
                    },
            ) {
                fun at(point: ChartPoint): Offset {
                    val up = ((point.value - from) / range).toFloat().let { if (lowOnTop) 1 - it else it }
                    return Offset((point.distanceM / total).toFloat() * size.width, (1 - up) * size.height)
                }
                for (i in 0..2) {
                    val y = size.height * i / 2
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val path = Path()
                points.forEachIndexed { i, point ->
                    val spot = at(point)
                    if (i == 0) path.moveTo(spot.x, spot.y) else path.lineTo(spot.x, spot.y)
                }
                val area = Path().apply {
                    addPath(path)
                    lineTo(at(points.last()).x, size.height)
                    lineTo(at(points.first()).x, size.height)
                    close()
                }
                drawPath(area, line.copy(alpha = 0.14f))
                drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                touched?.let {
                    val spot = at(points[it])
                    drawLine(quiet, Offset(spot.x, 0f), Offset(spot.x, size.height), 1.dp.toPx())
                    drawCircle(surface, 7.dp.toPx(), spot)
                    drawCircle(line, 5.dp.toPx(), spot)
                }
            }
            Text(format(if (lowOnTop) high else low), style = small, color = quiet)
        }
        Row {
            Text("Start", Modifier.weight(1f), style = small, color = quiet)
            Text(unit.distance(total), style = small, color = quiet)
        }
    }
}
