package org.asthmamanagement.amt

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.map

@Dao
internal interface MaintenanceDao {
    @Query("SELECT * FROM prescriptions ORDER BY startDay DESC, name")
    suspend fun prescriptions(): List<Prescription>

    @Query("SELECT * FROM prescription_slots ORDER BY versionId, position")
    suspend fun slots(): List<PrescriptionSlot>

    @Query("SELECT * FROM dose_time_changes ORDER BY startDay")
    suspend fun times(): List<DoseTimeChange>

    @Query("SELECT * FROM prescription_events ORDER BY day DESC, recordedAt DESC")
    suspend fun events(): List<PrescriptionEvent>

    @Query("SELECT * FROM prescription_event_changes ORDER BY position")
    suspend fun changes(): List<PrescriptionEventChange>

    @Query("SELECT * FROM dose_check_ins")
    suspend fun checkIns(): List<DoseCheckIn>

    @Query("SELECT * FROM dose_notices")
    suspend fun notices(): List<DoseNotice>

    @Query("UPDATE prescriptions SET stopDay = :day WHERE id = :id")
    suspend fun close(id: String, day: Long)

    @Query("UPDATE prescription_slots SET reminder = :enabled WHERE versionId = :version AND id = :slot")
    suspend fun setReminder(version: String, slot: String, enabled: Boolean)

    @Query("DELETE FROM dose_check_ins WHERE versionId = :version AND day = :day AND slotId = :slot")
    suspend fun clearCheckIn(version: String, day: Long, slot: String)

    @Insert suspend fun add(prescription: Prescription)
    @Insert suspend fun addSlots(slots: List<PrescriptionSlot>)
    @Insert suspend fun add(event: PrescriptionEvent)
    @Insert suspend fun addChanges(changes: List<PrescriptionEventChange>)
    @Insert suspend fun add(notice: DoseNotice)
    @Upsert suspend fun save(entry: DoseCheckIn)
    @Upsert suspend fun save(time: DoseTimeChange)
}

internal class MaintenanceRepository(private val db: AmtDatabase) {
    private val dao = db.maintenanceDao()

    val data = db.invalidationTracker.createFlow(
        "prescriptions", "prescription_slots", "dose_time_changes", "prescription_events",
        "prescription_event_changes", "dose_check_ins", "dose_notices",
    ).map { snapshot() }

    suspend fun snapshot() = db.withTransaction {
        MaintenanceData(dao.prescriptions(), dao.slots(), dao.times(), dao.events(), dao.changes(), dao.checkIns(), dao.notices())
    }

    suspend fun save(input: PrescriptionChangeInput, confirmed: List<PrescriptionRevision>) = db.withTransaction {
        val current = snapshot()
        if (current.events.any { it.id == input.id }) return@withTransaction
        val changes = current.preview(input)
        require(changes == confirmed) { "处方已变化，请重新预览后保存。" }
        dao.add(PrescriptionEvent(input.id, input.day, System.currentTimeMillis(),
            input.reasons.joinToString("、") { it.label }, input.note.trim()))
        changes.forEach { revision ->
            revision.before?.let { dao.close(it.id, input.day) }
            revision.after?.let { dao.add(it); dao.addSlots(revision.slots) }
        }
        dao.addChanges(changes.map { it.changes })
    }

    suspend fun checkIn(key: DoseKey, used: Boolean?, actual: Instant?, zone: ZoneId) = db.withTransaction {
        val now = Instant.now()
        val today = now.atZone(zone).toLocalDate().toEpochDay()
        val dose = requireNotNull(snapshot().dose(key)) { "此剂次已随处方变化取消。" }
        require(key.day <= today) { "请到计划日期后再打卡。" }
        if (used == null) {
            require(!dose.archived) { "原处方已停用，请更正现有记录。" }
            dao.clearCheckIn(key.versionId, key.day, key.slotId)
        } else {
            require(!used || (actual != null && actual <= now)) { "实际用药时间不能晚于现在。" }
            dao.save(DoseCheckIn(key.versionId, key.day, key.slotId, dose.minute, used,
                actual?.takeIf { used }?.toEpochMilli(), zone.id.takeIf { used }))
        }
    }

    suspend fun setReminder(version: String, slot: String, enabled: Boolean) = db.withTransaction {
        dao.setReminder(version, slot, enabled)
    }

    suspend fun setTime(version: String, slotId: String, minute: Int?) = db.withTransaction {
        val data = snapshot()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone).toEpochDay()
        val dose = requireNotNull(data.dose(DoseKey(version, today, slotId))) { "此剂次今天已停用。" }
        require(!dose.archived) { "此剂次今天已停用。" }
        val day = timeChangeDay(dose, today, now, zone)
        require(dose.prescription.activeOn(day)) { "此处方在新时刻生效前已停用。" }
        dao.save(DoseTimeChange(version, slotId, day, minute))
        // A new explicit time replaces any setting previously queued for tomorrow.
        if (day == today && data.overrides(dose.slot).any { it.startDay == today + 1 }) {
            dao.save(DoseTimeChange(version, slotId, today + 1, minute))
        }
        if (dose.minute == null && minute != null) dao.setReminder(version, slotId, true)
    }

    suspend fun markNotified(dose: PlannedDose) {
        val (version, day, slot) = dose.key
        dao.add(DoseNotice(version, day, slot, checkNotNull(dose.minute)))
    }
}

internal fun timeChangeDay(dose: PlannedDose, today: Long, now: Instant, zone: ZoneId): Long =
    if (dose.entry != null || dose.scheduledAt(zone)?.let { it <= now } == true) today + 1 else today
