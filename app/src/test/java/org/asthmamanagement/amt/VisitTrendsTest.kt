package org.asthmamanagement.amt

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisitTrendsTest {
    @Test
    fun eosinophilCountsUseSampleDateAndNormalizeWithoutChangingReport() {
        val laterSample = reading(CheckMetric.EOS_ABSOLUTE, "0.35", "×10⁹/L", visitDay = 10, sampleDay = 14)
        val earlierSample = reading(CheckMetric.EOS_ABSOLUTE, "300", "个/μL", visitDay = 12, sampleDay = 11)
        val comparison = checkNotNull(compareReadings(listOf(laterSample, earlierSample)))
        assertEquals(14L, comparison.latest.day)
        assertEquals(11L, comparison.previous?.day)
        assertEquals("0.35 ×10⁹/L", laterSample.raw)
        assertEquals(0, comparison.latest.value?.compareTo(BigDecimal(350)))
        assertEquals(0, comparison.difference?.compareTo(BigDecimal(50)))
    }

    @Test
    fun missingSampleDayFallsBackToVisitAndPercentDifferenceIsAbsolute() {
        val earlier = reading(CheckMetric.EOS_PERCENT, "2.5", "%", visitDay = 10)
        val later = reading(CheckMetric.EOS_PERCENT, "4.0", "％", visitDay = 12)
        val comparison = checkNotNull(compareReadings(listOf(earlier, later)))
        assertEquals(0, comparison.difference?.compareTo(BigDecimal("1.5")))
        assertEquals("%", later.group.unit)
        assertEquals(12L, later.day)
        assertTrue(later.observation.dateLabel.contains("采用就诊日期"))
    }

    @Test
    fun specificIgeRequiresSameAllergenUnitAndExactNumeral() {
        val earlier = reading(CheckMetric.SPECIFIC_IGE, "0.35", "kUA/L", 10, subject = "屋尘螨")
        val otherAllergen = reading(CheckMetric.SPECIFIC_IGE, "2.0", "kUA/L", 11, subject = "猫皮屑")
        val otherUnit = reading(CheckMetric.SPECIFIC_IGE, "3.0", "kU/L", 12, subject = "屋尘螨")
        val latest = reading(CheckMetric.SPECIFIC_IGE, "<0.10", "kUA/L", 13, subject = "屋尘螨")
        val comparison = checkNotNull(compareReadings(listOf(earlier, otherAllergen, otherUnit, latest)))
        assertEquals(earlier, comparison.previous)
        assertEquals("<0.10 kUA/L", latest.raw)
        assertNull(latest.value)
        assertNull(comparison.difference)
    }

    @Test
    fun spirometrySeparatesPhasesAndReportedMeasures() {
        val pre = reading(CheckMetric.FEV1, "2300", "mL", 10, phase = SpirometryPhase.PRE)
        val post = reading(CheckMetric.FEV1, "2.5", "L", 10, phase = SpirometryPhase.POST)
        val unknown = reading(CheckMetric.FEV1, "2.4", "L", 11)
        val latest = reading(CheckMetric.FEV1, "2.6", "L", 12, phase = SpirometryPhase.PRE)
        val comparison = checkNotNull(compareReadings(listOf(pre, post, unknown, latest)))
        assertEquals(0, comparison.difference?.compareTo(BigDecimal("0.3")))
        assertEquals(pre, comparison.previous)
        assertFalse(unknown.group.canCompare)
        val observation = latest.observation
        val series = observation.copy(result = observation.result.copy(predictedPercent = "85%", zScore = "−1.23")).trendReadings()
        assertEquals(listOf(TrendMeasure.VALUE, TrendMeasure.PREDICTED, TrendMeasure.Z_SCORE), series.map { it.group.measure })
        assertEquals(BigDecimal("-1.23"), series.last().value)
    }

    @Test
    fun fenoWithMissingContextAndUnsupportedUnitsDoesNotYieldDifferences() {
        val first = reading(CheckMetric.FENO, "10", "ppb", 10)
        val next = reading(CheckMetric.FENO, "12", "ppb", 12)
        val mixed = reading(CheckMetric.FENO, "12", "ppm", 12)
        assertNull(compareReadings(listOf(first, next))?.difference)
        assertNull(mixed.value)
        assertNotEquals(first.group, mixed.group)
        val earlierKnown = first.observation.withKnownFenoContext().trendReadings().single()
        val laterKnown = next.observation.withKnownFenoContext().trendReadings().single()
        assertEquals(BigDecimal(2), compareReadings(listOf(earlierKnown, first, laterKnown))?.difference)
    }

    @Test
    fun nonRecordedChecksKeepTheirReportButStayOutOfTrends() {
        val obs = reading(CheckMetric.EOS_PERCENT, "2.5", "%", 10).observation
        val waiting = obs.check.copy(status = CheckStatus.PENDING)
        val data = VisitData(listOf(obs.visit), listOf(waiting), listOf(obs.result), emptyList(), emptyList())
        assertEquals(listOf(obs.result), data.resultsFor(waiting.id))
        assertTrue(data.observations().isEmpty())
    }

    private fun CheckObservation.withKnownFenoContext() = copy(
        check = check.copy(exacerbation = FindingCondition.NO, systemicSteroids = FindingCondition.NO),
    )

    private fun reading(
        metric: CheckMetric,
        value: String,
        unit: String,
        visitDay: Long,
        sampleDay: Long? = null,
        subject: String = "",
        phase: SpirometryPhase = SpirometryPhase.UNKNOWN,
    ): TrendReading {
        val visit = Visit("visit-$visitDay", visitDay)
        val check = VisitCheck("check-$visitDay", visit.id, metric.kind, CheckStatus.RECORDED, sampleDay)
        val result = VisitCheckResult("result-$visitDay", check.id, 0, metric, subject, phase, value, unit)
        return CheckObservation(visit, check, result).trendReadings().single()
    }
}
