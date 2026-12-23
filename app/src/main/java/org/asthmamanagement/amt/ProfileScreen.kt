package org.asthmamanagement.amt

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal enum class ProfileForm { PROFILE, MEASUREMENT, PLAN, EXPORT }

@Composable
internal fun ProfileScreen(
    data: ControlData, model: ControlViewModel, busy: Boolean, today: Long,
    editing: ProfileForm?, exportContent: @Composable () -> Unit, edit: (ProfileForm?) -> Unit,
) {
    var planDetails by rememberSaveable { mutableStateOf<Long?>(null) }
    when (editing) {
        ProfileForm.PROFILE -> ProfileEditor(data.profile, model, busy, today) { edit(null) }
        ProfileForm.MEASUREMENT -> MeasurementEditor(data.measurements, model, busy, today) { edit(null) }
        ProfileForm.PLAN -> PlanEditor(data, model, busy, today) { edit(null) }
        ProfileForm.EXPORT -> exportContent()
        null -> {
            OutlinedButton(onClick = { edit(ProfileForm.EXPORT) }) { Text("导出记录") }
            SectionCard("个人档案") {
                Text("出生日期 · ${data.profile.birthDay?.let(LocalDate::ofEpochDay) ?: "未填"}")
                Text("预测方程分支 · ${data.profile.sex?.label ?: "未选"}")
                Text("默认仪器 · ${data.profile.instrument.label}")
                OutlinedButton(onClick = { edit(ProfileForm.PROFILE) }) { Text("编辑档案") }
            }
            ProfilePrediction(data, today)
            SectionCard("身高与体重") {
                if (data.measurements.isEmpty()) Text("暂无记录")
                data.measurements.forEach { entry ->
                    val values = listOfNotNull(entry.heightCm?.let { "$it cm" }, entry.weightKg?.let { "$it kg" })
                    Text("${LocalDate.ofEpochDay(entry.day)} · ${values.joinToString(" · ")}")
                }
                OutlinedButton(onClick = { edit(ProfileForm.MEASUREMENT) }) { Text("记录或更正") }
            }
            SectionCard("医生制定的行动计划") {
                val active = data.planOn(today)
                if (active == null) Text("当前暂无生效版本")
                data.plans.forEach { plan ->
                    val availability = if (plan == active) " · 当前生效" else if (plan.day > today) " · 待生效" else ""
                    TextButton(onClick = { planDetails = plan.day }) {
                        Text("${LocalDate.ofEpochDay(plan.day)}$availability")
                    }
                }
                Button(onClick = { edit(ProfileForm.PLAN) }) { Text("新增计划版本") }
            }
        }
    }
    val viewed = data.plans.firstOrNull { it.day == planDetails }
    if (viewed != null) {
        AlertDialog(
            onDismissRequest = { planDetails = null },
            title = { Text("${LocalDate.ofEpochDay(viewed.day)} 行动计划") },
            text = {
                androidx.compose.foundation.layout.Box {
                    PlanDetails(viewed, data.rulesFor(viewed.day))
                }
            },
            confirmButton = { TextButton(onClick = { planDetails = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ProfilePrediction(data: ControlData, today: Long) {
    SectionCard("人群预测峰流速") {
        val prediction = data.predictionForProfile(today)
        if (prediction == null) {
            Text("暂无预测值")
            Text(
                "适用于已确认参考方程的 5–85 周岁用户。请核对出生日期、方程分支、当日有效身高和默认仪器。",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text("${prediction.roundedValue} L/min", style = MaterialTheme.typography.headlineSmall)
            Text("${prediction.age} 周岁 · ${prediction.height.toBigDecimal().displayNumber()} cm · ${data.profile.sex?.label.orEmpty()}")
            Text("中华医学会肺功能检查指南 · 中国人群微型峰流量计", style = MaterialTheme.typography.bodySmall)
        }
        Text("方程采用年龄、身高和性别分支。体重单独记录。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ProfileEditor(profile: Profile, model: ControlViewModel, busy: Boolean, today: Long, close: () -> Unit) {
    var birth by rememberSaveable { mutableStateOf(profile.birthDay) }
    var sex by rememberSaveable { mutableStateOf(profile.sex) }
    var reference by rememberSaveable { mutableStateOf(profile.populationReference) }
    var adult by rememberSaveable { mutableStateOf(profile.adultGrading) }
    var instrument by rememberSaveable { mutableStateOf(profile.instrument) }
    Text("编辑个人档案", style = MaterialTheme.typography.titleLarge)
    DateField("出生日期", birth, today) { birth = it }
    if (birth != null) TextButton(onClick = { birth = null }) { Text("清除出生日期") }
    ChoiceChips("预测方程分支", listOf(null) + SexBranch.entries, sex, { it?.label ?: "未选" }) { sex = it }
    ChoiceChips("默认峰流速仪器", Instrument.entries, instrument, { it.label }) { instrument = it }
    CheckOption("确认适用中国人群微型峰流量计参考方程", reference) { reference = it }
    CheckOption("此档案为成人，启用默认周分级", adult) { adult = it }
    FormButtons("保存档案", !busy, close) {
        model.save(Profile(birthDay = birth, sex = sex, populationReference = reference,
            adultGrading = adult, instrument = instrument), close)
    }
}

@Composable
private fun MeasurementEditor(
    entries: List<BodyMeasurement>, model: ControlViewModel, busy: Boolean, today: Long, close: () -> Unit,
) {
    var day by rememberSaveable { mutableStateOf(today) }
    Text("身高与体重记录", style = MaterialTheme.typography.titleLarge)
    DateField("测量日期", day, today) { day = it }
    key(day) {
        val existing = entries.find { it.day == day }
        var height by rememberSaveable { mutableStateOf(existing?.heightCm?.toBigDecimal()?.displayNumber().orEmpty()) }
        var weight by rememberSaveable { mutableStateOf(existing?.weightKg?.toBigDecimal()?.displayNumber().orEmpty()) }
        val heightValue = height.decimalInput()?.takeIf { it.signum() > 0 }?.toDouble()
        val weightValue = weight.decimalInput()?.takeIf { it.signum() > 0 }?.toDouble()
        val valid = (height.isBlank() || heightValue != null) && (weight.isBlank() || weightValue != null) &&
            (heightValue != null || weightValue != null)
        EntryField("身高 (cm)", height, { height = it }, KeyboardType.Decimal)
        EntryField("体重 (kg)", weight, { weight = it }, KeyboardType.Decimal)
        if (existing != null) Text("保存后更新所选日期的记录")
        FormButtons("保存测量", valid && !busy, close) { model.save(BodyMeasurement(day, heightValue, weightValue), close) }
    }
}

@Composable
private fun PlanEditor(data: ControlData, model: ControlViewModel, busy: Boolean, today: Long, close: () -> Unit) {
    var day by rememberSaveable { mutableStateOf(today) }
    var best by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(ThresholdUnit.ABSOLUTE) }
    var yellow by rememberSaveable { mutableStateOf("") }
    var red by rememberSaveable { mutableStateOf("") }
    var yellowBoundaryGreen by rememberSaveable { mutableStateOf(true) }
    var redBoundaryYellow by rememberSaveable { mutableStateOf(true) }
    var greenAction by rememberSaveable { mutableStateOf("") }
    var yellowAction by rememberSaveable { mutableStateOf("") }
    var redAction by rememberSaveable { mutableStateOf("") }
    var yellowSymptoms by rememberSaveable { mutableStateOf("") }
    var redSymptoms by rememberSaveable { mutableStateOf("") }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var daily by rememberSaveable { mutableStateOf(RuleForm(Window.DAY)) }
    var weekly by rememberSaveable { mutableStateOf(RuleForm(Window.WEEK)) }
    var monthly by rememberSaveable { mutableStateOf(RuleForm(Window.MONTH)) }
    val bestValue = best.trim().toIntOrNull()?.takeIf { it > 0 }
    val yellowValue = yellow.decimalInput()
    val redValue = red.decimalInput()
    val hasVersion = data.plans.any { it.day == day }
    val plan = if (yellowValue != null && redValue != null && redValue.signum() > 0 && redValue < yellowValue &&
        (unit != ThresholdUnit.PERCENT || bestValue != null) && (best.isBlank() || bestValue != null)
    ) ActionPlan(day, bestValue, unit, yellowValue.displayNumber(), redValue.displayNumber(), yellowBoundaryGreen,
        redBoundaryYellow, greenAction, yellowAction, redAction, yellowSymptoms, redSymptoms) else null

    Text("新增行动计划版本", style = MaterialTheme.typography.titleLarge)
    DateField("生效日期", day) { day = it }
    EntryField("个人最佳 PEF (L/min)", best, { best = it }, KeyboardType.Number)
    ChoiceChips("阈值单位", ThresholdUnit.entries, unit, { it.label }) {
        if (it != unit) {
            unit = it
            yellow = ""
            red = ""
        }
    }
    if (unit == ThresholdUnit.PERCENT) {
        Text("常见录入模板为 80%／50%。请按医生制定的计划输入。")
    }
    EntryField("黄线 · ${unit.label}", yellow, { yellow = it }, KeyboardType.Decimal)
    EntryField("红线 · ${unit.label}", red, { red = it }, KeyboardType.Decimal)
    if (yellowValue != null && redValue != null && redValue >= yellowValue) {
        Text("红线须低于黄线", color = MaterialTheme.colorScheme.error)
    }
    if (plan != null) Text("黄线 ${plan.yellowLine.displayNumber()} · 红线 ${plan.redLine.displayNumber()} L/min")
    CheckOption("等于黄线时归入绿区", yellowBoundaryGreen) { yellowBoundaryGreen = it }
    CheckOption("等于红线时归入黄区", redBoundaryYellow) { redBoundaryYellow = it }
    EntryField("绿区行动原文", greenAction, { greenAction = it }, multiline = true)
    EntryField("黄区行动原文", yellowAction, { yellowAction = it }, multiline = true)
    EntryField("红区行动原文", redAction, { redAction = it }, multiline = true)
    EntryField("黄区症状条件", yellowSymptoms, { yellowSymptoms = it }, multiline = true)
    EntryField("红区症状条件", redSymptoms, { redSymptoms = it }, multiline = true)
    OutlinedButton(onClick = { showRules = !showRules }) { Text(if (showRules) "收起个人变异率规则" else "设置个人变异率规则") }
    if (showRules) {
        VariationRuleEditor(daily) { daily = it }
        VariationRuleEditor(weekly) { weekly = it }
        VariationRuleEditor(monthly) { monthly = it }
    }
    val enabledRules = listOf(daily, weekly, monthly).filter { it.enabled }
    val validRules = enabledRules.mapNotNull { it.build(day) }
    if (hasVersion) Text("所选日期已有行动计划版本，请改选生效日。", color = MaterialTheme.colorScheme.error)
    if (enabledRules.size != validRules.size) Text("请补齐已启用规则的阈值和完整天数。", color = MaterialTheme.colorScheme.error)
    FormButtons("保存新版本", !busy && !hasVersion && plan != null && enabledRules.size == validRules.size, close) {
        plan?.let { model.save(it, validRules, close) }
    }
}

private data class RuleForm(
    val window: Window,
    val enabled: Boolean = false,
    val threshold: String = "",
    val comparison: Comparison = Comparison.ABOVE,
    val days: String = window.days.toString(),
    val level: AlertLevel = AlertLevel.TREND,
    val action: String = "",
) : java.io.Serializable {
    fun build(day: Long): VariationRule? {
        val value = threshold.decimalInput() ?: return null
        val count = days.trim().toIntOrNull()?.takeIf { it in 1..window.days } ?: return null
        return VariationRule(day, window, value.displayNumber(), comparison, count, level, action)
    }
}

@Composable
private fun VariationRuleEditor(form: RuleForm, onChange: (RuleForm) -> Unit) {
    val window = form.window
    SectionCard("${window.label}变异率规则") {
        CheckOption("启用", form.enabled) { onChange(form.copy(enabled = it)) }
        if (form.enabled) {
            EntryField("变异率阈值 (%)", form.threshold, { onChange(form.copy(threshold = it)) }, KeyboardType.Decimal)
            ChoiceChips("比较方式", Comparison.entries, form.comparison, { it.label }) { onChange(form.copy(comparison = it)) }
            EntryField("至少完整天数 (1–${window.days})", form.days, { onChange(form.copy(days = it)) }, KeyboardType.Number)
            ChoiceChips("提醒级别", AlertLevel.entries, form.level, { it.title }) { onChange(form.copy(level = it)) }
            EntryField("行动原文", form.action, { onChange(form.copy(action = it)) }, multiline = true)
        }
    }
}

@Composable
private fun PlanDetails(plan: ActionPlan, rules: List<VariationRule>) {
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("黄线 ${plan.yellowLine.displayNumber()} · 红线 ${plan.redLine.displayNumber()} L/min")
        plan.best?.let { Text("个人最佳 $it L/min") }
        listOf("绿区行动" to plan.greenAction, "黄区条件" to plan.yellowSymptoms, "黄区行动" to plan.yellowAction,
            "红区条件" to plan.redSymptoms, "红区行动" to plan.redAction).forEach { (label, value) ->
            if (value.isNotBlank()) Text("$label\n$value")
        }
        rules.forEach { rule ->
            HorizontalDivider()
            Text("${rule.window.label}变异率 ${rule.comparison.label} ${rule.threshold}% · 至少 ${rule.minimumDays} 天")
            Text(rule.level.title)
            if (rule.action.isNotBlank()) Text(rule.action)
        }
    }
}

@Composable
internal fun FormButtons(label: String, enabled: Boolean, close: () -> Unit, save: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = save, enabled = enabled) { Text(label) }
        TextButton(onClick = close) { Text("取消") }
    }
}
