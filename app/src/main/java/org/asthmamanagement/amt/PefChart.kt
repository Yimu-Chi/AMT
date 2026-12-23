package org.asthmamanagement.amt

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun zoneColor(zone: Zone): Color {
    val dark = isSystemInDarkTheme()
    return when (zone) {
        Zone.GREEN -> if (dark) Color(0xFF91DAB1) else Color(0xFF176C48)
        Zone.YELLOW -> if (dark) Color(0xFFFFC86B) else Color(0xFF855500)
        Zone.RED -> if (dark) Color(0xFFFFB2AA) else Color(0xFFA02829)
        Zone.UNSET -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private const val CHART_DAYS = 30

private data class ChartDay(
    val day: Long, val readings: List<PefReading>, val plan: ActionPlan?, val prediction: Prediction?,
)

@Composable
internal fun PefChart(
    data: ControlData, end: Long, selected: Long, changeDays: Set<Long>, visitDays: Set<Long>, onDay: (Long) -> Unit,
) {
    val start = end - CHART_DAYS + 1
    val days = remember(data, end) {
        (start..end).map { day ->
            val readings = data.readingsOn(day)
            ChartDay(day, readings, data.planOn(day), data.predictionOnChart(day))
        }
    }
    if (days.none { it.readings.isNotEmpty() }) Text("此期间暂无峰流速读数")
    val scale = remember(days) {
        val max = days.maxOf { day ->
            maxOf(day.readings.maxOfOrNull { it.value }?.toFloat() ?: 0f,
                day.plan?.yellowLine?.toFloat() ?: 0f, day.prediction?.value?.toFloat() ?: 0f)
        }
        maxOf(100f, ceil(max / 100f) * 100f)
    }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val selectedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val normal = zoneColor(Zone.UNSET)
    val yellow = zoneColor(Zone.YELLOW)
    val red = zoneColor(Zone.RED)
    val green = zoneColor(Zone.GREEN)
    val changeColor = MaterialTheme.colorScheme.tertiary
    val visitColor = MaterialTheme.colorScheme.secondary
    val onDayUpdated = rememberUpdatedState(onDay)
    Text("L/min · 0–${scale.toBigDecimal().displayNumber()}", style = MaterialTheme.typography.labelSmall)
    Canvas(
        Modifier.fillMaxWidth().height(170.dp)
            .semantics { contentDescription = "最近 30 天峰流速图，选中 ${LocalDate.ofEpochDay(selected)}" }
            .pointerInput(start) {
                detectTapGestures { touch ->
                    val inset = 8.dp.toPx()
                    val index = (((touch.x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)) *
                        (CHART_DAYS - 1)).roundToInt().coerceIn(0, CHART_DAYS - 1)
                    onDayUpdated.value(start + index)
                }
            },
    ) {
        val plot = Plot(size, scale, 8.dp.toPx())
        drawGrid(plot, grid)
        if (selected in start..end) {
            val x = plot.x((selected - start).toInt())
            drawLine(selectedColor, Offset(x, plot.y(scale)), Offset(x, plot.y(0f)), 2.dp.toPx())
        }

        drawStepLine(plot, days.map { it.plan?.yellowLine?.toFloat() }, yellow)
        drawStepLine(plot, days.map { it.plan?.redLine?.toFloat() }, red)
        drawSeries(plot, days.map { it.prediction?.value?.toFloat() }, normal, dashed = true, isolatedPoints = true)

        for ((index, day) in days.withIndex()) {
            if (day.day in changeDays) {
                val x = plot.x(index)
                val y = plot.y(scale)
                drawLine(changeColor, Offset(x, y), Offset(x, y + 9.dp.toPx()), 2.dp.toPx())
                drawCircle(changeColor, 3.dp.toPx(), Offset(x, y))
            }
            if (day.day in visitDays) {
                val x = plot.x(index)
                val y = plot.y(0f)
                drawLine(visitColor, Offset(x, y), Offset(x, y - 9.dp.toPx()), 2.dp.toPx())
                drawRect(visitColor, Offset(x - 3.dp.toPx(), y - 3.dp.toPx()), Size(6.dp.toPx(), 6.dp.toPx()))
            }
            for (reading in day.readings) {
                val pointX = plot.x(index) + if (reading.slot == Slot.MORNING) -2.dp.toPx() else 2.dp.toPx()
                val offset = Offset(pointX, plot.y(reading.value.toFloat()))
                val color = when (day.plan?.zone(reading.value) ?: Zone.UNSET) {
                    Zone.GREEN -> green
                    Zone.YELLOW -> yellow
                    Zone.RED -> red
                    Zone.UNSET -> normal
                }
                val radius = if (day.day == selected) 4.dp.toPx() else 3.dp.toPx()
                if (reading.slot == Slot.MORNING) drawCircle(color, radius, offset)
                else drawPath(Path().apply {
                    moveTo(offset.x, offset.y - radius)
                    lineTo(offset.x + radius, offset.y)
                    lineTo(offset.x, offset.y + radius)
                    lineTo(offset.x - radius, offset.y)
                    close()
                }, color)
            }
        }
    }
    ChartDates(start, end)
    Text("● 早间    ◆ 晚间", style = MaterialTheme.typography.labelSmall)
    if (changeDays.isNotEmpty()) Text("● 处方变化 · 点选日期查看", color = changeColor, style = MaterialTheme.typography.labelSmall)
    if (visitDays.isNotEmpty()) Text("■ 就诊 · 点选日期查看", color = visitColor, style = MaterialTheme.typography.labelSmall)
    if (days.any { it.plan != null }) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("━ 黄线", color = yellow, style = MaterialTheme.typography.labelSmall)
        Text("━ 红线", color = red, style = MaterialTheme.typography.labelSmall)
    }
    if (days.any { it.prediction != null }) {
        val prediction = days.firstOrNull { it.day == selected }?.prediction
        val label = prediction?.let { " · 所选日期 ${it.roundedValue} L/min" }.orEmpty()
        Text("┄ 人群预测值$label", color = normal, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun VariationChart(data: ControlData, end: Long) {
    val series = remember(data, end) {
        Window.entries.map { window ->
            (end - CHART_DAYS + 1..end).map { day -> data.variation(day, window).average?.toFloat() }
        }
    }
    if (series.all { points -> points.all { it == null } }) return
    val scale = maxOf(10f, ceil((series.flatten().filterNotNull().maxOrNull() ?: 0f) / 10f) * 10f)
    val colors = listOf(MaterialTheme.colorScheme.primary, zoneColor(Zone.YELLOW), MaterialTheme.colorScheme.onSurfaceVariant)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Text("变异率趋势 · % · 0–${scale.toInt()}", style = MaterialTheme.typography.labelSmall)
    Canvas(Modifier.fillMaxWidth().height(100.dp).semantics { contentDescription = "截至所选日期的日、周、月变异率趋势图" }) {
        val plot = Plot(size, scale, 8.dp.toPx())
        drawGrid(plot, grid)
        series.forEachIndexed { index, points ->
            drawSeries(plot, points, colors[index], dashed = index == 2, isolatedPoints = true)
        }
    }
    ChartDates(end - CHART_DAYS + 1, end)
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("━ 日", color = colors[0], style = MaterialTheme.typography.labelSmall)
        Text("━ 周", color = colors[1], style = MaterialTheme.typography.labelSmall)
        Text("┄ 月", color = colors[2], style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ChartDates(start: Long, end: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(LocalDate.ofEpochDay(start).toString(), style = MaterialTheme.typography.labelSmall)
        Text(LocalDate.ofEpochDay(end).toString(), style = MaterialTheme.typography.labelSmall)
    }
}

private class Plot(val size: Size, val scale: Float, val inset: Float) {
    fun x(index: Int): Float = inset + index * (size.width - 2 * inset) / (CHART_DAYS - 1)
    fun y(value: Float): Float = size.height - inset - value / scale * (size.height - 2 * inset)
}

private fun DrawScope.drawGrid(plot: Plot, color: Color) {
    for (division in 0..4) {
        val y = plot.y(plot.scale * division / 4)
        drawLine(color, Offset(plot.x(0), y), Offset(plot.x(CHART_DAYS - 1), y), 1.dp.toPx())
    }
}

private fun DrawScope.drawStepLine(plot: Plot, values: List<Float?>, color: Color) {
    for ((index, value) in values.withIndex()) {
        if (value == null) continue
        val x = plot.x(index)
        val left = if (index == 0) x else (plot.x(index - 1) + x) / 2
        val right = if (index == CHART_DAYS - 1) x else (plot.x(index + 1) + x) / 2
        val y = plot.y(value)
        drawLine(color, Offset(left, y), Offset(right, y), 1.5.dp.toPx())
        values.getOrNull(index + 1)?.takeIf { it != value }?.let { next ->
            drawLine(color, Offset(right, y), Offset(right, plot.y(next)), 1.5.dp.toPx())
        }
    }
}

private fun DrawScope.drawSeries(plot: Plot, values: List<Float?>, color: Color, dashed: Boolean, isolatedPoints: Boolean) {
    val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
    for ((index, value) in values.withIndex()) {
        if (value == null) continue
        val point = Offset(plot.x(index), plot.y(value))
        val next = values.getOrNull(index + 1)
        if (next != null) drawLine(color, point, Offset(plot.x(index + 1), plot.y(next)), 1.5.dp.toPx(), pathEffect = effect)
        else if (isolatedPoints && values.getOrNull(index - 1) == null) drawCircle(color, 2.5.dp.toPx(), point)
    }
}
