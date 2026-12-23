package org.asthmamanagement.amt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.unit.dp
import java.util.UUID

internal fun checkDateLabel(visit: Visit, check: VisitCheck) = check.sampleDay?.let {
    "采样或检查日 · ${eventDateTime(it, null)}"
} ?: "采样日未填 · 采用就诊日 ${eventDateTime(visit.day, null)}"

@Composable
internal fun CheckDetails(visit: Visit, check: VisitCheck, results: List<VisitCheckResult>, edit: () -> Unit) {
    SectionCard(check.title) {
        Text(check.status.label)
        if (check.status != CheckStatus.NOT_DONE || check.sampleDay != null) Text(checkDateLabel(visit, check))
        if (check.kind == CheckKind.FENO) {
            Text("急性加重 · ${check.exacerbation.label}")
            Text("近期全身糖皮质激素 · ${check.systemicSteroids.label}")
        }
        if (check.note.isNotBlank()) Text("备注 · ${check.note}")
        Button(onClick = edit) { Text(if (check.status == CheckStatus.PENDING) "补录检查结果" else "编辑检查") }
    }
    if (results.isNotEmpty()) {
        Text(if (check.status == CheckStatus.RECORDED) "报告结果" else "已保存的报告内容", style = MaterialTheme.typography.titleMedium)
        results.forEach { result ->
            SectionCard(result.title) {
                if (result.metric.kind == CheckKind.SPIROMETRY) Text(result.phase.label)
                Text("原值 · ${result.reported}")
                if (result.reference.isNotBlank()) Text("参考区间 · ${result.reference}")
                if (result.flag.isNotBlank()) Text("报告标记 · ${result.flag}")
                if (result.grade.isNotBlank()) Text("分级 · ${result.grade}")
                if (result.predictedPercent.isNotBlank()) Text("预计值百分比 · ${result.predictedPercent}")
                if (result.zScore.isNotBlank()) Text("z 分数 · ${result.zScore}")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CheckEditor(
    visit: Visit, existing: VisitCheck?, data: VisitData, today: Long, busy: Boolean,
    save: (VisitCheck, List<VisitCheckResult>) -> Unit,
) {
    Text(visit.title, style = MaterialTheme.typography.bodyMedium)
    val stored = existing?.let { data.resultsFor(it.id) }.orEmpty()
    var check by rememberSaveable { mutableStateOf(existing ?: VisitCheck(UUID.randomUUID().toString(), visit.id)) }
    var results by rememberSaveable { mutableStateOf<List<VisitCheckResult>>(ArrayList(stored)) }
    if (stored.isEmpty() && results.isEmpty()) ChoiceChips("检查项目", CheckKind.entries, check.kind, { it.label }) {
        check = check.copy(kind = it)
    } else Text(check.title, style = MaterialTheme.typography.titleLarge)
    if (check.kind == CheckKind.OTHER) EntryField("检查名称", check.customName, { check = check.copy(customName = it) })
    ChoiceChips("检查状态", CheckStatus.entries, check.status, { it.label }) { check = check.copy(status = it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DateField("采样或检查日（选填）", check.sampleDay, today) { check = check.copy(sampleDay = it) }
        if (check.sampleDay != null) TextButton(onClick = { check = check.copy(sampleDay = null) }) { Text("清除采样日") }
    }
    if (check.kind == CheckKind.FENO) {
        ChoiceChips("当时是否急性加重", FindingCondition.entries, check.exacerbation, { it.label }) {
            check = check.copy(exacerbation = it)
        }
        ChoiceChips("近期是否使用全身糖皮质激素", FindingCondition.entries, check.systemicSteroids, { it.label }) {
            check = check.copy(systemicSteroids = it)
        }
    }
    EntryField("检查备注（选填）", check.note, { check = check.copy(note = it) }, multiline = true)
    if (check.status == CheckStatus.RECORDED) {
        results.forEachIndexed { index, result ->
            key(result.id) {
                SectionCard(result.title.ifBlank { result.metric.label }) {
                    CheckResultFields(result) { updated ->
                        results = ArrayList(results).apply { this[index] = updated }
                    }
                    TextButton(onClick = { results = ArrayList(results.filter { it.id != result.id }) }) { Text("移除此项结果") }
                }
            }
        }
        Text("添加报告指标", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CheckMetric.entries.filter { it.kind == check.kind }.forEach { metric ->
                OutlinedButton(onClick = {
                    results = ArrayList(results + VisitCheckResult(UUID.randomUUID().toString(), check.id, results.size, metric))
                }) { Text(metric.label) }
            }
        }
    } else if (stored.isNotEmpty()) {
        Text("已保存的报告内容会保留，指标趋势只读取「已录入」的检查。", style = MaterialTheme.typography.bodySmall)
    }
    Button(enabled = !busy, onClick = {
        val revised = check.copy(customName = check.customName.trim(), note = check.note.trim())
        save(revised, results.takeIf { check.status == CheckStatus.RECORDED }.orEmpty())
    }) { Text("保存检查") }
}

@Composable
private fun CheckResultFields(result: VisitCheckResult, onChange: (VisitCheckResult) -> Unit) {
    if (result.metric == CheckMetric.OTHER || result.metric == CheckMetric.SPECIFIC_IGE) {
        val title = if (result.metric == CheckMetric.OTHER) "指标名称" else "报告中的过敏原名称"
        EntryField(title, result.subject, { onChange(result.copy(subject = it)) })
    }
    if (result.metric.kind == CheckKind.SPIROMETRY) {
        ChoiceChips("舒张阶段", SpirometryPhase.entries, result.phase, { it.label }) { onChange(result.copy(phase = it)) }
    }
    EntryField("报告原值（可填 <0.10 等原文）", result.rawValue, { onChange(result.copy(rawValue = it)) })
    EntryField("报告单位", result.unit, { onChange(result.copy(unit = it)) })
    EntryField("参考区间（选填）", result.reference, { onChange(result.copy(reference = it)) })
    EntryField("报告高低标记（选填）", result.flag, { onChange(result.copy(flag = it)) })
    EntryField("报告分级（选填）", result.grade, { onChange(result.copy(grade = it)) })
    if (result.metric.kind == CheckKind.SPIROMETRY) {
        EntryField("预计值百分比（选填）", result.predictedPercent, { onChange(result.copy(predictedPercent = it)) })
        EntryField("z 分数（选填）", result.zScore, { onChange(result.copy(zScore = it)) })
    }
}
