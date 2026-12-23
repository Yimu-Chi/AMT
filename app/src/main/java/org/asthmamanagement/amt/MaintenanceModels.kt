package org.asthmamanagement.amt

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Entity(tableName = "prescriptions", indices = [Index("lineage", "startDay")])
internal data class Prescription(
    @PrimaryKey val id: String,
    val lineage: String,
    val name: String,
    val form: String,
    val strength: String,
    val amount: String,
    val unit: String,
    val startDay: Long,
    val stopDay: Long?,
    val instructions: String,
) {
    fun activeOn(day: Long) = day >= startDay && (stopDay == null || day < stopDay)
    val doseText get() = "$amount $unit"
    val interval get() = "${LocalDate.ofEpochDay(startDay)} 起 · " +
        (stopDay?.let { "${LocalDate.ofEpochDay(it)} 起停用" } ?: "未设停用日")
}

@Entity(
    tableName = "prescription_slots", primaryKeys = ["versionId", "id"],
    foreignKeys = [ForeignKey(entity = Prescription::class, parentColumns = ["id"], childColumns = ["versionId"])],
)
internal data class PrescriptionSlot(
    val versionId: String,
    val id: String,
    val position: Int,
    val label: String,
    val minute: Int?,
    val reminder: Boolean,
)

@Entity(
    tableName = "dose_time_changes", primaryKeys = ["versionId", "slotId", "startDay"],
    foreignKeys = [ForeignKey(
        entity = PrescriptionSlot::class,
        parentColumns = ["versionId", "id"], childColumns = ["versionId", "slotId"],
    )],
)
internal data class DoseTimeChange(val versionId: String, val slotId: String, val startDay: Long, val minute: Int?)

@Entity(tableName = "prescription_events")
internal data class PrescriptionEvent(
    @PrimaryKey val id: String,
    val day: Long,
    val recordedAt: Long,
    val reasons: String,
    val note: String,
)

@Entity(
    tableName = "prescription_event_changes", primaryKeys = ["eventId", "position"],
    foreignKeys = [ForeignKey(entity = PrescriptionEvent::class, parentColumns = ["id"], childColumns = ["eventId"])],
)
internal data class PrescriptionEventChange(
    val eventId: String,
    val position: Int,
    val beforeId: String?,
    val afterId: String?,
    val previousStop: Long?,
    val revisedStop: Long?,
    val afterStop: Long?,
)

@Entity(
    tableName = "dose_check_ins", primaryKeys = ["versionId", "day", "slotId"],
    foreignKeys = [ForeignKey(
        entity = PrescriptionSlot::class,
        parentColumns = ["versionId", "id"], childColumns = ["versionId", "slotId"],
    )],
    indices = [Index("versionId", "slotId"), Index("day")],
)
internal data class DoseCheckIn(
    val versionId: String,
    val day: Long,
    val slotId: String,
    val plannedMinute: Int?,
    val used: Boolean,
    val actualAt: Long?,
    val actualZone: String?,
) {
    val key get() = DoseKey(versionId, day, slotId)
}

@Entity(
    tableName = "dose_notices", primaryKeys = ["versionId", "day", "slotId"],
    foreignKeys = [ForeignKey(
        entity = PrescriptionSlot::class,
        parentColumns = ["versionId", "id"], childColumns = ["versionId", "slotId"],
    )],
    indices = [Index("versionId", "slotId")],
)
internal data class DoseNotice(val versionId: String, val day: Long, val slotId: String, val plannedMinute: Int) {
    val key get() = DoseKey(versionId, day, slotId)
}

internal data class DoseKey(val versionId: String, val day: Long, val slotId: String) : Serializable {
    val tag get() = "$versionId/$day/$slotId"
}

internal data class PlannedDose(
    val key: DoseKey,
    val prescription: Prescription,
    val slot: PrescriptionSlot,
    val minute: Int?,
    val entry: DoseCheckIn?,
    val archived: Boolean,
) {
    fun scheduledAt(zone: ZoneId): Instant? = minute?.let {
        LocalDate.ofEpochDay(key.day).atTime(LocalTime.ofSecondOfDay(it * 60L)).atZone(zone).toInstant()
    }

    fun state(now: Instant, zone: ZoneId) = when {
        entry?.used == true -> "已用"
        entry != null -> "确认漏用"
        scheduledAt(zone)?.let { it <= now } == true -> "到点未打卡"
        else -> "待打卡"
    }
}

internal class MaintenanceData(
    val prescriptions: List<Prescription>,
    slots: List<PrescriptionSlot>,
    timeChanges: List<DoseTimeChange>,
    val events: List<PrescriptionEvent>,
    val changes: List<PrescriptionEventChange>,
    entries: List<DoseCheckIn>,
    notices: List<DoseNotice>,
) {
    private val byId = prescriptions.associateBy { it.id }
    private val slotsByVersion = slots.groupBy { it.versionId }
    private val timesBySlot = timeChanges.groupBy { it.versionId to it.slotId }
    private val checked = entries.associateBy { it.key }
    private val checksByDay = entries.groupBy { it.day }
    private val notified = notices.associateBy { it.key }

    fun prescription(id: String?) = byId[id]
    fun on(day: Long) = prescriptions.filter { it.activeOn(day) }
    fun slotsFor(id: String) = slotsByVersion[id].orEmpty()
    fun timeOn(slot: PrescriptionSlot, day: Long): Int? {
        val revision = overrides(slot).lastOrNull { it.startDay <= day }
        return if (revision == null) slot.minute else revision.minute
    }

    fun overrides(slot: PrescriptionSlot) = timesBySlot[slot.versionId to slot.id].orEmpty()
    fun eventChanges(id: String) = changes.filter { it.eventId == id }

    fun dose(key: DoseKey): PlannedDose? {
        val prescription = byId[key.versionId] ?: return null
        val slot = slotsFor(key.versionId).firstOrNull { it.id == key.slotId } ?: return null
        val entry = checked[key]
        val active = prescription.activeOn(key.day)
        if (!active && entry == null) return null
        val minute = if (entry == null) timeOn(slot, key.day) else entry.plannedMinute
        return PlannedDose(key, prescription, slot, minute, entry, !active)
    }

    fun dosesOn(day: Long): List<PlannedDose> {
        val scheduled = on(day).flatMap { prescription ->
            slotsFor(prescription.id).map { DoseKey(prescription.id, day, it.id) }
        }
        return (scheduled + checksByDay[day].orEmpty().map { it.key }).distinct().mapNotNull(::dose)
            .sortedWith(compareBy({ it.minute ?: Int.MAX_VALUE }, { it.prescription.name }, { it.slot.position }))
    }

    fun eligible(dose: PlannedDose) = !dose.archived && dose.entry == null &&
        dose.slot.reminder && dose.minute != null && dose.key !in notified

    fun dueBetween(from: Instant, now: Instant, zone: ZoneId): List<PlannedDose> {
        val today = now.atZone(zone).toLocalDate().toEpochDay()
        val first = maxOf(today - 1, from.atZone(zone).toLocalDate().toEpochDay())
        return (first..today).flatMap(::dosesOn).filter { dose ->
            dose.prescription.activeOn(today) && eligible(dose) &&
                dose.scheduledAt(zone)?.let { it in from..now } == true
        }
    }

    fun nextAfter(now: Instant, zone: ZoneId): Instant? {
        val today = now.atZone(zone).toLocalDate().toEpochDay()
        return prescriptions.asSequence().filter { it.stopDay == null || it.stopDay > today }
            .flatMap { prescription ->
                slotsFor(prescription.id).asSequence().filter { it.reminder }.mapNotNull { slot ->
                    nextForSlot(prescription, slot, today, now, zone)
                }
            }.minOrNull()
    }

    private fun nextForSlot(
        prescription: Prescription, slot: PrescriptionSlot, today: Long, now: Instant, zone: ZoneId,
    ): Instant? {
        val first = maxOf(today, prescription.startDay)
        val stop = prescription.stopDay ?: Long.MAX_VALUE
        val starts = listOf(first) + overrides(slot).map { it.startDay }.filter { it > first && it < stop }
        for ((index, start) in starts.withIndex()) {
            if (timeOn(slot, start) == null) continue
            val end = starts.getOrElse(index + 1) { stop }
            for (day in start until end) {
                val dose = dose(DoseKey(prescription.id, day, slot.id)) ?: break
                val at = dose.scheduledAt(zone)
                if (eligible(dose) && at != null && at > now) return at
            }
        }
        return null
    }

    fun noticeIsCurrent(key: DoseKey, today: Long): Boolean {
        val dose = dose(key) ?: return false
        return !dose.archived && dose.prescription.activeOn(today) && dose.entry == null &&
            dose.slot.reminder && notified[key]?.plannedMinute == dose.minute
    }
}

internal enum class PrescriptionReason(val label: String) {
    WORSE("症状加重"), BETTER("控制好转"), TRIGGER("出现新的疑似诱因"),
    SIDE_EFFECT("药物不良反应"), OTHER("其他"), UNKNOWN("原因未记录"),
}

internal data class SlotDraft(
    val id: String, val label: String = "", val minute: Int? = null, val reminder: Boolean = true,
) : Serializable

internal data class PrescriptionDraft(
    val id: String,
    val beforeId: String? = null,
    val stop: Boolean = false,
    val name: String = "",
    val form: String = "",
    val strength: String = "",
    val amount: String = "",
    val unit: String = "",
    val stopDay: Long? = null,
    val instructions: String = "",
    val slots: List<SlotDraft> = emptyList(),
) : Serializable

internal data class PrescriptionChangeInput(
    val id: String,
    val day: Long,
    val reasons: Set<PrescriptionReason>,
    val note: String,
    val drafts: List<PrescriptionDraft>,
)

internal data class PrescriptionRevision(
    val before: Prescription?,
    val after: Prescription?,
    val slots: List<PrescriptionSlot>,
    val changes: PrescriptionEventChange,
)

internal fun MaintenanceData.preview(input: PrescriptionChangeInput): List<PrescriptionRevision> {
    require(input.drafts.isNotEmpty() && input.reasons.isNotEmpty()) { "请添加药物变化并选择原因。" }
    val selected = input.drafts.mapNotNull { it.beforeId }
    require(selected.distinct().size == selected.size) { "同一处方在本次变化中只能调整一次。" }
    return input.drafts.mapIndexed { position, draft ->
        val before = draft.beforeId?.let { id ->
            requireNotNull(prescription(id)?.takeIf { it.activeOn(input.day) }) { "有一条处方在所选生效日无效，请重新选择。" }
        }
        val nextStart = before?.let { existing ->
            prescriptions.filter { it.lineage == existing.lineage && it.startDay > input.day }
                .minOfOrNull { it.startDay }
        }
        val stopDay = draft.stopDay ?: nextStart
        val after = if (draft.stop) {
            require(before != null) { "请选择要停用的处方。" }
            null
        } else {
            require(listOf(draft.name, draft.form, draft.strength, draft.unit).all { it.isNotBlank() } &&
                draft.amount.decimalInput()?.signum() == 1
            ) { "请填写药名、剂型、规格、正数用量及单位。" }
            require((stopDay == null || stopDay > input.day) &&
                (nextStart == null || stopDay != null && stopDay <= nextStart)
            ) { "停用日须晚于生效日，且不得超过后续既有版本的生效日。" }
            require(draft.slots.isNotEmpty() && draft.slots.all { it.label.isNotBlank() }) { "请至少填写一个每日用药时段。" }
            Prescription(
                draft.id, before?.lineage ?: draft.id, draft.name.trim(), draft.form.trim(),
                draft.strength.trim(), draft.amount.trim(), draft.unit.trim(), input.day, stopDay, draft.instructions.trim(),
            )
        }
        val slots = if (after == null) emptyList() else draft.slots.mapIndexed { index, slot ->
            PrescriptionSlot(after.id, slot.id, index, slot.label.trim(), slot.minute, slot.reminder)
        }
        PrescriptionRevision(before, after, slots, PrescriptionEventChange(
            input.id, position, before?.id, after?.id, before?.stopDay, before?.let { input.day }, after?.stopDay,
        ))
    }
}
