package org.asthmamanagement.amt

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal enum class MaintenancePage { PLAN, DOSES, HISTORY, CHANGE, SETTINGS, DOSE }

internal data class MaintenanceRoute(
    val page: MaintenancePage,
    val dose: DoseKey? = null,
    val day: Long? = null,
) : Serializable

@Composable
internal fun MaintenanceOverview(data: MaintenanceData, today: Long, open: (MaintenanceRoute) -> Unit) {
    SectionCard("维持用药") {
        val active = data.on(today)
        if (active.isEmpty()) Text("今天暂无生效的维持处方")
        active.forEach { Text("${it.name} · ${it.doseText} · 每日 ${data.slotsFor(it.id).size} 次") }
        Button(
            onClick = { open(MaintenanceRoute(MaintenancePage.CHANGE)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("记录处方变化") }
        val actions = listOf(
            MaintenancePage.PLAN to "按日期查处方",
            MaintenancePage.HISTORY to "处方变化历史",
            MaintenancePage.DOSES to "打卡历史",
            MaintenancePage.SETTINGS to "用药提醒设置",
        )
        actions.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (page, label) ->
                    OutlinedButton(onClick = { open(MaintenanceRoute(page)) }, modifier = Modifier.weight(1f)) {
                        Text(label, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TodayDoses(data: MaintenanceData, day: Long, now: Instant, open: (DoseKey) -> Unit) {
    SectionCard("今日维持用药") {
        val doses = data.dosesOn(day)
        if (doses.isEmpty()) Text("暂无计划剂次")
        doses.forEach { DoseRow(it, now, open) }
    }
}

@Composable
private fun DoseRow(dose: PlannedDose, now: Instant, open: (DoseKey) -> Unit) {
    TextButton(onClick = { open(dose.key) }) {
        Text("${dose.prescription.name} · ${dose.prescription.doseText}\n" +
            "${dose.slot.label} · ${dose.minute?.let(::clockText) ?: "未设时刻"} · " +
            dose.state(now, ZoneId.systemDefault()) + if (dose.archived) " · 原处方打卡" else "")
    }
}

@Composable
internal fun MaintenanceScreen(
    data: MaintenanceData, model: MaintenanceViewModel, route: MaintenanceRoute, today: Long, now: Instant,
    busy: Boolean, access: ReminderAccess, open: (MaintenanceRoute) -> Unit,
    showEvent: (String) -> Unit, back: () -> Unit,
) {
    when (route.page) {
        MaintenancePage.PLAN -> {
            var day by rememberSaveable { mutableLongStateOf(route.day ?: today) }
            DateField("处方日期", day) { day = it }
            val plans = data.on(day)
            if (plans.isEmpty()) Text("这天没有生效的维持处方")
            plans.forEach { rx ->
                SectionCard(rx.name) { PrescriptionSummary(rx, data, day) }
            }
        }
        MaintenancePage.DOSES -> {
            DateField("打卡日期", route.day ?: today, today) { open(route.copy(day = it)) }
            val doses = data.dosesOn(route.day ?: today)
            if (doses.isEmpty()) Text("所选日期没有剂次")
            doses.forEach {
                DoseRow(it, now) { dose -> open(MaintenanceRoute(MaintenancePage.DOSE, dose, route.day ?: today)) }
            }
        }
        MaintenancePage.HISTORY -> {
            if (data.events.isEmpty()) Text("暂无处方变化")
            data.events.forEach { EventLink(data, it) { showEvent(it.id) } }
        }
        MaintenancePage.CHANGE -> PrescriptionEditor(data, model, today, busy) {
            open(MaintenanceRoute(MaintenancePage.HISTORY))
        }
        MaintenancePage.SETTINGS -> ReminderSettings(data, model, today, now, busy, access)
        MaintenancePage.DOSE -> {
            val dose = route.dose?.let(data::dose)
            if (dose == null) Text("该剂次已取消。请回到用药管理查看处方。")
            else DoseEditor(dose, model, today, now, busy, back)
        }
    }
}

@Composable
private fun PrescriptionSummary(rx: Prescription, data: MaintenanceData, day: Long, originalTimes: Boolean = false) {
    Text("${rx.form} · ${rx.strength} · 每次 ${rx.doseText}")
    Text(rx.interval)
    val slots = data.slotsFor(rx.id)
    Text("每日 ${slots.size} 次 · " + slots.joinToString("、") { slot ->
        val minute = if (originalTimes) slot.minute else data.timeOn(slot, day)
        minute?.let { "${slot.label} ${clockText(it)}" } ?: slot.label
    })
    if (rx.instructions.isNotBlank()) Text(rx.instructions)
}

@Composable
internal fun EventLink(data: MaintenanceData, event: PrescriptionEvent, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        val names = data.eventChanges(event.id).flatMap { revision ->
            listOfNotNull(data.prescription(revision.beforeId)?.name, data.prescription(revision.afterId)?.name)
        }.distinct()
        Text("${LocalDate.ofEpochDay(event.day)} · ${names.joinToString("、")}")
    }
}

@Composable
internal fun PrescriptionEventDetails(
    data: MaintenanceData, event: PrescriptionEvent, visit: Visit?, openVisit: (String) -> Unit, close: () -> Unit,
) {
    AlertDialog(onDismissRequest = close, title = { Text("处方变化 · ${LocalDate.ofEpochDay(event.day)}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(event.reasons)
                if (event.note.isNotBlank()) Text(event.note)
                data.eventChanges(event.id).forEach { revision ->
                    data.prescription(revision.beforeId)?.let { before ->
                        Text("调整前 · ${before.name}", style = MaterialTheme.typography.titleSmall)
                        PrescriptionSummary(before.copy(stopDay = revision.previousStop), data, event.day)
                        Text("本次调整后，旧版自 ${revision.revisedStop?.let(LocalDate::ofEpochDay)} 起停用")
                    }
                    data.prescription(revision.afterId)?.let { after ->
                        Text("调整后 · ${after.name}", style = MaterialTheme.typography.titleSmall)
                        PrescriptionSummary(after.copy(stopDay = revision.afterStop), data, after.startDay, originalTimes = true)
                    } ?: Text("调整后 · 停用")
                }
                if (visit != null) TextButton(onClick = { openVisit(visit.id) }) { Text("关联就诊 · ${visit.title}") }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("关闭") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrescriptionEditor(data: MaintenanceData, model: MaintenanceViewModel, today: Long, busy: Boolean, done: () -> Unit) {
    val id = rememberSaveable { UUID.randomUUID().toString() }
    var day by rememberSaveable { mutableLongStateOf(today) }
    var selectedReasons by rememberSaveable { mutableStateOf<List<PrescriptionReason>>(arrayListOf(PrescriptionReason.UNKNOWN)) }
    var note by rememberSaveable { mutableStateOf("") }
    var drafts by rememberSaveable { mutableStateOf<List<PrescriptionDraft>>(arrayListOf()) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<Pair<PrescriptionChangeInput, List<PrescriptionRevision>>?>(null) }
    DateField("实际生效日", day) { day = it }
    Text("已有处方可更换、调整或停用。一次可提交多种药物。")
    data.on(day).filter { rx -> drafts.none { it.beforeId == rx.id } }.forEach { rx ->
        OutlinedButton(onClick = {
            drafts = ArrayList(drafts + PrescriptionDraft(
                UUID.randomUUID().toString(), rx.id, name = rx.name, form = rx.form, strength = rx.strength,
                amount = rx.amount, unit = rx.unit, stopDay = rx.stopDay, instructions = rx.instructions,
                slots = data.slotsFor(rx.id).map { SlotDraft(it.id, it.label, data.timeOn(it, day), it.reminder) },
            ))
        }) { Text("调整或停用 ${rx.name}") }
    }
    OutlinedButton(onClick = {
        drafts = ArrayList(drafts + PrescriptionDraft(UUID.randomUUID().toString(),
            slots = listOf(SlotDraft(UUID.randomUUID().toString()))))
    }) { Text("新增维持药") }

    drafts.forEachIndexed { index, draft ->
        key(draft.id) {
            SectionCard(if (draft.beforeId == null) "新增处方" else "调整 ${data.prescription(draft.beforeId)?.name.orEmpty()}") {
                PrescriptionFields(draft, day) { changed ->
                    drafts = ArrayList(drafts).apply { this[index] = changed }
                }
                TextButton(onClick = { drafts = ArrayList(drafts.filter { it.id != draft.id }) }) { Text("移除此项") }
            }
        }
    }
    if (drafts.isNotEmpty()) {
        Text("变化原因（可多选）", style = MaterialTheme.typography.titleSmall)
        PrescriptionReason.entries.forEach { reason ->
            CheckOption(reason.label, reason in selectedReasons) { checked ->
                selectedReasons = ArrayList(if (!checked) selectedReasons - reason
                    else if (reason == PrescriptionReason.UNKNOWN) listOf(reason)
                    else (selectedReasons - PrescriptionReason.UNKNOWN) + reason)
            }
        }
        EntryField("变化说明（选填）", note, { note = it }, multiline = true)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = !busy, onClick = {
            val input = PrescriptionChangeInput(id, day, selectedReasons.toSet(), note, drafts.toList())
            try {
                confirmation = input to data.preview(input)
                error = null
            } catch (exception: IllegalArgumentException) {
                error = exception.message
            }
        }) { Text("预览处方变化") }
    }

    confirmation?.let { (input, revisions) ->
        AlertDialog(
            onDismissRequest = { if (!busy) confirmation = null },
            title = { Text("确认 ${LocalDate.ofEpochDay(input.day)} 的处方变化") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    revisions.forEach { revision ->
                        revision.before?.let { before ->
                            Text("原处方 · ${before.name} · ${before.doseText}\n${before.interval}")
                            Text("调整后，原版自 ${LocalDate.ofEpochDay(input.day)} 起停用")
                        }
                        revision.after?.let { after ->
                            Text("新版 · ${after.name} · ${after.doseText}\n${after.interval}")
                            Text(revision.slots.joinToString("、") { slot ->
                                slot.minute?.let { "${slot.label} ${clockText(it)}" } ?: slot.label
                            })
                        }
                    }
                    if (input.day <= today && revisions.any { it.before != null }) {
                        Text("原版已确认的打卡仍可按原日期查看。受影响的待打卡剂次按调整后的处方显示。")
                    }
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                confirmation = null
                model.save(input, revisions, done)
            }) { Text("确认保存") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmation = null }) { Text("返回修改") } },
        )
    }
}

@Composable
private fun PrescriptionFields(draft: PrescriptionDraft, day: Long, change: (PrescriptionDraft) -> Unit) {
    if (draft.beforeId != null) CheckOption("自生效日起停用", draft.stop) { change(draft.copy(stop = it)) }
    if (draft.stop) return
    EntryField("药名", draft.name, { change(draft.copy(name = it)) })
    EntryField("剂型", draft.form, { change(draft.copy(form = it)) })
    EntryField("规格", draft.strength, { change(draft.copy(strength = it)) })
    EntryField("单次用量", draft.amount, { change(draft.copy(amount = it)) }, KeyboardType.Decimal)
    EntryField("用量单位", draft.unit, { change(draft.copy(unit = it)) })
    DateField("停用日（选填）", draft.stopDay) { change(draft.copy(stopDay = it)) }
    if (draft.stopDay != null) TextButton(onClick = { change(draft.copy(stopDay = null)) }) { Text("清除停用日") }
    EntryField("医嘱备注（选填）", draft.instructions, { change(draft.copy(instructions = it)) }, multiline = true)
    draft.slots.forEachIndexed { index, slot ->
        key(slot.id) {
            fun edit(revised: SlotDraft) = change(draft.copy(slots = draft.slots.map { if (it.id == slot.id) revised else it }))
            EntryField("第 ${index + 1} 次时段（如早上、睡前）", slot.label, { edit(slot.copy(label = it)) })
            DoseTimeField("具体时刻（选填）", slot.minute) { edit(slot.copy(minute = it, reminder = slot.minute == null || slot.reminder)) }
            if (slot.minute != null) {
                CheckOption("到点提醒", slot.reminder) { edit(slot.copy(reminder = it)) }
                TextButton(onClick = { edit(slot.copy(minute = null)) }) { Text("清除具体时刻") }
            }
            if (draft.slots.size > 1) TextButton(onClick = {
                change(draft.copy(slots = draft.slots.filter { it.id != slot.id }))
            }) { Text("移除此剂次") }
        }
    }
    OutlinedButton(onClick = {
        change(draft.copy(slots = draft.slots + SlotDraft(UUID.randomUUID().toString())))
    }) { Text("添加每日剂次") }
    if (draft.stopDay?.let { it <= day } == true) Text("停用日须晚于生效日。", color = MaterialTheme.colorScheme.error)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DoseEditor(dose: PlannedDose, model: MaintenanceViewModel, today: Long, now: Instant, busy: Boolean, close: () -> Unit) {
    val zone = dose.entry?.actualZone?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val existing = dose.entry?.actualAt?.let(Instant::ofEpochMilli)
    val initial = (existing ?: now).atZone(zone)
    var editTime by rememberSaveable(dose.key.tag) { mutableStateOf(false) }
    var actualDay by rememberSaveable(dose.key.tag) { mutableLongStateOf(initial.toLocalDate().toEpochDay()) }
    var actualMinute by rememberSaveable(dose.key.tag) { mutableIntStateOf(initial.hour * 60 + initial.minute) }
    val actual = LocalDate.ofEpochDay(actualDay).atTime(LocalTime.ofSecondOfDay(actualMinute * 60L)).atZone(zone).toInstant()
    SectionCard(dose.prescription.name) {
        Text("${dose.prescription.strength} · 计划 ${dose.prescription.doseText}")
        Text("原计划 · ${eventDateTime(dose.key.day, dose.minute)} · ${dose.slot.label}")
        Text(dose.state(now, ZoneId.systemDefault()))
        if (dose.archived) Text("此打卡保存在当时的处方版本下")
        existing?.atZone(zone)?.let {
            Text("实际 · ${eventDateTime(it.toLocalDate().toEpochDay(), it.hour * 60 + it.minute)}")
        }
    }
    if (dose.key.day > today) return
    TextButton(onClick = {
        if (!editTime && existing == null) {
            val current = Instant.now().atZone(zone)
            actualDay = current.toLocalDate().toEpochDay()
            actualMinute = current.hour * 60 + current.minute
        }
        editTime = !editTime
    }) { Text(if (editTime) "收起实际时间" else "填写或更正实际用药时间") }
    if (editTime) {
        DateField("实际用药日期", actualDay, now.atZone(zone).toLocalDate().toEpochDay()) { actualDay = it }
        DoseTimeField("实际用药时刻", actualMinute) { actualMinute = it }
        if (zone != ZoneId.systemDefault()) Text("实际时间时区 · ${zone.id}")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (editTime || dose.entry?.used != true) Button(enabled = !busy && (!editTime || actual <= now), onClick = {
            model.checkIn(dose.key, true, if (editTime) actual else Instant.now(), zone, close)
        }) { Text(if (editTime) "保存已用" else "已用（现在）") }
        if (dose.entry?.used != false) OutlinedButton(enabled = !busy, onClick = {
            model.checkIn(dose.key, false, null, zone, close)
        }) { Text("确认漏用") }
        if (dose.entry != null && !dose.archived) TextButton(enabled = !busy, onClick = {
            model.checkIn(dose.key, null, null, zone, close)
        }) { Text("恢复待打卡") }
    }
}

@Composable
private fun ReminderSettings(data: MaintenanceData, model: MaintenanceViewModel, today: Long, now: Instant, busy: Boolean, access: ReminderAccess) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.resume() }
    SectionCard("系统权限") {
        Text(if (access.app) "应用通知已开启" else "应用通知已关闭")
        if (!access.app && Build.VERSION.SDK_INT >= 33) {
            OutlinedButton(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("允许通知") }
        }
        TextButton(onClick = { context.openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } }) { Text("打开应用通知设置") }

        Text(if (access.channel) "维持用药提醒渠道已开启" else "维持用药提醒渠道已关闭")
        TextButton(onClick = { context.openSettings(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, MEDICATION_CHANNEL)
        } }) { Text("打开维持用药通知设置") }

        Text(if (access.exact) "精确闹钟可用" else "精确闹钟未开启，通知可能延迟")
        if (Build.VERSION.SDK_INT >= 31 && !access.exact) TextButton(onClick = {
            context.openSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) {
                this.data = Uri.fromParts("package", context.packageName, null)
            }
        }) { Text("打开精确闹钟设置") }
    }
    val plans = data.on(today)
    if (plans.isEmpty()) Text("今天暂无可设置的处方")
    plans.forEach { rx ->
        SectionCard(rx.name) {
            data.slotsFor(rx.id).forEach { slot ->
                val minute = data.timeOn(slot, today)
                val tomorrowChange = data.overrides(slot).firstOrNull { it.startDay == today + 1 }
                if (!busy) DoseTimeField(slot.label, minute) { model.setTime(slot, it) }
                else Text("${slot.label} · 正在保存…")
                if (tomorrowChange != null) Text("明日起 · ${tomorrowChange.minute?.let(::clockText) ?: "未设时刻"}")
                if (minute != null || tomorrowChange?.minute != null) {
                    CheckOption("${slot.label}到点通知", slot.reminder) { model.setReminder(slot, it) }
                    if (!busy) TextButton(onClick = { model.setTime(slot, null) }) { Text("清除${slot.label}时刻") }
                }
                val dose = data.dose(DoseKey(rx.id, today, slot.id))
                if (dose != null && timeChangeDay(dose, today, now, ZoneId.systemDefault()) > today) {
                    Text("此剂次的时刻修改从明日起生效", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun Context.openSettings(action: String, configure: Intent.() -> Unit) {
    val intent = Intent(action).apply(configure)
    try {
        startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}

@Composable
private fun DoseTimeField(label: String, minute: Int?, changed: (Int) -> Unit) {
    val context = LocalContext.current
    TextButton(onClick = {
        val current = LocalTime.now()
        val initial = minute ?: current.hour * 60 + current.minute
        TimePickerDialog(context, { _, hour, minutes -> changed(hour * 60 + minutes) },
            initial / 60, initial % 60, true).show()
    }) { Text("$label · ${minute?.let(::clockText) ?: "未设时刻"}") }
}

private fun clockText(minute: Int): String = LocalTime.ofSecondOfDay(minute * 60L).toString()
