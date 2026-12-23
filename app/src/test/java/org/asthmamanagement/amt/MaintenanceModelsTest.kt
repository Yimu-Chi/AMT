package org.asthmamanagement.amt

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceModelsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 18).toEpochDay()
    private val morning = PrescriptionSlot("v1", "morning", 0, "早上", 8 * 60, true)
    private val evening = PrescriptionSlot("v1", "evening", 1, "晚上", 20 * 60, true)
    private val bedtime = PrescriptionSlot("v1", "bedtime", 2, "睡前", null, true)
    private val first = Prescription("v1", "v1", "测试药", "片剂", "测试规格", "1", "片", day - 2, null, "")

    @Test
    fun earlyCheckInSkipsMorningAndLateCallbackFindsBothEveningDosesOnce() {
        val second = evening.copy(id = "second", position = 3)
        val checked = DoseCheckIn("v1", day, "morning", morning.minute, true, at(day, 7, 55).toEpochMilli(), zone.id)
        val morningTime = at(day, 8)
        val eveningTime = at(day, 20)
        val later = at(day, 20, 10)
        val data = data(slots = listOf(morning, evening, bedtime, second), checks = listOf(checked))

        assertTrue(data.dueBetween(morningTime, at(day, 9), zone).isEmpty())
        assertEquals(eveningTime, data.nextAfter(at(day, 7, 55), zone))
        assertEquals(listOf("evening", "second"), data.dueBetween(eveningTime, later, zone).map { it.key.slotId })

        val sent = listOf(DoseNotice("v1", day, "evening", 1_200), DoseNotice("v1", day, "second", 1_200))
        val after = data(slots = listOf(morning, evening, bedtime, second), checks = listOf(checked), notices = sent)
        assertTrue(after.dueBetween(eveningTime, later, zone).isEmpty())
        assertTrue(after.noticeIsCurrent(DoseKey("v1", day, "evening"), day))
    }

    @Test
    fun replacementPreservesOldCheckInButOldCallbacksAreIgnored() {
        val stop = first.copy(stopDay = day)
        val replaced = first.copy(id = "v2", startDay = day)
        val actual = at(day + 1, 0, 5)
        val old = DoseCheckIn("v1", day, "evening", 1_200, true, actual.toEpochMilli(), zone.id)
        val data = data(
            prescriptions = listOf(stop, replaced),
            slots = listOf(morning, evening, evening.copy(versionId = "v2", minute = 1_260)),
            checks = listOf(old),
            notices = listOf(DoseNotice("v1", day, "morning", 480)),
        )
        assertEquals(listOf(stop), data.on(day - 1))
        assertEquals(listOf(replaced), data.on(day))
        val archived = checkNotNull(data.dose(old.key))
        assertTrue(archived.archived)
        assertEquals(1_200, archived.minute)
        assertEquals(actual.toEpochMilli(), archived.entry?.actualAt)
        assertFalse(data.noticeIsCurrent(DoseKey("v1", day, "morning"), day))
        assertTrue(data.dueBetween(at(day, 20), at(day, 20, 30), zone).isEmpty())
        assertNull(data.dose(DoseKey("v1", day, "morning")))
        assertEquals(at(day, 21), data.nextAfter(at(day, 20), zone))
    }

    @Test
    fun timeChangeKeepsPriorPlannedTimeAndUntimedDosesCanBeConfirmed() {
        val checked = DoseCheckIn("v1", day, "bedtime", null, false, null, null)
        val data = data(
            checks = listOf(checked),
            times = listOf(DoseTimeChange("v1", "evening", day + 1, null),
                DoseTimeChange("v1", "bedtime", day + 1, 1_380)),
        )
        assertEquals("确认漏用", data.dose(checked.key)?.state(at(day, 21), zone))
        assertNull(data.dose(checked.key)?.minute)
        assertEquals(1_200, data.dose(DoseKey("v1", day, "evening"))?.minute)
        assertNull(data.dose(DoseKey("v1", day + 1, "evening"))?.minute)
        assertEquals(1_380, data.dose(DoseKey("v1", day + 1, "bedtime"))?.minute)
        val eveningDose = checkNotNull(data.dose(DoseKey("v1", day, "evening")))
        assertEquals(day, timeChangeDay(eveningDose, day, at(day, 19), zone))
        assertEquals(day + 1, timeChangeDay(eveningDose, day, at(day, 20), zone))
    }

    @Test
    fun backdatedMultiDrugChangePreviewsBoundariesAndKeepsLaterVersion() {
        val later = first.copy(id = "later", startDay = day + 2)
        val prior = first.copy(stopDay = later.startDay)
        val plan = data(prescriptions = listOf(later, prior))
        val replace = replacement()
        val added = replace.copy(id = "extra", beforeId = null, name = "第二种测试药")
        val input = PrescriptionChangeInput("event", day - 1, setOf(PrescriptionReason.OTHER), "", listOf(replace, added))
        val preview = plan.preview(input)
        assertEquals(listOf("v1", null), preview.map { it.changes.beforeId })
        assertEquals(later.startDay, preview.first().after?.stopDay)
        assertEquals(day - 1, preview.first().changes.revisedStop)
        assertEquals("evening", preview.first().slots.single().id)
        assertNull(preview.last().after?.stopDay)
    }

    @Test
    fun nextReminderUsesFutureSettingsAndCurrentLocalTime() {
        val data = data(
            slots = listOf(bedtime),
            times = listOf(DoseTimeChange("v1", "bedtime", day + 3, 1_380)),
        )
        assertEquals(at(day + 3, 23), data.nextAfter(at(day, 21), zone))
        val utc = ZoneId.of("UTC")
        assertEquals(at(day + 3, 23, zone = utc), data.nextAfter(at(day, 21), utc))
    }

    @Test
    fun daylightSavingGapShiftsForwardAndOverlapUsesTheFirstOccurrence() {
        val ny = ZoneId.of("America/New_York")
        val spring = LocalDate.of(2026, 3, 8).toEpochDay()
        val fall = LocalDate.of(2026, 11, 1).toEpochDay()
        val data = data(
            prescriptions = listOf(first.copy(startDay = spring)),
            slots = listOf(morning.copy(minute = 150)),
            times = listOf(DoseTimeChange("v1", "morning", fall, 90)),
        )
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), data.dose(DoseKey("v1", spring, "morning"))?.scheduledAt(ny))
        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), data.dose(DoseKey("v1", fall, "morning"))?.scheduledAt(ny))
    }

    private fun replacement() = PrescriptionDraft(
        "v2", "v1", name = first.name, form = first.form, strength = first.strength,
        amount = "2", unit = first.unit, slots = listOf(SlotDraft("evening", evening.label, evening.minute)),
    )

    private fun at(day: Long, hour: Int, minute: Int = 0, zone: ZoneId = this.zone): Instant =
        LocalDate.ofEpochDay(day).atTime(hour, minute).atZone(zone).toInstant()

    private fun data(
        prescriptions: List<Prescription> = listOf(first),
        slots: List<PrescriptionSlot> = listOf(morning, evening, bedtime),
        checks: List<DoseCheckIn> = emptyList(),
        notices: List<DoseNotice> = emptyList(),
        times: List<DoseTimeChange> = emptyList(),
    ) = MaintenanceData(prescriptions, slots, times, emptyList(), emptyList(), checks, notices)
}
