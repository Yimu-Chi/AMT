package org.asthmamanagement.amt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.util.UUID

internal enum class VisitPage { LIST, DETAILS, EDITOR, CHECK, CHECK_EDITOR, TRENDS, DISCOMFORTS }

internal data class VisitRoute(
    val page: VisitPage = VisitPage.LIST,
    val visitId: String? = null,
    val checkId: String? = null,
    val fromTrends: Boolean = false,
) : Serializable {
    fun parent(): VisitRoute = when (page) {
        VisitPage.EDITOR, VisitPage.DISCOMFORTS -> visitId?.let { copy(page = VisitPage.DETAILS) } ?: VisitRoute()
        VisitPage.CHECK_EDITOR -> copy(page = if (checkId == null) VisitPage.DETAILS else VisitPage.CHECK)
        VisitPage.CHECK -> copy(page = VisitPage.DETAILS, checkId = null)
        VisitPage.DETAILS -> VisitRoute(if (fromTrends) VisitPage.TRENDS else VisitPage.LIST)
        else -> VisitRoute()
    }
}

@Composable
internal fun VisitScreen(
    route: VisitRoute, data: VisitData, daily: DailyData?, maintenance: MaintenanceData?, today: Long,
    model: VisitViewModel, busy: Boolean, navigate: (VisitRoute) -> Unit, openEvent: (String) -> Unit,
    openDiscomfort: (String) -> Unit,
) {
    val visit = data.visit(route.visitId)
    val check = data.check(route.checkId)
    when (route.page) {
        VisitPage.LIST -> VisitTimeline(data, today, navigate)
        VisitPage.EDITOR -> if (route.visitId == null || visit != null) key(route.visitId) {
            VisitEditor(visit, today, data, maintenance, busy) { revised, links ->
                model.save(revised, links) { navigate(route.copy(page = VisitPage.DETAILS, visitId = revised.id)) }
            }
        }
        VisitPage.DETAILS -> if (visit != null) VisitDetails(
            visit, data, daily, maintenance, route, navigate, openEvent, openDiscomfort,
        )
        VisitPage.CHECK -> if (visit != null && check != null) {
            Text(visit.title, style = MaterialTheme.typography.bodyMedium)
            CheckDetails(visit, check, data.resultsFor(check.id)) { navigate(route.copy(page = VisitPage.CHECK_EDITOR)) }
        }
        VisitPage.CHECK_EDITOR -> if (visit != null && (route.checkId == null || check != null)) key(route.checkId) {
            CheckEditor(visit, check, data, today, busy) { revised, results ->
                model.save(revised, results) { navigate(route.copy(page = VisitPage.CHECK, checkId = revised.id)) }
            }
        }
        VisitPage.TRENDS -> CheckTrends(data, maintenance, openEvent, openVisit = { id ->
            navigate(VisitRoute(VisitPage.DETAILS, id, fromTrends = true))
        }) { observation ->
            navigate(VisitRoute(VisitPage.DETAILS, observation.visit.id, observation.check.id, fromTrends = true))
        }
        VisitPage.DISCOMFORTS -> if (visit != null && daily != null) {
            VisitDiscomforts(visit, data, daily, model, busy)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisitTimeline(data: VisitData, today: Long, navigate: (VisitRoute) -> Unit) {
    var filter by rememberSaveable { mutableStateOf<VisitType?>(null) }
    var from by rememberSaveable { mutableStateOf<Long?>(null) }
    var through by rememberSaveable { mutableStateOf<Long?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { navigate(VisitRoute(VisitPage.EDITOR)) }) { Text("记录就诊") }
        OutlinedButton(onClick = { navigate(VisitRoute(VisitPage.TRENDS)) }) { Text("指标趋势") }
    }
    SectionCard("就诊时间轴") {
        ChoiceChips("类型", listOf(null) + VisitType.entries, filter, { it?.label ?: "全部" }) { filter = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DateField("起始日", from, through ?: today) { from = it }
            DateField("截至日", through, today) {
                if (from?.let { start -> it < start } == true) from = it
                through = it
            }
            if (from != null || through != null) TextButton(onClick = { from = null; through = null }) { Text("清除日期筛选") }
        }
    }
    val matches = data.visits.filter { visit ->
        (filter == null || visit.type == filter) && (from?.let { visit.day >= it } ?: true) &&
            (through?.let { visit.day <= it } ?: true)
    }
    if (matches.isEmpty()) Text(if (data.visits.isEmpty()) "暂无就诊记录" else "所选范围没有就诊记录")
    matches.forEach { visit ->
        Card(onClick = { navigate(VisitRoute(VisitPage.DETAILS, visit.id)) }, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.ListItem(
                headlineContent = { Text(visit.title, color = visitColor(visit.type)) },
                supportingContent = {
                    val summary = "${data.checksFor(visit.id).size} 项检查 · 处方 ${visit.prescriptionStatus.label}"
                    Text(listOf(visit.facility, summary).filter { it.isNotBlank() }.joinToString("\n"))
                },
            )
        }
    }
}

@Composable
private fun visitColor(type: VisitType): Color {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    return when (type) {
        VisitType.FOLLOW_UP -> if (dark) Color(0xFFA8CAFF) else Color(0xFF255C9C)
        VisitType.CLINIC -> if (dark) Color(0xFFDBBCFF) else Color(0xFF68459F)
        VisitType.EMERGENCY -> if (dark) Color(0xFFFFBC90) else Color(0xFF934507)
        VisitType.INPATIENT -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
private fun VisitEditor(
    existing: Visit?, today: Long, data: VisitData, maintenance: MaintenanceData?, busy: Boolean,
    save: (Visit, List<String>) -> Unit,
) {
    var visit by rememberSaveable { mutableStateOf(existing ?: Visit(UUID.randomUUID().toString(), today)) }
    var links by rememberSaveable { mutableStateOf<List<String>>(ArrayList(data.eventsFor(visit.id))) }
    var confirmUnlink by rememberSaveable { mutableStateOf(false) }
    DateField("就诊日期", visit.day, today) { visit = visit.copy(day = it) }
    ChoiceChips("就诊类型", VisitType.entries, visit.type, { it.label }) { visit = visit.copy(type = it) }
    SectionCard("就诊原因（选填）") {
        VisitReason.entries.forEach { reason ->
            CheckOption(reason.label, visit.reasons and reason.bit != 0) { selected ->
                val reasons = if (selected) visit.reasons or reason.bit else visit.reasons and reason.bit.inv()
                visit = visit.copy(reasons = reasons)
            }
        }
        EntryField("原因补充", visit.reasonNote, { visit = visit.copy(reasonNote = it) })
    }
    EntryField("医院（选填）", visit.hospital, { visit = visit.copy(hospital = it) })
    EntryField("科室（选填）", visit.department, { visit = visit.copy(department = it) })
    EntryField("医生结论（选填）", visit.conclusion, { visit = visit.copy(conclusion = it) }, multiline = true)
    DateField("下次复查日（选填）", visit.nextDay) { visit = visit.copy(nextDay = it) }
    if (visit.nextDay != null) TextButton(onClick = { visit = visit.copy(nextDay = null) }) { Text("清除复查日") }
    EntryField("备注（选填）", visit.note, { visit = visit.copy(note = it) }, multiline = true)
    ChoiceChips("处方状态", VisitPrescriptionStatus.entries, visit.prescriptionStatus, { it.label }) {
        visit = visit.copy(prescriptionStatus = it)
    }
    if (visit.prescriptionStatus == VisitPrescriptionStatus.CHANGED) {
        SectionCard("关联处方变化") {
            val events = maintenance?.events.orEmpty().filter { event ->
                data.forEvent(event.id)?.id.let { it == null || it == visit.id }
            }
            if (events.isEmpty()) Text("暂无可关联项。可选「待补录」先保存就诊。")
            events.forEach { event ->
                CheckOption("${eventDateTime(event.day, null)} · ${eventDrugNames(maintenance, event.id)}", event.id in links) { selected ->
                    links = ArrayList(if (selected) links + event.id else links - event.id)
                }
            }
        }
    }
    val eventIds = links.takeIf { visit.prescriptionStatus == VisitPrescriptionStatus.CHANGED }.orEmpty()
    val nextValid = visit.nextDay?.let { it >= visit.day } ?: true
    if (!nextValid) Text("下次复查日期须在本次就诊当天或之后。", color = MaterialTheme.colorScheme.error)
    val hasRequiredLink = eventIds.isNotEmpty() || visit.prescriptionStatus != VisitPrescriptionStatus.CHANGED
    val revised = visit.copy(
        hospital = visit.hospital.trim(), department = visit.department.trim(),
        reasonNote = visit.reasonNote.trim(), conclusion = visit.conclusion.trim(), note = visit.note.trim(),
    )
    Button(enabled = !busy && nextValid && hasRequiredLink, onClick = {
        if (data.eventsFor(visit.id).any { it !in eventIds }) confirmUnlink = true
        else save(revised, eventIds)
    }) { Text("保存就诊") }
    if (confirmUnlink) AlertDialog(
        onDismissRequest = { confirmUnlink = false },
        title = { Text("解除处方关联？") },
        text = { Text("这次保存会移除所取消的链接。处方变化仍可在用药管理中查看。") },
        confirmButton = { TextButton(onClick = { confirmUnlink = false; save(revised, eventIds) }) { Text("确认保存") } },
        dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("返回修改") } },
    )
}

internal fun eventDrugNames(data: MaintenanceData?, eventId: String): String =
    data?.eventChanges(eventId).orEmpty().flatMap { change ->
        listOfNotNull(data?.prescription(change.beforeId)?.name, data?.prescription(change.afterId)?.name)
    }.distinct().joinToString("、").ifBlank { "处方变化" }

@Composable
private fun VisitDetails(
    visit: Visit, data: VisitData, daily: DailyData?, maintenance: MaintenanceData?, route: VisitRoute,
    navigate: (VisitRoute) -> Unit, openEvent: (String) -> Unit, openDiscomfort: (String) -> Unit,
) {
    SectionCard(visit.title) {
        if (visit.facility.isNotBlank()) Text(visit.facility)
        val reasons = VisitReason.entries.filter { visit.reasons and it.bit != 0 }.joinToString("、") { it.label }
        if (reasons.isNotBlank()) Text("原因 · $reasons")
        if (visit.reasonNote.isNotBlank()) Text("原因补充 · ${visit.reasonNote}")
        if (visit.conclusion.isNotBlank()) Text("医生结论 · ${visit.conclusion}")
        visit.nextDay?.let { Text("下次复查 · ${eventDateTime(it, null)}") }
        if (visit.note.isNotBlank()) Text("备注 · ${visit.note}")
        TextButton(onClick = { navigate(route.copy(page = VisitPage.EDITOR)) }) { Text("编辑就诊") }
    }
    SectionCard("检查") {
        val checks = data.checksFor(visit.id).sortedWith(
            compareByDescending<VisitCheck> { it.id == route.checkId }.thenByDescending { it.sampleDay ?: visit.day },
        )
        if (checks.isEmpty()) Text("暂无检查")
        checks.forEach { check ->
            TextButton(onClick = { navigate(route.copy(page = VisitPage.CHECK, checkId = check.id)) }) {
                val selected = if (route.fromTrends && route.checkId == check.id) "图中测点 · " else ""
                Text("$selected${check.title} · ${check.status.label}\n${checkDateLabel(visit, check)}")
            }
        }
        Button(onClick = { navigate(route.copy(page = VisitPage.CHECK_EDITOR, checkId = null)) }) { Text("添加检查") }
    }
    SectionCard("处方 · ${visit.prescriptionStatus.label}") {
        maintenance?.events.orEmpty().filter { it.id in data.eventsFor(visit.id) }.forEach { event ->
            EventLink(requireNotNull(maintenance), event) { openEvent(event.id) }
        }
        if (visit.prescriptionStatus == VisitPrescriptionStatus.PENDING) {
            TextButton(onClick = { navigate(route.copy(page = VisitPage.EDITOR)) }) { Text("补录处方状态或关联调整") }
        }
    }
    SectionCard("关联不适") {
        val records = daily?.records.orEmpty().filter { it.id in data.discomfortsFor(visit.id) }
        if (records.isEmpty()) Text("未关联")
        records.forEach { record ->
            TextButton(onClick = { openDiscomfort(record.id) }) { Text(discomfortLinkLabel(record)) }
        }
        if (daily != null) TextButton(onClick = { navigate(route.copy(page = VisitPage.DISCOMFORTS)) }) { Text("管理关联") }
    }
}

internal fun discomfortLinkLabel(record: Discomfort) =
    "${eventDateTime(record.day, record.minute)} · ${record.symptoms.joinToString("、").ifBlank { record.kind.label }}"

@Composable
private fun VisitDiscomforts(visit: Visit, data: VisitData, daily: DailyData, model: VisitViewModel, busy: Boolean) {
    SectionCard("关联不适 · ${visit.title}") {
        val records = daily.records.filter { record ->
            data.forDiscomfort(record.id)?.id.let { it == null || it == visit.id }
        }
        if (records.isEmpty()) Text("暂无可关联的不适记录。可在日常记录中新建。")
        records.forEach { record ->
            val linked = data.forDiscomfort(record.id)?.id == visit.id
            TextButton(enabled = !busy, onClick = { model.linkDiscomfort(record.id, visit.id.takeUnless { linked }) {} }) {
                Text("${if (linked) "解除关联" else "关联"} · ${discomfortLinkLabel(record)}")
            }
        }
        Text("解除关联后，不适与就诊仍可分别查看。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun ChooseDiscomfortVisit(
    visits: VisitData, current: Visit?, busy: Boolean, select: (String?) -> Unit, close: () -> Unit,
) {
    AlertDialog(onDismissRequest = close, title = { Text("关联就诊") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (visits.visits.isEmpty()) Text("暂无就诊记录。可在「就诊与复查」中新建。")
            visits.visits.forEach { visit ->
                TextButton(enabled = !busy && visit.id != current?.id, onClick = { select(visit.id) }) {
                    Text("${visit.title}${if (visit.id == current?.id) " · 已关联" else ""}")
                }
            }
            if (current != null) TextButton(enabled = !busy, onClick = { select(null) }) { Text("解除关联") }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}
