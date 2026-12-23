package org.asthmamanagement.amt

import java.math.BigDecimal
import java.util.Locale

internal data class CheckObservation(val visit: Visit, val check: VisitCheck, val result: VisitCheckResult) {
    val day get() = check.sampleDay ?: visit.day
    val dateLabel get() = "${eventDateTime(day, null)} · ${if (check.sampleDay == null) "采用就诊日期" else "采样或检查日"}"
}

internal enum class TrendMeasure(val label: String) { VALUE("原值"), PREDICTED("预计值百分比"), Z_SCORE("z 分数") }

internal data class TrendGroup(
    val metric: CheckMetric,
    val subject: String,
    val measure: TrendMeasure,
    val unit: String,
    val phase: SpirometryPhase?,
    val exacerbation: FindingCondition?,
    val systemicSteroids: FindingCondition?,
    val recognizedUnit: Boolean,
) {
    val canCompare get() = recognizedUnit && phase != SpirometryPhase.UNKNOWN &&
        exacerbation != FindingCondition.UNKNOWN && systemicSteroids != FindingCondition.UNKNOWN
    val title get() = buildList {
        if (subject.isNotBlank()) add(subject)
        if (measure != TrendMeasure.VALUE) add(measure.label)
        if (unit.isNotBlank()) add(unit)
        phase?.let { add(it.label) }
        exacerbation?.let { add("急性加重 ${it.label}") }
        systemicSteroids?.let { add("近期全身激素 ${it.label}") }
        if (!recognizedUnit) add("报告原文")
    }.joinToString(" · ")
}

internal data class TrendReading(
    val observation: CheckObservation,
    val group: TrendGroup,
    val raw: String,
    val value: BigDecimal?,
) {
    val day get() = observation.day
}

private val exactNumber = Regex("[+−-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)")
private val commaDecimal = Regex("[+−-]?(?:[0-9]+)?,[0-9]{1,2}")

internal fun String.exactReportNumber(): BigDecimal? {
    val value = trim()
    if (value.length > 24 || !exactNumber.matches(value)) return null
    if (',' in value && !commaDecimal.matches(value) && !value.trimStart('+', '-', '−').startsWith("0,")) return null
    return value.replace('−', '-').replace(',', '.').toBigDecimalOrNull()
}

internal fun CheckObservation.trendReadings(): List<TrendReading> = buildList {
    val result = this@trendReadings.result
    if (result.metric == CheckMetric.OTHER) return@buildList
    val canonical = canonicalUnit(result.metric, result.unit)
    val phase = result.phase.takeIf { result.metric.kind == CheckKind.SPIROMETRY }
    val isFeno = result.metric == CheckMetric.FENO
    val group = TrendGroup(
        result.metric, result.subject.trim().takeIf { result.metric == CheckMetric.SPECIFIC_IGE }.orEmpty(),
        TrendMeasure.VALUE, canonical?.first ?: result.unit.trim(), phase,
        check.exacerbation.takeIf { isFeno }, check.systemicSteroids.takeIf { isFeno }, canonical != null,
    )
    add(TrendReading(this@trendReadings, group, result.reported,
        canonical?.let { (_, factor) -> result.rawValue.exactReportNumber()?.multiply(factor) }))
    if (phase != null) {
        if (result.predictedPercent.isNotBlank()) {
            val raw = result.predictedPercent.trim().removeSuffix("%").trim()
            add(TrendReading(this@trendReadings, group.copy(measure = TrendMeasure.PREDICTED, unit = "%", recognizedUnit = true),
                result.predictedPercent, raw.exactReportNumber()))
        }
        if (result.zScore.isNotBlank()) {
            add(TrendReading(this@trendReadings, group.copy(measure = TrendMeasure.Z_SCORE, unit = "", recognizedUnit = true),
                result.zScore, result.zScore.exactReportNumber()))
        }
    }
}

private fun canonicalUnit(metric: CheckMetric, original: String): Pair<String, BigDecimal>? {
    val unit = original.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
        .replace('μ', 'u').replace('µ', 'u').replace('⁹', '9').replace("^", "")
    val canonical = when (metric) {
        CheckMetric.FENO -> "ppb".takeIf { unit == "ppb" }
        CheckMetric.EOS_ABSOLUTE -> "个/μL".takeIf { unit in setOf(
            "个/ul", "cells/ul", "cell/ul", "/ul", "ul-1", "×109/l", "x109/l", "109/l", "k/ul", "103/ul", "×103/ul",
        ) }
        CheckMetric.EOS_PERCENT, CheckMetric.FEV1_FVC -> "%".takeIf { unit == "%" || unit == "％" }
        CheckMetric.TOTAL_IGE -> "IU/mL".takeIf { unit == "iu/ml" || unit == "ku/l" }
        CheckMetric.SPECIFIC_IGE -> when (unit) {
            "kua/l" -> "kUA/L"
            "ku/l" -> "kU/L"
            else -> null
        }
        CheckMetric.FEV1, CheckMetric.FVC -> "L".takeIf { unit == "l" || unit == "ml" }
        CheckMetric.OTHER -> null
    } ?: return null
    val factor = when {
        metric == CheckMetric.EOS_ABSOLUTE && (unit.endsWith("109/l") || unit.endsWith("103/ul") || unit == "k/ul") ->
            BigDecimal(1_000)
        canonical == "L" && unit == "ml" -> BigDecimal("0.001")
        else -> BigDecimal.ONE
    }
    return canonical to factor
}

internal val trendReadingOrder = compareBy<TrendReading>(
    { it.day }, { it.observation.check.recordedAt }, { it.observation.check.id }, { it.observation.result.position },
)

internal data class TrendComparison(val latest: TrendReading, val previous: TrendReading?, val difference: BigDecimal?)

internal fun compareReadings(series: List<TrendReading>): TrendComparison? {
    val sorted = series.sortedWith(trendReadingOrder)
    val latest = sorted.lastOrNull() ?: return null
    val previous = sorted.dropLast(1).lastOrNull {
        it.day < latest.day && it.group == latest.group && it.group.canCompare && it.value != null
    }
    return TrendComparison(latest, previous, latest.value?.let { value -> previous?.value?.let(value::subtract) })
}
