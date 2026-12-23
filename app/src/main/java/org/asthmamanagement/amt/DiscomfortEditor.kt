package org.asthmamanagement.amt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.time.ZoneId
import java.util.UUID

private enum class ReliefLink(val label: String) { NONE("暂不关联"), EXISTING("关联已有"), NEW("新增缓解用药") }

private data class DiscomfortDraft(
    val id: String,
    val day: Long,
    val minute: Int? = null,
    val kind: DiscomfortKind = DiscomfortKind.ASTHMA,
    val nightOf: Long? = null,
    val symptoms: Int = 0,
    val custom: String = "",
    val includeCustom: Boolean = false,
    val sleep: SleepImpact? = null,
    val woke: Boolean = false,
    val early: Boolean = false,
    val sleepNote: String = "",
    val before: String = "",
    val after: String = "",
    val suspected: String = "",
    val duration: String = "",
    val response: String = "",
    val result: String = "",
    val note: String = "",
    val danger: Boolean = false,
    val yellow: String = "",
    val red: String = "",
) : Serializable {
    fun record(reliefId: String? = null): Discomfort {
        val asthma = kind == DiscomfortKind.ASTHMA
        val sleepImpact = sleep.takeIf { nightOf != null }
        return Discomfort(
            id, kind, day, minute, nightOf, if (asthma) symptoms else 0,
            custom.trim().takeIf { !asthma || includeCustom }.orEmpty(),
            sleepImpact, sleepImpact == SleepImpact.YES && woke, sleepImpact == SleepImpact.YES && early,
            sleepNote.takeIf { nightOf != null }.orEmpty(), before, after, suspected, duration,
            response, result, note, asthma && danger, yellow.takeIf { asthma }.orEmpty(),
            red.takeIf { asthma }.orEmpty(), reliefId, System.currentTimeMillis(), ZoneId.systemDefault().id,
        )
    }
}

private fun Discomfort.asDraft() = DiscomfortDraft(
    id, day, minute, kind, nightOf, asthmaSymptoms, customSymptoms, customSymptoms.isNotBlank(),
    sleepImpact, wokeDuringNight, wokeEarly, sleepNote, before, after, suspectedTrigger,
    duration, response, result, note, danger, yellowCondition, redCondition,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscomfortEditor(
    existing: Discomfort?, today: Long, daily: DailyData, control: ControlData?, model: DailyViewModel,
    busy: Boolean, cancel: () -> Unit, saved: (Discomfort) -> Unit,
) {
    var draft by rememberSaveable {
        mutableStateOf(existing?.asDraft() ?: DiscomfortDraft(UUID.randomUUID().toString(), today, currentMinute()))
    }
    var current by rememberSaveable { mutableStateOf(existing == null) }
    var prompted by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf(if (existing?.reliefId == null) ReliefLink.NONE else ReliefLink.EXISTING) }
    var useId by rememberSaveable { mutableStateOf(existing?.reliefId) }
    var useDate by rememberSaveable { mutableStateOf(daily.use(existing?.reliefId)?.day ?: draft.day) }
    var useDraft by rememberSaveable {
        mutableStateOf(UseDraft(UUID.randomUUID().toString(), daily.canisters.singleOrNull { it.active }?.id,
            SprayKind.RELIEF, draft.day, draft.minute ?: currentMinute()))
    }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val live = current && draft.day == today
    val plan = control?.planOn(today)
    val asthma = draft.kind == DiscomfortKind.ASTHMA

    Text(if (existing == null) "记录不适" else "更正不适记录", style = MaterialTheme.typography.titleLarge)
    ChoiceChips("分类", DiscomfortKind.entries, draft.kind, { it.label }) { draft = draft.copy(kind = it) }
    DateField("实际发生日期", draft.day, today) { day ->
        draft = draft.copy(day = day, nightOf = draft.nightOf?.let { day - (draft.day - it) })
        if (day != today) current = false
        if (link == ReliefLink.NONE) useDate = day
    }
    MinuteField("实际时间（选填）", draft.minute) { draft = draft.copy(minute = it) }
    if (draft.minute != null) TextButton(onClick = { draft = draft.copy(minute = null) }) { Text("清除发生时间") }
    if (draft.day == today) CheckOption("症状正在发生", current) { current = it }

    ChoiceChips("时段", listOf(false, true), draft.nightOf != null, { if (it) "夜间" else "日间" }) {
        draft = if (it) draft.copy(nightOf = draft.day) else draft.copy(nightOf = null, sleep = null, woke = false, early = false)
    }
    val night = draft.nightOf
    if (night != null) {
        DateField("归属的入睡日", night, draft.day) { draft = draft.copy(nightOf = it) }
        if (night == draft.day) TextButton(onClick = { draft = draft.copy(nightOf = draft.day - 1) }) { Text("归入前一晚") }
        ChoiceChips("是否影响睡眠", SleepImpact.entries, draft.sleep, { it?.label.orEmpty() }) {
            draft = draft.copy(sleep = it, woke = false, early = false)
        }
        if (draft.sleep == SleepImpact.YES) {
            CheckOption("中途醒来", draft.woke) { draft = draft.copy(woke = it) }
            CheckOption("早醒", draft.early) { draft = draft.copy(early = it) }
        }
        EntryField("睡眠备注（选填）", draft.sleepNote, { draft = draft.copy(sleepNote = it) })
    }

    Text("症状", style = MaterialTheme.typography.titleMedium)
    if (asthma) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AsthmaSymptom.entries.forEach { symptom ->
                FilterChip(draft.symptoms and symptom.flag != 0,
                    onClick = { draft = draft.copy(symptoms = draft.symptoms xor symptom.flag) },
                    label = { Text(symptom.label) })
            }
            FilterChip(draft.includeCustom, onClick = { draft = draft.copy(includeCustom = !draft.includeCustom) },
                label = { Text("其他") })
        }
    }
    if (!asthma || draft.includeCustom) EntryField("自填症状", draft.custom, { draft = draft.copy(custom = it) })

    if (asthma && live) {
        ConditionChecks(draft, plan) { draft = it }
        CheckOption("喘到难以说话", draft.danger) { checked ->
            draft = draft.copy(danger = checked)
            if (checked && !prompted) {
                prompted = true
                model.showAlerts(symptomAlertReasons(draft.record(), plan))
            }
        }
    } else if (asthma && existing != null) {
        if (draft.danger) Text("已记录危险症状 · 喘到难以说话")
        if (draft.yellow.isNotBlank()) Text("已记录黄区症状条件 · ${draft.yellow}")
        if (draft.red.isNotBlank()) Text("已记录红区症状条件 · ${draft.red}")
    }

    OutlinedButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "收起补充信息" else "补充发作经过") }
    if (showDetails) {
        EntryField("发作前在做什么", draft.before, { draft = draft.copy(before = it) })
        EntryField("发作后做了什么", draft.after, { draft = draft.copy(after = it) })
        EntryField("怀疑什么诱发这次不适", draft.suspected, { draft = draft.copy(suspected = it) })
        EntryField("持续时间", draft.duration, { draft = draft.copy(duration = it) })
        EntryField("处理经过", draft.response, { draft = draft.copy(response = it) })
        EntryField("结果", draft.result, { draft = draft.copy(result = it) })
        EntryField("备注", draft.note, { draft = draft.copy(note = it) }, multiline = true)
    }

    SectionCard("关联缓解用药") {
        ChoiceChips("用药记录", ReliefLink.entries, link, { it.label }) {
            if (it == ReliefLink.NEW && link != ReliefLink.NEW && useDraft.sprays.isBlank()) {
                useDraft = useDraft.copy(day = draft.day, minute = draft.minute ?: currentMinute())
            }
            link = it
        }
        when (link) {
            ReliefLink.NONE -> if (existing?.reliefId != null) Text("解除关联会更新此条不适的用药详情，药罐流水仍保留。")
            ReliefLink.EXISTING -> {
                daily.use(useId)?.let { Text("已选 · ${daily.useLabel(it)}") }
                DateField("查找用药日期", useDate, today) { useDate = it }
                val options = daily.reliefIn(useDate..useDate)
                if (options.isEmpty()) Text("该日暂无缓解用药")
                options.forEach {
                    TextButton(onClick = { useId = it.id }) { Text(daily.useLabel(it)) }
                }
            }
            ReliefLink.NEW -> if (daily.canisters.isEmpty()) {
                Text("请先在「用药管理」新建药罐。也可先保存不适，之后再关联。")
            } else UseFields(daily, useDraft, today, allowKindChange = false) { useDraft = it }
        }
    }

    val newUse = if (link == ReliefLink.NEW) useDraft.build() else null
    val linkedId = when (link) {
        ReliefLink.NONE -> null
        ReliefLink.EXISTING -> useId
        ReliefLink.NEW -> newUse?.id
    }
    val record = draft.record(linkedId)
    val hasSymptoms = (record.symptoms.isNotEmpty() || record.yellowCondition.isNotBlank() || record.redCondition.isNotBlank()) &&
        (!asthma || !draft.includeCustom || draft.custom.isNotBlank())
    val validSleep = night == null || (draft.sleep != null && (draft.sleep != SleepImpact.YES || draft.woke || draft.early))
    val validLink = link == ReliefLink.NONE || linkedId != null
    FormButtons("保存不适记录", hasSymptoms && validSleep && validLink && !busy, cancel) {
        val alerts = if (live && !prompted) symptomAlertReasons(record, plan) else emptyList()
        model.save(record, newUse, existing != null, alerts) { saved(record) }
    }
}

@Composable
private fun ConditionChecks(draft: DiscomfortDraft, plan: ActionPlan?, update: (DiscomfortDraft) -> Unit) {
    val yellow = plan?.yellowSymptoms.orEmpty()
    val red = plan?.redSymptoms.orEmpty()
    if (yellow.isNotBlank()) {
        CheckOption("符合黄区症状条件 · $yellow", draft.yellow.isNotBlank()) {
            update(draft.copy(yellow = if (it) yellow else ""))
        }
    }
    if (red.isNotBlank()) {
        CheckOption("符合红区症状条件 · $red", draft.red.isNotBlank()) {
            update(draft.copy(red = if (it) red else ""))
        }
    }
}
