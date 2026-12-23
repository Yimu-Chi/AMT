package org.asthmamanagement.amt

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.Period
import kotlin.math.abs

internal enum class SexBranch(val label: String) { MALE("男"), FEMALE("女") }

internal enum class Instrument(val label: String) {
    MINI_METER("微型峰流量计"), SPIROMETER("肺量计"), UNKNOWN("未知")
}

internal enum class Slot(val label: String) { MORNING("早"), EVENING("晚") }

internal enum class ThresholdUnit(val label: String) { ABSOLUTE("L/min"), PERCENT("个人最佳值 %") }

internal enum class Zone(val label: String) {
    UNSET("待设置"), GREEN("绿区"), YELLOW("黄区"), RED("红区")
}

internal enum class Window(val days: Int, val label: String) {
    DAY(1, "日"), WEEK(7, "周"), MONTH(30, "月")
}

internal enum class Comparison(val label: String) {
    ABOVE(">"), AT_LEAST("≥"), BELOW("<"), AT_MOST("≤");

    fun matches(value: BigDecimal, threshold: BigDecimal): Boolean = when (this) {
        ABOVE -> value > threshold
        AT_LEAST -> value >= threshold
        BELOW -> value < threshold
        AT_MOST -> value <= threshold
    }
}

internal enum class AlertLevel(val title: String) {
    TREND("趋势警戒"), YELLOW("个人黄区"), URGENT("紧急求助／立即行动")
}

@Entity(tableName = "profile")
internal data class Profile(
    @PrimaryKey val id: Int = 1,
    val birthDay: Long? = null,
    val sex: SexBranch? = null,
    val populationReference: Boolean = false,
    val adultGrading: Boolean = false,
    val instrument: Instrument = Instrument.UNKNOWN,
)

@Entity(tableName = "body_measurements")
internal data class BodyMeasurement(
    @PrimaryKey val day: Long,
    val heightCm: Double?,
    val weightKg: Double?,
)

@Entity(tableName = "action_plans")
internal data class ActionPlan(
    @PrimaryKey val day: Long,
    val best: Int?,
    val unit: ThresholdUnit,
    val yellow: String,
    val red: String,
    val yellowBoundaryGreen: Boolean = true,
    val redBoundaryYellow: Boolean = true,
    val greenAction: String = "",
    val yellowAction: String = "",
    val redAction: String = "",
    val yellowSymptoms: String = "",
    val redSymptoms: String = "",
) {
    private fun line(text: String): BigDecimal = when (unit) {
        ThresholdUnit.ABSOLUTE -> text.toBigDecimal()
        ThresholdUnit.PERCENT -> text.toBigDecimal().multiply(checkNotNull(best).toBigDecimal()).movePointLeft(2)
    }

    val yellowLine: BigDecimal get() = line(yellow)
    val redLine: BigDecimal get() = line(red)

    fun zone(reading: Int): Zone {
        val value = reading.toBigDecimal()
        return when {
            value > yellowLine || (value.compareTo(yellowLine) == 0 && yellowBoundaryGreen) -> Zone.GREEN
            value > redLine || (value.compareTo(redLine) == 0 && redBoundaryYellow) -> Zone.YELLOW
            else -> Zone.RED
        }
    }
}

@Entity(
    tableName = "variation_rules",
    primaryKeys = ["planDay", "window"],
    foreignKeys = [ForeignKey(
        entity = ActionPlan::class,
        parentColumns = ["day"],
        childColumns = ["planDay"],
        onDelete = ForeignKey.CASCADE,
    )],
)
internal data class VariationRule(
    val planDay: Long,
    val window: Window,
    val threshold: String,
    val comparison: Comparison,
    val minimumDays: Int,
    val level: AlertLevel,
    val action: String,
) {
    fun isApplicable(summary: VariationSummary): Boolean = summary.coverage >= minimumDays
    fun matches(summary: VariationSummary): Boolean =
        isApplicable(summary) && summary.average?.let { comparison.matches(it, threshold.toBigDecimal()) } == true
}

@Entity(tableName = "pef_readings", primaryKeys = ["day", "slot"])
internal data class PefReading(
    val day: Long,
    val slot: Slot,
    val value: Int,
    val instrument: Instrument,
    val minuteOfDay: Int?,
    val recordedAtMillis: Long,
    val recordedZone: String,
)

@Entity(tableName = "weekly_alert_state")
internal data class WeeklyAlertState(
    @PrimaryKey val id: Int = 1,
    val warningActive: Boolean,
)

internal data class Prediction(val value: BigDecimal, val age: Int, val height: Double) {
    val roundedValue get() = value.setScale(0, RoundingMode.HALF_UP)
}
internal data class VariationSummary(val window: Window, val coverage: Int, val average: BigDecimal?) {
    val coverageText: String get() = "完整 ${coverage}/${window.days} 天"
}
internal data class AlertReason(val level: AlertLevel, val reason: String, val action: String = "")
internal enum class WeekGrade(val label: String) {
    NOT_APPLICABLE(""), INSUFFICIENT("暂不判级"), NORMAL("未超参考线"), HIGH("波动偏高")
}

internal val weekThreshold = BigDecimal.TEN

internal data class ControlData(
    val profile: Profile = Profile(),
    val measurements: List<BodyMeasurement> = emptyList(),
    val plans: List<ActionPlan> = emptyList(),
    val rules: List<VariationRule> = emptyList(),
    val readings: List<PefReading> = emptyList(),
) {
    private val readingsByDay = readings.groupBy { it.day }
    private val rulesByPlan = rules.groupBy { it.planDay }
    private val heights = measurements.filter { it.heightCm != null }

    fun readingsOn(day: Long): List<PefReading> = readingsByDay[day].orEmpty()
    fun planOn(day: Long): ActionPlan? = plans.firstOrNull { it.day <= day }
    fun rulesFor(planDay: Long): List<VariationRule> = rulesByPlan[planDay].orEmpty()

    fun predictionForProfile(day: Long): Prediction? = prediction(day, profile.instrument)

    fun predictionOnChart(day: Long): Prediction? {
        val readings = readingsOn(day)
        if (readings.isEmpty()) return predictionForProfile(day)
        return readings.firstNotNullOfOrNull { prediction(day, it.instrument) }
    }

    fun prediction(day: Long, instrument: Instrument): Prediction? {
        if (!profile.populationReference || instrument != Instrument.MINI_METER) return null
        val birth = profile.birthDay ?: return null
        val branch = profile.sex ?: return null
        val height = heights.firstOrNull { it.day <= day }?.heightCm ?: return null
        if (day < birth) return null
        val age = Period.between(LocalDate.ofEpochDay(birth), LocalDate.ofEpochDay(day)).years
        if (age !in 5..85 || (age < 15 && height !in 100.0..180.0)) return null
        return Prediction(predictedPef(age, height, branch), age, height)
    }

    fun variation(end: Long, window: Window): VariationSummary {
        val valid = (0 until window.days).mapNotNull { offset ->
            val pair = readingsOn(end - offset)
            if (pair.size == Slot.entries.size) dailyVariation(pair[0].value, pair[1].value) else null
        }
        val average = if (valid.isEmpty()) null else valid.reduce(BigDecimal::add)
            .divide(valid.size.toBigDecimal(), MathContext.DECIMAL128)
        return VariationSummary(window, valid.size, average)
    }

    fun weekGrade(day: Long, weekly: VariationSummary): WeekGrade {
        if (!profile.adultGrading) return WeekGrade.NOT_APPLICABLE
        val applicable = planOn(day)?.let { plan ->
            rulesFor(plan.day).any { it.window == Window.WEEK && it.isApplicable(weekly) }
        }
        if (applicable == true) return WeekGrade.NOT_APPLICABLE
        if (weekly.coverage != Window.WEEK.days) return WeekGrade.INSUFFICIENT
        return if (checkNotNull(weekly.average) > weekThreshold) WeekGrade.HIGH else WeekGrade.NORMAL
    }
}

internal fun predictedPef(age: Int, height: Double, sex: SexBranch): BigDecimal {
    val a = age.toBigDecimal()
    val h = height.toBigDecimal()
    return when {
        age < 15 && sex == SexBranch.MALE -> BigDecimal("5.29") * h - BigDecimal("427.1")
        age < 15 -> BigDecimal("4.94") * h - BigDecimal("399.8")
        sex == SexBranch.MALE -> BigDecimal("75.6") + BigDecimal("20.4") * a -
            BigDecimal("0.41") * a.pow(2) + BigDecimal("0.002") * a.pow(3) + BigDecimal("1.19") * h
        else -> BigDecimal("282.0") + BigDecimal("1.79") * a - BigDecimal("0.046") * a.pow(2) + BigDecimal("0.68") * h
    }
}

internal fun dailyVariation(first: Int, second: Int): BigDecimal =
    (abs(first.toLong() - second) * 200).toBigDecimal()
        .divide((first.toLong() + second).toBigDecimal(), MathContext.DECIMAL128)

internal fun BigDecimal.displayNumber(): String = stripTrailingZeros().toPlainString()

internal fun BigDecimal.displayPercent(threshold: BigDecimal? = null): String {
    val standard = setScale(1, RoundingMode.HALF_UP)
    if (threshold == null || compareTo(threshold) == 0 || standard.compareTo(threshold) != 0) return "${standard}%"
    for (precision in 2..maxOf(2, scale())) {
        val detailed = setScale(precision, RoundingMode.HALF_UP)
        if (detailed.compareTo(threshold) != 0) return "${detailed}%"
    }
    return "${displayNumber()}%"
}

internal fun nextWeekWarning(active: Boolean, grade: WeekGrade): Boolean = when (grade) {
    WeekGrade.HIGH -> true
    WeekGrade.NORMAL -> false
    WeekGrade.INSUFFICIENT, WeekGrade.NOT_APPLICABLE -> active
}

internal fun pefAlert(plan: ActionPlan, value: Int): AlertReason? = when (plan.zone(value)) {
    Zone.RED -> AlertReason(AlertLevel.URGENT, "本次峰流速 $value L/min，红线 ${plan.redLine.displayNumber()} L/min。", plan.redAction)
    Zone.YELLOW -> AlertReason(AlertLevel.YELLOW, "本次峰流速 $value L/min，黄线 ${plan.yellowLine.displayNumber()} L/min。", plan.yellowAction)
    else -> null
}
