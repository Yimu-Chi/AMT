package org.asthmamanagement.amt

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.math.BigDecimal

@Composable
internal fun CheckTrends(
    data: VisitData, maintenance: MaintenanceData?, openEvent: (String) -> Unit,
    openVisit: (String) -> Unit,
    openReading: (CheckObservation) -> Unit,
) {
    val readings = remember(data) { data.observations().flatMap { it.trendReadings() }.sortedWith(trendReadingOrder) }
    val metrics = CheckMetric.entries.filter { metric -> readings.any { it.group.metric == metric } }
    if (metrics.isEmpty()) {
        Text("录入 FeNO、血嗜酸粒细胞、IgE 或肺功能后可查看指标趋势。")
        return
    }
    var selection by rememberSaveable { mutableStateOf<CheckMetric?>(null) }
    var groupSelection by rememberSaveable { mutableStateOf<String?>(null) }
    val metric = selection?.takeIf { it in metrics } ?: metrics.first()
    val groups = readings.filter { it.group.metric == metric }.groupBy { it.group }
    val group = groups.keys.firstOrNull { it.title == groupSelection } ?: groups.keys.first()
    val series = groups.getValue(group)
    val comparison = remember(series) { checkNotNull(compareReadings(series)) }
    ChoiceChips("指标", metrics, metric, { it.label }) { selection = it; groupSelection = null }
    if (groups.size > 1) ChoiceChips("报告条件或单位", groups.keys.toList(), group, { it.title }) { groupSelection = it.title }

    val relatedVisits = series.map { it.observation.visit }.distinctBy { it.id }
    val linkedIds = relatedVisits.flatMap { data.eventsFor(it.id) }.toSet()
    val linkedEvents = maintenance?.events.orEmpty().filter { it.id in linkedIds }
    val chartDates = series.map { it.day } + relatedVisits.map { it.day } + linkedEvents.map { it.day }
    val first = chartDates.min()
    val last = chartDates.max()
    val events = maintenance?.events.orEmpty().filter { it.day in first..last }
    val visits = data.visits.filter { it.day in first..last }
    SectionCard(metric.label) {
        if (group.title.isNotBlank()) Text(group.title, style = MaterialTheme.typography.bodySmall)
        ComparisonResult("最近一次", comparison.latest, openReading)
        comparison.previous?.let { ComparisonResult("上一次可比", it, openReading) }
        val difference = comparison.difference
        val unit = if (group.unit == "%") "百分点" else group.unit
        Text(if (difference == null) "差值 · 暂无可比结果" else "差值 · ${signed(difference)} $unit".trimEnd())
        if (series.any { it.value != null }) {
            CheckTrendChart(series, visits, events, first, last, openReading)
        } else Text("报告原文见下方记录。")
    }
    if (visits.isNotEmpty() || events.isNotEmpty()) SectionCard("图中日期") {
        visits.forEach { visit ->
            TextButton(onClick = { openVisit(visit.id) }) { Text("就诊 · ${visit.title}") }
        }
        if (maintenance != null) events.forEach { event ->
            EventLink(maintenance, event) { openEvent(event.id) }
        }
    }
    SectionCard("报告记录") {
        series.asReversed().forEach { reading ->
            TextButton(onClick = { openReading(reading.observation) }) {
                Text("${reading.observation.dateLabel} · ${reading.raw}")
            }
        }
    }
}

@Composable
private fun ComparisonResult(label: String, reading: TrendReading, openVisit: (CheckObservation) -> Unit) {
    val shown = reading.value?.let { "${it.stripTrailingZeros().toPlainString()} ${reading.group.unit}".trimEnd() } ?: reading.raw
    TextButton(onClick = { openVisit(reading.observation) }) {
        Text("$label · $shown\n${reading.observation.dateLabel}")
    }
}

private fun signed(value: BigDecimal): String =
    (if (value.signum() > 0) "+" else "") + value.stripTrailingZeros().toPlainString()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckTrendChart(
    series: List<TrendReading>, visits: List<Visit>, events: List<PrescriptionEvent>, start: Long, end: Long,
    openVisit: (CheckObservation) -> Unit,
) {
    val span = (end - start).coerceAtLeast(1)
    val points = series.filter { it.value != null }
    val low = points.minOf { checkNotNull(it.value).toDouble() }
    val high = points.maxOf { checkNotNull(it.value).toDouble() }
    val primary = MaterialTheme.colorScheme.primary
    val visitColor = MaterialTheme.colorScheme.secondary
    val changeColor = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val action by rememberUpdatedState(openVisit)
    val currentPoints by rememberUpdatedState(points)
    val currentLow by rememberUpdatedState(low)
    val currentHigh by rememberUpdatedState(high)
    fun x(day: Long, width: Float, inset: Float) =
        if (start == end) width / 2 else inset + (width - inset * 2) * ((day - start).toFloat() / span)
    fun y(value: Double, upper: Double, lower: Double, height: Float, inset: Float) =
        if (upper == lower) height / 2 else height - inset - (height - inset * 2) * ((value - lower) / (upper - lower)).toFloat()
    Canvas(Modifier.fillMaxWidth().height(156.dp)
        .semantics { contentDescription = "指标趋势图。下方报告记录也可以打开就诊详情。" }
        .pointerInput(start, end) {
            detectTapGestures { tap ->
                val inset = 16.dp.toPx()
                val target = currentPoints.minByOrNull {
                    val px = x(it.day, size.width.toFloat(), inset)
                    val py = y(checkNotNull(it.value).toDouble(), currentHigh, currentLow, size.height.toFloat(), inset)
                    (tap - Offset(px, py)).getDistance()
                }
                if (target != null) {
                    val px = x(target.day, size.width.toFloat(), inset)
                    val py = y(checkNotNull(target.value).toDouble(), currentHigh, currentLow, size.height.toFloat(), inset)
                    if ((tap - Offset(px, py)).getDistance() <= 24.dp.toPx()) action(target.observation)
                }
            }
        }) {
        val inset = 16.dp.toPx()
        repeat(3) { index ->
            val py = inset + ((size.height - 2 * inset) / 2) * index
            drawLine(grid, Offset(inset, py), Offset(size.width - inset, py))
        }
        for (visit in visits) {
            val px = x(visit.day, size.width, inset)
            drawLine(visitColor, Offset(px, size.height - 6.dp.toPx()), Offset(px, size.height - 13.dp.toPx()), 2.dp.toPx())
        }
        for (event in events) {
            val px = x(event.day, size.width, inset)
            drawLine(changeColor, Offset(px, 5.dp.toPx()), Offset(px, 12.dp.toPx()), 2.dp.toPx())
        }
        var previous: Offset? = null
        for (reading in series) {
            val value = reading.value
            if (value == null) {
                previous = null
                continue
            }
            val point = Offset(x(reading.day, size.width, inset), y(value.toDouble(), high, low, size.height, inset))
            if (reading.group.canCompare) previous?.let { drawLine(primary, it, point, 1.5.dp.toPx()) }
            drawCircle(primary, 4.dp.toPx(), point)
            previous = point
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(eventDateTime(start, null), style = MaterialTheme.typography.labelSmall)
        if (end != start) Text(eventDateTime(end, null), style = MaterialTheme.typography.labelSmall)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("● 检查结果", color = primary, style = MaterialTheme.typography.labelSmall)
        if (visits.isNotEmpty()) Text("│ 下沿 · 就诊日", color = visitColor, style = MaterialTheme.typography.labelSmall)
        if (events.isNotEmpty()) Text("│ 上沿 · 处方生效日", color = changeColor, style = MaterialTheme.typography.labelSmall)
    }
}
