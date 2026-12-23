package org.asthmamanagement.amt

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal enum class MedicationPage { LIST, CANISTER, CANISTER_FORM, USE_FORM }

internal data class MedicationRoute(
    val page: MedicationPage = MedicationPage.LIST,
    val canisterId: String? = null,
    val useId: String? = null,
    val kind: SprayKind = SprayKind.RELIEF,
) : Serializable

@Composable
internal fun MedicationScreen(
    data: DailyData, model: DailyViewModel, route: MedicationRoute, today: Long, busy: Boolean,
    navigate: (MedicationRoute) -> Unit, finishUse: (String) -> Unit, back: () -> Unit,
) {
    val selected = data.canister(route.canisterId)
    when (route.page) {
        MedicationPage.LIST -> {
            SectionCard("缓解用药与药罐") {
                if (data.canisters.isEmpty()) Text("暂无药罐")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { navigate(MedicationRoute(MedicationPage.USE_FORM)) },
                        enabled = data.canisters.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) { Text("记录缓解用药") }
                    OutlinedButton(
                        onClick = { navigate(MedicationRoute(MedicationPage.CANISTER_FORM)) },
                        modifier = Modifier.weight(1f),
                    ) { Text("新建药罐") }
                }
            }
            data.canisters.forEach { canister ->
                SectionCard(canister.title) {
                    CanisterStatus(canister, data)
                    OutlinedButton(onClick = { navigate(MedicationRoute(MedicationPage.CANISTER, canister.id)) }) {
                        Text("查看药罐与流水")
                    }
                }
            }
        }
        MedicationPage.CANISTER -> if (selected != null) {
            CanisterDetails(selected, data, navigate)
        }
        MedicationPage.CANISTER_FORM -> {
            CanisterEditor(selected, today, busy, back) { canister ->
                model.save(canister) { navigate(MedicationRoute(MedicationPage.CANISTER, canister.id)) }
            }
        }
        MedicationPage.USE_FORM -> {
            if (data.canisters.isEmpty()) {
                Text("先建一个药罐，再记录它的喷数。")
                Button(onClick = { navigate(MedicationRoute(MedicationPage.CANISTER_FORM)) }) { Text("新建药罐") }
            } else {
                UseEditor(data, route, today, busy, back) { use ->
                    model.save(use, route.useId != null) { finishUse(use.canisterId) }
                }
            }
        }
    }
}

@Composable
internal fun CanisterStatus(canister: Canister, data: DailyData) {
    val balance = canister.balance(data.usesFor(canister))
    Text(balance.label, style = MaterialTheme.typography.titleLarge)
    Text("${canister.model} · 标示 ${canister.capacity} 喷 · ${if (canister.active) "在用" else "停用"}")
    Text("已记录吸入 ${balance.inhaled} 喷 · 试喷 ${balance.tested} 喷")
    if (balance.pendingTestPolicy) Text("试喷计数规则待确认", color = MaterialTheme.colorScheme.error)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CanisterDetails(canister: Canister, data: DailyData, navigate: (MedicationRoute) -> Unit) {
    SectionCard(canister.title) {
        CanisterStatus(canister, data)
        Text("启用日期 · ${canister.startedDay?.let { eventDateTime(it, null) } ?: "未知"}")
        Text("建档基准 · ${eventDateTime(canister.baselineDay, canister.baselineMinute)}")
        Text("${canister.startingUsage.label} · 试喷 ${canister.testPolicy.label}")
        canister.balance(data.usesFor(canister)).unitemizedHistory?.let {
            Text("尚未逐笔列明的历史消耗 · $it 喷")
        }
        TextButton(onClick = { navigate(MedicationRoute(MedicationPage.CANISTER_FORM, canister.id)) }) {
            Text("编辑药罐")
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            navigate(MedicationRoute(MedicationPage.USE_FORM, canister.id, kind = SprayKind.RELIEF))
        }) { Text("记录缓解用药") }
        OutlinedButton(onClick = {
            navigate(MedicationRoute(MedicationPage.USE_FORM, canister.id, kind = SprayKind.TEST))
        }) { Text("记录试喷") }
    }
    SectionCard("使用流水") {
        val uses = data.usesFor(canister)
        if (uses.isEmpty()) Text("暂无流水")
        uses.forEach { use ->
            TextButton(onClick = {
                navigate(MedicationRoute(MedicationPage.USE_FORM, canister.id, use.id, use.kind))
            }) {
                Text("${eventDateTime(use.day, use.minute)} · ${use.kind.label} · ${use.sprays} 喷")
            }
        }
    }
}

@Composable
private fun CanisterEditor(existing: Canister?, today: Long, busy: Boolean, back: () -> Unit, save: (Canister) -> Unit) {
    val id = rememberSaveable { existing?.id ?: UUID.randomUUID().toString() }
    var drug by rememberSaveable { mutableStateOf(existing?.drug.orEmpty()) }
    var model by rememberSaveable { mutableStateOf(existing?.model.orEmpty()) }
    var nickname by rememberSaveable { mutableStateOf(existing?.nickname.orEmpty()) }
    var capacity by rememberSaveable { mutableStateOf(existing?.capacity?.toString().orEmpty()) }
    var started by rememberSaveable { mutableStateOf(existing?.startedDay) }
    var active by rememberSaveable { mutableStateOf(existing?.active ?: true) }
    val baselineDay = rememberSaveable { existing?.baselineDay ?: today }
    val baselineTime = rememberSaveable { existing?.baselineMinute ?: currentMinute() }
    var origin by rememberSaveable { mutableStateOf(existing?.startingUsage ?: StartingUsage.NEW) }
    var history by rememberSaveable { mutableStateOf(existing?.baselineSprays?.toString().orEmpty()) }
    var policy by rememberSaveable { mutableStateOf(existing?.testPolicy ?: TestSprayPolicy.UNKNOWN) }
    val total = capacity.trim().toIntOrNull()?.takeIf { it > 0 }
    val historical = when (origin) {
        StartingUsage.NEW -> 0
        StartingUsage.KNOWN -> history.trim().toIntOrNull()?.takeIf { it >= 0 }
        StartingUsage.UNKNOWN -> null
    }

    Text(if (existing == null) "新建药罐" else "编辑药罐", style = MaterialTheme.typography.titleLarge)
    EntryField("药名", drug, { drug = it })
    EntryField("型号或规格", model, { model = it })
    EntryField("自定义名称（例如家中、随身）", nickname, { nickname = it })
    EntryField("包装标示总喷数", capacity, { capacity = it }, KeyboardType.Number)
    DateField("启用日期（选填）", started, today) { started = it }
    if (started != null) TextButton(onClick = { started = null }) { Text("启用日期未知") }
    CheckOption("在用", active) { active = it }
    Text("建档基准 · ${eventDateTime(baselineDay, baselineTime)}")
    ChoiceChips("建档时的历史用量", StartingUsage.entries, origin, { it.label }) { origin = it }
    if (origin == StartingUsage.KNOWN) {
        EntryField("截至建档基准已消耗喷数", history, { history = it }, KeyboardType.Number)
    }
    ChoiceChips("试喷是否计入总喷数", TestSprayPolicy.entries, policy, { it.label }) { policy = it }
    Text("请按这个型号的产品说明书选择试喷规则。", style = MaterialTheme.typography.bodySmall)
    val valid = total != null && drug.isNotBlank() && model.isNotBlank() &&
        (origin != StartingUsage.KNOWN || historical != null)
    FormButtons("保存药罐", valid && !busy, back) {
        if (total != null) save(Canister(id, drug.trim(), model.trim(), nickname.trim(), total, started, active,
            baselineDay, baselineTime, origin, historical, policy))
    }
}

internal data class UseDraft(
    val id: String,
    val canisterId: String?,
    val kind: SprayKind,
    val day: Long,
    val minute: Int,
    val sprays: String = "",
    val credit: String = "",
) : Serializable {
    fun build(): SprayUse? {
        val canister = canisterId ?: return null
        val count = sprays.trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val credited = if (credit.isBlank()) 0 else credit.trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
        return SprayUse(id, canister, kind, day, minute, count, credited, System.currentTimeMillis(),
            ZoneId.systemDefault().id)
    }
}

@Composable
private fun UseEditor(data: DailyData, route: MedicationRoute, today: Long, busy: Boolean, back: () -> Unit, save: (SprayUse) -> Unit) {
    val existing = data.use(route.useId)
    var draft by rememberSaveable {
        mutableStateOf(if (existing == null) UseDraft(
            UUID.randomUUID().toString(), route.canisterId ?: data.canisters.singleOrNull { it.active }?.id,
            route.kind, today, currentMinute(),
        ) else UseDraft(existing.id, existing.canisterId, existing.kind, existing.day, existing.minute,
            existing.sprays.toString(), existing.historyCredit.takeIf { it != 0 }?.toString().orEmpty()))
    }
    Text(if (existing == null) "记录${draft.kind.label}" else "更正用药流水", style = MaterialTheme.typography.titleLarge)
    if (existing != null && data.records.any { it.reliefId == existing.id }) {
        Text("此流水已关联不适记录。更正后，关联记录和药罐余量会一起更新。")
    }
    UseFields(data, draft, today, allowKindChange = true) { draft = it }
    val candidate = draft.build()
    FormButtons("保存流水", candidate != null && !busy, back) { candidate?.let(save) }
}

@Composable
internal fun UseFields(data: DailyData, draft: UseDraft, today: Long, allowKindChange: Boolean, update: (UseDraft) -> Unit) {
    val selected = data.canister(draft.canisterId)
    var showInactive by rememberSaveable { mutableStateOf(selected?.active == false) }
    val available = data.canisters.filter { it.active || it.id == selected?.id || showInactive }
    if (available.isNotEmpty()) {
        ChoiceChips("所属药罐", available.map { it.id }, draft.canisterId, { id -> data.canister(id)?.title.orEmpty() }) {
            update(draft.copy(canisterId = it, credit = if (it == draft.canisterId) draft.credit else ""))
        }
    }
    if (data.canisters.any { !it.active }) CheckOption("显示停用药罐（用于补录）", showInactive) { showInactive = it }
    if (allowKindChange) {
        ChoiceChips("消耗类别", SprayKind.entries, draft.kind, { it.label }) {
            update(draft.copy(kind = it))
        }
    }
    DateField("实际发生日期", draft.day, today) { update(draft.copy(day = it)) }
    MinuteField("实际发生时间", draft.minute) { update(draft.copy(minute = it)) }
    EntryField("喷数", draft.sprays, { update(draft.copy(sprays = it)) }, KeyboardType.Number)
    if (draft.credit.isNotBlank() || (selected?.startingUsage == StartingUsage.KNOWN && selected.beforeBaseline(draft.day, draft.minute))) {
        EntryField("已含在建档历史中的喷数（选填）", draft.credit, { update(draft.copy(credit = it)) }, KeyboardType.Number)
        Text("已经计入建档历史合计的喷数填在这里，保存后从历史合计中扣除，以免重复计算。",
            style = MaterialTheme.typography.bodySmall)
    }
}

internal fun currentMinute(): Int {
    val now = LocalTime.now()
    return now.hour * 60 + now.minute
}

@Composable
internal fun MinuteField(label: String, minute: Int?, update: (Int) -> Unit) {
    val context = LocalContext.current
    TextButton(onClick = {
        val start = minute ?: currentMinute()
        TimePickerDialog(context, { _, hour, min -> update(hour * 60 + min) }, start / 60, start % 60, true).show()
    }) { Text("$label · ${minute?.let { LocalTime.of(it / 60, it % 60) } ?: "未填"}") }
}
