package org.asthmamanagement.amt

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyModelsTest {
    private val tuesday = LocalDate.of(2026, 12, 15).toEpochDay()
    private val monday = tuesday - 1

    @Test
    fun sameModelCanistersHaveIndependentBalancesAndTestPolicy() {
        val home = canister(id = "home")
        val pocket = canister(id = "pocket")
        val rows = listOf(use("home", SprayKind.RELIEF, 2), use("home", SprayKind.TEST, 1), use("pocket", SprayKind.RELIEF, 5))
        val data = DailyData(listOf(home, pocket), rows, emptyList())
        assertEquals(197L, home.balance(data.usesFor(home)).remaining)
        assertEquals(195L, pocket.balance(data.usesFor(pocket)).remaining)
        assertEquals(198L, home.copy(testPolicy = TestSprayPolicy.EXCLUDE).balance(data.usesFor(home)).remaining)
    }

    @Test
    fun unknownHistoryOrUnknownTestRuleLeavesCountsVisible() {
        val rows = listOf(use("home", SprayKind.RELIEF, 2), use("home", SprayKind.TEST, 1))
        val unknownHistory = canister().copy(startingUsage = StartingUsage.UNKNOWN, baselineSprays = null).balance(rows)
        assertNull(unknownHistory.remaining)
        assertEquals(2L, unknownHistory.inhaled)
        assertEquals(1L, unknownHistory.tested)
        assertFalse(unknownHistory.pendingTestPolicy)
        val unknownPolicy = canister().copy(testPolicy = TestSprayPolicy.UNKNOWN)
        assertEquals(200L, unknownPolicy.balance(emptyList()).remaining)
        assertNull(unknownPolicy.balance(rows).remaining)
        assertTrue(unknownPolicy.balance(rows).pendingTestPolicy)
    }

    @Test
    fun baselineCreditAvoidsDoubleCountingAndCorrectionChangesTotal() {
        val original = canister().copy(startingUsage = StartingUsage.KNOWN, baselineSprays = 20)
        val covered = use("home", SprayKind.RELIEF, 2).copy(day = monday, historyCredit = 2)
        assertEquals(180L, original.balance(emptyList()).remaining)
        assertEquals(180L, original.balance(listOf(covered)).remaining)
        assertEquals(18L, original.balance(listOf(covered)).unitemizedHistory)
        assertEquals(179L, original.balance(listOf(covered.copy(sprays = 3))).remaining)
        assertEquals(0L, original.balance(listOf(covered.copy(sprays = 999))).remaining)
    }

    @Test
    fun symptomLinkUsesSameLedgerEntryAndOmitTestSprays() {
        val relief = use("home", SprayKind.RELIEF, 2)
        val test = use("home", SprayKind.TEST, 1)
        val records = listOf(night("1", woke = true).copy(reliefId = relief.id),
            night("2", early = true).copy(reliefId = relief.id))
        val updated = relief.copy(sprays = 3)
        val data = DailyData(listOf(canister()), listOf(updated, test), records)
        assertEquals(listOf(updated), data.reliefIn(tuesday..tuesday))
        assertTrue(records.all { data.use(it.reliefId) == updated })
        assertEquals(196L, canister().balance(data.usesFor(canister())).remaining)
    }

    @Test
    fun midnightEpisodesCountSymptomsAndUniqueAffectedNights() {
        val records = listOf(
            night("1", woke = true).copy(asthmaSymptoms = AsthmaSymptom.COUGH.flag or AsthmaSymptom.TIGHTNESS.flag),
            night("2", early = true).copy(asthmaSymptoms = AsthmaSymptom.WHEEZE.flag),
            night("3").copy(sleepImpact = SleepImpact.UNSURE),
        )
        val stats = summarizeDiscomfort(records)
        assertEquals(SymptomCounts(3, 1, mapOf("咳嗽" to 2, "胸闷" to 1, "喘息" to 1)), stats.nighttime)
        assertEquals(1, stats.affectedNights)
        assertEquals(1, stats.wakingNights)
        assertEquals(1, stats.earlyNights)
        assertEquals(1, stats.uncertainNights)
        assertTrue(records.all { it.day == tuesday && it.statisticsDay == monday })
    }

    @Test
    fun otherDiscomfortLeavesAsthmaStatisticsAfterReclassification() {
        val asthma = night("1", woke = true)
        val other = asthma.copy(id = "2", kind = DiscomfortKind.OTHER, customSymptoms = "头痛")
        val data = DailyData(emptyList(), emptyList(), listOf(asthma, other))
        assertEquals(listOf(asthma), data.symptomsIn(DiscomfortKind.ASTHMA, monday..monday))
        assertEquals(listOf(other), data.symptomsIn(DiscomfortKind.OTHER, monday..monday))
        assertEquals(mapOf("头痛" to 1), summarizeDiscomfort(listOf(other)).nighttime.symptoms)
    }

    @Test
    fun dangerShowsEmergencyWithoutAPlanAndPlanReasonsKeepOriginalText() {
        val danger = night("1").copy(danger = true)
        assertEquals(AlertLevel.URGENT, symptomAlertReasons(danger, null).single().level)
        val plan = ActionPlan(tuesday, null, ThresholdUnit.ABSOLUTE, "400", "250", redAction = "红区行动原文", yellowAction = "黄区行动原文")
        val reasons = symptomAlertReasons(danger.copy(yellowCondition = "黄区症状条件"), plan)
        assertEquals(listOf(AlertLevel.URGENT, AlertLevel.YELLOW), reasons.map { it.level })
        assertEquals(listOf("红区行动原文", "黄区行动原文"), reasons.map { it.action })
    }

    private fun canister(id: String = "home") = Canister(
        id, "测试药", "200 喷", "", 200, null, true, tuesday, 600, StartingUsage.NEW, 0, TestSprayPolicy.COUNT,
    )

    private fun use(canister: String, kind: SprayKind, sprays: Int) = SprayUse(
        "$canister-$kind", canister, kind, tuesday, 700, sprays, 0, 0L, "Asia/Shanghai",
    )

    private fun night(id: String, woke: Boolean = false, early: Boolean = false) = Discomfort(
        id = id, kind = DiscomfortKind.ASTHMA, day = tuesday, minute = 120, nightOf = monday,
        asthmaSymptoms = AsthmaSymptom.COUGH.flag, customSymptoms = "", sleepImpact = SleepImpact.YES,
        wokeDuringNight = woke, wokeEarly = early, sleepNote = "", before = "", after = "",
        suspectedTrigger = "", duration = "", response = "", result = "", note = "", danger = false,
        yellowCondition = "", redCondition = "", reliefId = null, recordedAtMillis = 0L, recordedZone = "Asia/Shanghai",
    )
}
