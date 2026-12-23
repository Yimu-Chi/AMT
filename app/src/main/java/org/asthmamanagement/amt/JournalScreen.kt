package org.asthmamanagement.amt

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth

internal enum class JournalPage { LIST, DETAILS, EDITOR }

internal data class JournalRoute(val page: JournalPage = JournalPage.LIST, val recordId: String? = null) : Serializable

@Composable
internal fun JournalScreen(
    data: DailyData, control: ControlData?, model: DailyViewModel, route: JournalRoute,
    today: Long, busy: Boolean, navigate: (JournalRoute) -> Unit, openUse: (SprayUse) -> Unit, back: () -> Unit,
    linkedVisit: Visit?, openVisit: (String) -> Unit, chooseVisit: ((String) -> Unit)?,
) {
    val record = data.records.firstOrNull { it.id == route.recordId }
    when (route.page) {
        JournalPage.EDITOR -> DiscomfortEditor(record, today, data, control, model, busy, back) {
            navigate(JournalRoute(JournalPage.DETAILS, it.id))
        }
        JournalPage.DETAILS -> if (record != null) {
            DiscomfortDetails(record, data, openUse) { navigate(JournalRoute(JournalPage.EDITOR, record.id)) }
            SectionCard("关联就诊") {
                if (linkedVisit == null) Text("未关联")
                else TextButton(onClick = { openVisit(linkedVisit.id) }) { Text(linkedVisit.title) }
                if (chooseVisit != null) TextButton(onClick = { chooseVisit(record.id) }) {
                    Text(if (linkedVisit == null) "关联已有就诊" else "更改或解除关联")
                }
            }
        }
        JournalPage.LIST -> JournalList(data, today, navigate)
    }
}

@Composable
private fun JournalList(data: DailyData, today: Long, navigate: (JournalRoute) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(DiscomfortKind.ASTHMA) }
    var monthStart by rememberSaveable { mutableStateOf(YearMonth.from(LocalDate.ofEpochDay(today)).atDay(1).toEpochDay()) }
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val month = YearMonth.from(LocalDate.ofEpochDay(monthStart))
    val thisMonth = YearMonth.from(LocalDate.ofEpochDay(today))
    val records = data.symptomsIn(kind, monthStart..month.atEndOfMonth().toEpochDay())
    val byDay = records.groupingBy { it.statisticsDay }.eachCount()
    Button(onClick = { navigate(JournalRoute(JournalPage.EDITOR)) }) { Text("记录不适") }
    ChoiceChips("筛选", DiscomfortKind.entries, kind, { it.label }) { kind = it }
    SectionCard("日历") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { monthStart = month.minusMonths(1).atDay(1).toEpochDay(); selectedDay = null }) { Text("上月") }
            Text("${month.year} 年 ${month.monthValue} 月")
            TextButton(
                onClick = { monthStart = month.plusMonths(1).atDay(1).toEpochDay(); selectedDay = null },
                enabled = month < thisMonth,
            ) { Text("下月") }
        }
        MonthGrid(month, byDay, selectedDay, today) { selectedDay = it }
        if (selectedDay == null) Text("带圆点的日期有记录。夜间按入睡日归档。", style = MaterialTheme.typography.bodySmall)
        else TextButton(onClick = { selectedDay = null }) { Text("查看整月") }
    }
    val selected = selectedDay
    val shown = if (selected == null) records else records.filter { it.statisticsDay == selected }
    SectionCard(if (selected == null) "本月记录" else eventDateTime(selected, null)) {
        if (shown.isEmpty()) Text("未记录")
        shown.forEach { entry ->
            val symptoms = entry.symptoms.joinToString("、").ifBlank { "行动计划症状条件" }
            TextButton(onClick = { navigate(JournalRoute(JournalPage.DETAILS, entry.id)) }) {
                val period = if (entry.nightOf == null) "日间" else "夜间"
                Text("${eventDateTime(entry.day, entry.minute)} · $period\n$symptoms")
            }
        }
    }
    SectionCard(if (selected == null) "本月统计" else "所选日期统计") {
        DiscomfortStatistics(summarizeDiscomfort(shown))
    }
}

@Composable
private fun MonthGrid(month: YearMonth, counts: Map<Long, Int>, selection: Long?, today: Long, choose: (Long) -> Unit) {
    val start = month.atDay(1)
    val offset = start.dayOfWeek.value - 1
    val palette = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        listOf("一", "二", "三", "四", "五", "六", "日").forEach {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Text(it) }
        }
    }
    repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { index ->
                val number = week * 7 + index - offset + 1
                if (number !in 1..month.lengthOfMonth()) {
                    Spacer(Modifier.weight(1f).height(42.dp))
                } else {
                    val day = month.atDay(number).toEpochDay()
                    val count = counts[day] ?: 0
                    val description = "${month.monthValue}月${number}日，${if (count > 0) "$count 条记录" else "未记录"}"
                    val selected = day == selection
                    Column(
                        Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (selected) palette.primaryContainer else palette.surface)
                            .semantics { contentDescription = description }
                            .clickable(enabled = day <= today, role = Role.Button) { choose(day) },
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(number.toString(), color = if (day == today) palette.primary else palette.onSurface)
                        if (count > 0) Text("•", color = palette.primary, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscomfortStatistics(summary: DiscomfortSummary) {
    Text("日间 · ${summary.daytime.events} 次 · ${summary.daytime.dates} 天")
    val daytimeSymptoms = summary.daytime.symptoms.entries.joinToString(" · ") { "${it.key} ${it.value} 次" }
    if (daytimeSymptoms.isNotBlank()) Text(daytimeSymptoms, style = MaterialTheme.typography.bodySmall)
    Text("夜间 · ${summary.nighttime.events} 次 · ${summary.nighttime.dates} 晚")
    val nightSymptoms = summary.nighttime.symptoms.entries.joinToString(" · ") { "${it.key} ${it.value} 次" }
    if (nightSymptoms.isNotBlank()) Text(nightSymptoms, style = MaterialTheme.typography.bodySmall)
    Text("睡眠受影响 ${summary.affectedNights} 晚 · 不确定 ${summary.uncertainNights} 晚")
    Text("中途醒来 ${summary.wakingNights} 晚 · 早醒 ${summary.earlyNights} 晚")
}

@Composable
private fun DiscomfortDetails(record: Discomfort, data: DailyData, openUse: (SprayUse) -> Unit, edit: () -> Unit) {
    SectionCard(record.kind.label) {
        Text("实际发生 · ${eventDateTime(record.day, record.minute)}")
        Text(if (record.nightOf == null) "时段 · 日间" else "夜间 · 归属 ${eventDateTime(record.nightOf, null)} 晚")
        if (record.symptoms.isNotEmpty()) Text("症状 · ${record.symptoms.joinToString("、")}")
        if (record.redCondition.isNotBlank()) Text("红区症状条件 · ${record.redCondition}")
        if (record.yellowCondition.isNotBlank()) Text("黄区症状条件 · ${record.yellowCondition}")
        record.sleepImpact?.let { Text(it.label) }
        if (record.wokeDuringNight || record.wokeEarly) {
            Text(listOfNotNull("中途醒来".takeIf { record.wokeDuringNight }, "早醒".takeIf { record.wokeEarly }).joinToString(" · "))
        }
        val details = listOf(
            "睡眠备注" to record.sleepNote, "发作前活动" to record.before, "发作后活动" to record.after,
            "疑似诱因" to record.suspectedTrigger, "持续时间" to record.duration, "处理经过" to record.response,
            "结果" to record.result, "备注" to record.note,
        )
        details.forEach { (label, text) -> if (text.isNotBlank()) Text("$label · $text") }
        Button(onClick = edit) { Text("更正或改类") }
    }
    SectionCard("关联缓解用药") {
        val use = data.use(record.reliefId)
        if (use == null) Text("未关联")
        else TextButton(onClick = { openUse(use) }) { Text(data.useLabel(use)) }
    }
}
