package org.asthmamanagement.amt

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlModelsTest {
    private val end = LocalDate.of(2026, 12, 17).toEpochDay()

    @Test
    fun predictionMatchesFourDocumentedExamples() {
        val predictions = listOf(
            predictedPef(40, 175.0, SexBranch.MALE),
            predictedPef(40, 160.0, SexBranch.FEMALE),
            predictedPef(10, 140.0, SexBranch.MALE),
            predictedPef(10, 140.0, SexBranch.FEMALE),
        )
        assertEquals(listOf("571.85", "388.80", "313.50", "291.80"),
            predictions.map { it.setScale(2).toPlainString() })
        assertEquals(listOf(572, 389, 314, 292),
            predictions.map { it.setScale(0, RoundingMode.HALF_UP).toInt() })
    }

    @Test
    fun predictionUsesAgeAtMeasurementAndEffectiveHeight() {
        val birthday = LocalDate.ofEpochDay(end).minusYears(15).toEpochDay()
        val data = ControlData(
            profile = Profile(birthDay = birthday, sex = SexBranch.MALE, populationReference = true),
            measurements = listOf(BodyMeasurement(end, null, 44.0), BodyMeasurement(end - 5, 140.0, 43.0)),
        )
        assertEquals(Prediction(predictedPef(14, 140.0, SexBranch.MALE), 14, 140.0),
            data.prediction(end - 1, Instrument.MINI_METER))
        assertEquals(Prediction(predictedPef(15, 140.0, SexBranch.MALE), 15, 140.0),
            data.prediction(end, Instrument.MINI_METER))
        assertNull(data.prediction(end - 6, Instrument.MINI_METER))
        assertNull(data.prediction(end, Instrument.UNKNOWN))
        assertNull(data.prediction(end, Instrument.SPIROMETER))
        assertNull(data.copy(profile = data.profile.copy(populationReference = false)).prediction(end, Instrument.MINI_METER))
        for (age in listOf(4L, 86L)) {
            val birth = LocalDate.ofEpochDay(end).minusYears(age).toEpochDay()
            assertNull(data.copy(profile = data.profile.copy(birthDay = birth)).prediction(end, Instrument.MINI_METER))
        }
    }

    @Test
    fun profileAndChartUseEffectiveHeightEvenWithoutReadings() {
        val profile = Profile(
            birthDay = LocalDate.ofEpochDay(end).minusYears(40).toEpochDay(),
            sex = SexBranch.MALE, populationReference = true, instrument = Instrument.MINI_METER,
        )
        val data = ControlData(
            profile = profile,
            measurements = listOf(BodyMeasurement(end, 175.0, 80.0), BodyMeasurement(end - 5, 170.0, 75.0)),
        )
        assertEquals(BigDecimal(572), data.predictionForProfile(end)?.roundedValue)
        assertEquals(data.predictionForProfile(end), data.predictionOnChart(end))
        assertEquals(170.0, data.predictionOnChart(end - 1)?.height)
        assertNull(data.predictionOnChart(end - 6))
        assertEquals(data.predictionForProfile(end), data.copy(
            measurements = listOf(BodyMeasurement(end, 175.0, 85.0)),
        ).predictionForProfile(end))
    }

    @Test
    fun chartHonorsTheRecordedInstrumentWhenReadingsExist() {
        val profile = Profile(
            birthDay = LocalDate.ofEpochDay(end).minusYears(40).toEpochDay(),
            sex = SexBranch.MALE, populationReference = true, instrument = Instrument.MINI_METER,
        )
        val sample = reading(end, Slot.MORNING, 360)
        val data = ControlData(
            profile = profile,
            measurements = listOf(BodyMeasurement(end, 175.0, null)),
            readings = listOf(sample.copy(instrument = Instrument.SPIROMETER)),
        )
        assertNull(data.predictionOnChart(end))
        assertEquals(BigDecimal(572), data.predictionForProfile(end)?.roundedValue)
        val updatedProfile = profile.copy(instrument = Instrument.UNKNOWN)
        val measured = data.copy(profile = updatedProfile, readings = listOf(sample))
        assertNull(measured.predictionForProfile(end))
        assertEquals(BigDecimal(572), measured.predictionOnChart(end)?.roundedValue)
    }

    @Test
    fun planVersionsAndCustomBoundariesApplyOnReadingDate() {
        val original = ActionPlan(end - 5, 500, ThresholdUnit.PERCENT, "80", "50")
        val revised = ActionPlan(end, null, ThresholdUnit.ABSOLUTE, "450", "300",
            yellowBoundaryGreen = false, redBoundaryYellow = false)
        val data = ControlData(plans = listOf(revised, original))
        assertNull(data.planOn(end - 6))
        assertEquals(Zone.GREEN, data.planOn(end - 1)?.zone(400))
        assertEquals(Zone.YELLOW, data.planOn(end - 1)?.zone(250))
        assertEquals(Zone.YELLOW, data.planOn(end)?.zone(450))
        assertEquals(Zone.RED, data.planOn(end)?.zone(300))
    }

    @Test
    fun incompleteDaysStayVisibleAndLeaveCoverage() {
        val morning = reading(end, Slot.MORNING, 360)
        val evening = reading(end, Slot.EVENING, 420)
        val complete = ControlData(readings = listOf(morning, evening))
        assertEquals("15.4%", complete.variation(end, Window.DAY).average?.displayPercent())
        for (window in Window.entries) assertEquals(1, complete.variation(end, window).coverage)
        val missing = complete.copy(readings = listOf(morning))
        assertEquals(listOf(morning), missing.readingsOn(end))
        for (window in Window.entries) {
            assertEquals(0, missing.variation(end, window).coverage)
            assertNull(missing.variation(end, window).average)
        }
    }

    @Test
    fun adultWeeklyGradingRequiresSevenDaysAndExactThreshold() {
        val baseline = (end - 6..end).flatMap {
            listOf(reading(it, Slot.MORNING, 380), reading(it, Slot.EVENING, 420))
        }
        val exact = ControlData(profile = Profile(adultGrading = true), readings = baseline)
        val result = exact.variation(end, Window.WEEK)
        assertEquals(0, result.average?.compareTo(BigDecimal.TEN))
        assertEquals(WeekGrade.NORMAL, exact.weekGrade(end, result))
        val high = exact.copy(readings = baseline.dropLast(1) + reading(end, Slot.EVENING, 421))
        val highResult = high.variation(end, Window.WEEK)
        assertEquals("10.03%", highResult.average?.displayPercent(weekThreshold))
        assertEquals(WeekGrade.HIGH, high.weekGrade(end, highResult))
        val gap = high.copy(readings = high.readings.dropLast(1))
        val incomplete = gap.variation(end, Window.WEEK)
        assertEquals("完整 6/7 天", incomplete.coverageText)
        assertEquals(WeekGrade.INSUFFICIENT, gap.weekGrade(end, incomplete))
        assertEquals(WeekGrade.NOT_APPLICABLE, high.copy(profile = Profile()).weekGrade(end, highResult))
    }

    @Test
    fun missingDaysDoNotResetAnAdultWeekWarning() {
        assertTrue(nextWeekWarning(false, WeekGrade.HIGH))
        assertTrue(nextWeekWarning(true, WeekGrade.INSUFFICIENT))
        assertFalse(nextWeekWarning(true, WeekGrade.NORMAL))
    }

    @Test
    fun applicablePlanRuleTakesPrecedence() {
        val plan = ActionPlan(end, null, ThresholdUnit.ABSOLUTE, "400", "250")
        val rule = VariationRule(end, Window.WEEK, "12", Comparison.AT_LEAST, 5, AlertLevel.YELLOW, "原文")
        val data = ControlData(profile = Profile(adultGrading = true), plans = listOf(plan), rules = listOf(rule))
        val five = VariationSummary(Window.WEEK, 5, BigDecimal("12.0"))
        assertTrue(rule.matches(five))
        assertEquals(WeekGrade.NOT_APPLICABLE, data.weekGrade(end, five))
        assertFalse(rule.matches(five.copy(coverage = 4)))
        assertEquals(WeekGrade.INSUFFICIENT, data.weekGrade(end, five.copy(coverage = 4)))
    }

    @Test
    fun redReadingTriggersAlertWithZeroVariation() {
        val plan = ActionPlan(end, 500, ThresholdUnit.PERCENT, "80", "50", redAction = "计划原文")
        val data = ControlData(readings = listOf(reading(end, Slot.MORNING, 240), reading(end, Slot.EVENING, 240)))
        assertEquals("0.0%", data.variation(end, Window.DAY).average?.displayPercent())
        val alert = pefAlert(plan, 240)
        assertEquals(AlertLevel.URGENT, alert?.level)
        assertEquals("计划原文", alert?.action)
    }

    private fun reading(day: Long, slot: Slot, value: Int) =
        PefReading(day, slot, value, Instrument.MINI_METER, null, 0L, "Asia/Shanghai")
}
