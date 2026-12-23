package org.asthmamanagement.amt

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal enum class ReadingMode { NONE, CURRENT, HISTORY, EDIT }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TodayReadings(data: ControlData, today: Long, open: (ReadingMode) -> Unit) {
    SectionCard("今日峰流速") {
        val readings = data.readingsOn(today)
        for (slot in Slot.entries) {
            val reading = readings.firstOrNull { it.slot == slot }
            Text("${slot.label}间 · ${reading?.let { "${it.value} L/min" } ?: "未填写"}")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { open(ReadingMode.CURRENT) }) { Text("记峰流速") }
            OutlinedButton(onClick = { open(ReadingMode.HISTORY) }) { Text("补录历史") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlScreen(
    data: ControlData, today: Long, model: ControlViewModel, busy: Boolean,
    mode: ReadingMode, daily: DailyData?, maintenance: MaintenanceData?, visits: VisitData?,
    openEvent: (String) -> Unit, openVisit: (String) -> Unit, openJournal: () -> Unit,
    setMode: (ReadingMode) -> Unit,
) {
    var chartEnd by rememberSaveable(today) { mutableStateOf(today) }
    var selectedDay by rememberSaveable(today) { mutableStateOf(today) }
    var slot by rememberSaveable { mutableStateOf<Slot?>(null) }
    if (mode != ReadingMode.NONE) {
        ReadingEditor(data, model, today, busy, mode, selectedDay, slot) { setMode(ReadingMode.NONE) }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { setMode(ReadingMode.CURRENT) }) { Text("本次测量") }
        OutlinedButton(onClick = { setMode(ReadingMode.HISTORY) }) { Text("补录历史") }
    }
    SectionCard("峰流速趋势 · 最近 30 天") {
        DateField("图表截至", chartEnd, today) {
            chartEnd = it
            selectedDay = it
        }
        if (chartEnd != today) TextButton(onClick = { chartEnd = today; selectedDay = today }) { Text("回到今天") }
        val events = maintenance?.events.orEmpty().filter { it.day in chartEnd - 29..chartEnd }
        val chartVisits = visits?.visits.orEmpty().filter { it.day in chartEnd - 29..chartEnd }
        PefChart(data, chartEnd, selectedDay, events.map { it.day }.toSet(), chartVisits.map { it.day }.toSet()) {
            selectedDay = it
        }
        if (maintenance != null) {
            events.filter { it.day == selectedDay }.forEach { event ->
                EventLink(maintenance, event) { openEvent(event.id) }
            }
        }
        chartVisits.filter { it.day == selectedDay }.forEach { visit ->
            TextButton(onClick = { openVisit(visit.id) }) { Text("就诊 · ${visit.title}") }
        }
    }
    DateField("查看日期", selectedDay, today) {
        selectedDay = it
        if (it !in chartEnd - 29..chartEnd) chartEnd = it
    }
    DayDetails(data, selectedDay) {
        slot = it
        setMode(ReadingMode.EDIT)
    }
    VariationDetails(data, selectedDay)
    if (daily != null) {
        val period = selectedDay - 6..selectedDay
        val relief = daily.reliefIn(period)
        SectionCard("同期哮喘症状与缓解用药 · 7 天") {
            DiscomfortStatistics(summarizeDiscomfort(daily.symptomsIn(DiscomfortKind.ASTHMA, period)))
            TextButton(onClick = openJournal) { Text("查看不适记录") }
            Text("缓解用药 ${relief.size} 次 · 共 ${relief.sumOf { it.sprays.toLong() }} 喷")
            relief.forEach { Text(daily.useLabel(it), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayDetails(data: ControlData, day: Long, edit: (Slot) -> Unit) {
    val plan = data.planOn(day)
    SectionCard("当日读数") {
        if (plan == null) {
            Text("分区 · 待设置")
        } else {
            Text("黄线 ${plan.yellowLine.displayNumber()} · 红线 ${plan.redLine.displayNumber()} L/min")
        }
        for (slot in Slot.entries) {
            val reading = data.readingsOn(day).firstOrNull { it.slot == slot }
            if (reading == null) {
                Text("${slot.label}间 · 缺测")
                continue
            }
            val zone = plan?.zone(reading.value) ?: Zone.UNSET
            Text("${slot.label}间 · ${reading.value} L/min · ${zone.label}", color = zoneColor(zone))
            Text(listOfNotNull(timeLabel(reading.minuteOfDay), reading.instrument.label).joinToString(" · "))
            val prediction = data.prediction(day, reading.instrument)
            if (prediction == null) {
                Text("暂无预测值")
            } else {
                Text("人群预测值 ${prediction.roundedValue} L/min")
                Text("中华医学会肺功能检查指南 · ${prediction.age} 周岁 · ${prediction.height} cm",
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { edit(slot) }) { Text("更正或删除${slot.label}间读数") }
        }
    }
}

@Composable
private fun VariationDetails(data: ControlData, day: Long) {
    SectionCard("变异率") {
        for (window in Window.entries) {
            val result = data.variation(day, window)
            val rule = data.planOn(day)?.let { plan ->
                data.rulesFor(plan.day).firstOrNull { it.window == window && it.isApplicable(result) }
            }
            val grade = if (window == Window.WEEK) data.weekGrade(day, result) else WeekGrade.NOT_APPLICABLE
            val threshold = rule?.threshold?.toBigDecimal() ?: weekThreshold.takeIf {
                grade == WeekGrade.NORMAL || grade == WeekGrade.HIGH
            }
            val number = result.average?.displayPercent(threshold) ?: if (window == Window.DAY) "缺测" else "数据不足"
            val coverage = if (window == Window.DAY) "" else " · ${result.coverageText}"
            Text("${window.label}变异率 · $number$coverage")
            if (grade != WeekGrade.NOT_APPLICABLE) Text(grade.label, color = if (grade == WeekGrade.HIGH) zoneColor(Zone.YELLOW) else MaterialTheme.colorScheme.onSurfaceVariant)
            if (grade == WeekGrade.HIGH) Text(windowDescription(day, result, weekThreshold))
            if (rule?.matches(result) == true) {
                Text("${rule.level.title} · ${rule.comparison.label} ${rule.threshold}%")
                if (rule.action.isNotBlank()) Text(rule.action)
            }
        }
        VariationChart(data, day)
    }
}

@Composable
private fun ReadingEditor(
    data: ControlData,
    model: ControlViewModel,
    today: Long,
    busy: Boolean,
    mode: ReadingMode,
    selectedDay: Long,
    selectedSlot: Slot?,
    close: () -> Unit,
) {
    val current = mode == ReadingMode.CURRENT
    val editing = mode == ReadingMode.EDIT
    var day by rememberSaveable { mutableStateOf(if (editing) selectedDay else if (current) today else today - 1) }
    var slot by rememberSaveable {
        val default = if (LocalTime.now().hour < 12) Slot.MORNING else Slot.EVENING
        mutableStateOf(if (editing) selectedSlot ?: default else default)
    }
    Text(when (mode) {
        ReadingMode.CURRENT -> "本次测量"
        ReadingMode.HISTORY -> "补录历史"
        else -> "更正读数"
    }, style = MaterialTheme.typography.titleLarge)
    if (current || editing) Text("${LocalDate.ofEpochDay(if (current) today else day)} · ${slot.label}间")
    else DateField("测量日期", day, today) { day = it }
    if (!editing) ChoiceChips("测量时段", Slot.entries, slot, { "${it.label}间" }) { slot = it }
    val actualDay = if (current) today else day
    key(actualDay, slot) {
        val existing = data.readingsOn(actualDay).firstOrNull { it.slot == slot }
        ReadingFields(data.profile.instrument, existing, actualDay, slot, model, current, editing, busy, close)
    }
}

@Composable
private fun ReadingFields(
    defaultInstrument: Instrument, existing: PefReading?, day: Long, slot: Slot,
    model: ControlViewModel, current: Boolean, editing: Boolean, busy: Boolean, close: () -> Unit,
) {
    var value by rememberSaveable { mutableStateOf(if (current) "" else existing?.value?.toString().orEmpty()) }
    var instrument by rememberSaveable { mutableStateOf(if (current) defaultInstrument else existing?.instrument ?: defaultInstrument) }
    var minute by rememberSaveable {
        val now = LocalTime.now()
        mutableStateOf(if (current) now.hour * 60 + now.minute else existing?.minuteOfDay)
    }
    var delete by rememberSaveable { mutableStateOf(false) }
    var replace by rememberSaveable { mutableStateOf(false) }
    val valueNumber = value.trim().toIntOrNull()?.takeIf { it > 0 }
    val context = LocalContext.current
    val save: () -> Unit = {
        valueNumber?.let { model.save(ReadingInput(day, slot, it, instrument, minute, current), close) }
    }
    Text("每个时段测三次，填最高值。尽量使用同一台峰流速仪。")
    EntryField("峰流速 (L/min)", value, { value = it }, KeyboardType.Number)
    ChoiceChips("本次仪器", Instrument.entries, instrument, { it.label }) { instrument = it }
    TextButton(onClick = {
        val initial = minute ?: 0
        TimePickerDialog(context, { _, hour, min -> minute = hour * 60 + min }, initial / 60, initial % 60, true).show()
    }) { Text("测量时间 · ${timeLabel(minute) ?: "未知"}") }
    if (minute != null) TextButton(onClick = { minute = null }) { Text("清除测量时间") }
    if (existing != null && !editing) Text("所选日期和时段已有读数 ${existing.value} L/min")
    FormButtons("保存读数", valueNumber != null && !busy, close) {
        if (existing != null && !editing) replace = true else save()
    }
    if (editing && existing != null) TextButton(onClick = { delete = true }, enabled = !busy) { Text("删除此读数") }
    if (replace) AlertDialog(
        onDismissRequest = { replace = false },
        title = { Text("更正所选时段？") },
        text = { Text("此时段只保留一个有效读数。") },
        confirmButton = { TextButton(onClick = { replace = false; save() }) { Text("确认更正") } },
        dismissButton = { TextButton(onClick = { replace = false }) { Text("返回") } },
    )
    if (delete) AlertDialog(
        onDismissRequest = { delete = false },
        title = { Text("删除${slot.label}间读数？") },
        text = { Text("日、周、月覆盖率会重新计算。") },
        confirmButton = { TextButton(onClick = { delete = false; model.delete(day, slot, close) }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text("取消") } },
    )
}

private fun timeLabel(minute: Int?): String? =
    minute?.let { LocalTime.of(it / 60, it % 60).format(DateTimeFormatter.ofPattern("HH:mm")) }

@Composable
internal fun ControlAlerts(reasons: List<AlertReason>, close: () -> Unit) {
    val top = reasons.firstOrNull() ?: return
    AlertDialog(
        onDismissRequest = close,
        title = { Text(top.level.title) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (top.level == AlertLevel.URGENT) Text("请立即寻求紧急医疗帮助。")
                for (reason in reasons) {
                    Text(reason.reason)
                    if (reason.action.isNotBlank()) Text(reason.action)
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}
