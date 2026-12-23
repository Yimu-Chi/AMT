package org.asthmamanagement.amt

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.withTransaction
import java.time.LocalDate
import kotlinx.coroutines.flow.map

@Dao
internal interface DailyDao {
    @Query("SELECT * FROM canisters ORDER BY active DESC, baselineDay DESC, baselineMinute DESC, id")
    suspend fun canisters(): List<Canister>

    @Query("SELECT * FROM spray_uses ORDER BY day DESC, minute DESC, recordedAtMillis DESC")
    suspend fun uses(): List<SprayUse>

    @Query("SELECT * FROM discomforts ORDER BY day DESC, minute DESC, recordedAtMillis DESC")
    suspend fun records(): List<Discomfort>

    @Query("SELECT * FROM canisters WHERE id = :id")
    suspend fun canister(id: String): Canister?

    @Query("SELECT * FROM spray_uses WHERE id = :id")
    suspend fun use(id: String): SprayUse?

    @Query("SELECT * FROM discomforts WHERE id = :id")
    suspend fun record(id: String): Discomfort?

    @Query("SELECT COALESCE(SUM(historyCredit), 0) FROM spray_uses WHERE canisterId = :canisterId AND id != :excludeId")
    suspend fun historyCredits(canisterId: String, excludeId: String = ""): Long

    @Query("SELECT COUNT(*) FROM discomforts WHERE reliefId = :useId")
    suspend fun referenceCount(useId: String): Int

    @Upsert suspend fun save(canister: Canister)
    @Insert suspend fun insert(use: SprayUse)
    @Insert suspend fun insert(record: Discomfort)
    @Update suspend fun update(use: SprayUse)
    @Update suspend fun update(record: Discomfort)
}

internal class DailyRepository(private val db: AmtDatabase) {
    private val dao = db.dailyDao()

    val data = db.invalidationTracker.createFlow("canisters", "spray_uses", "discomforts")
        .map { db.withTransaction { DailyData(dao.canisters(), dao.uses(), dao.records()) } }

    suspend fun save(canister: Canister) = db.withTransaction {
        require(canister.capacity > 0 && canister.drug.isNotBlank() && canister.model.isNotBlank())
        require((canister.baselineSprays ?: 0) >= dao.historyCredits(canister.id)) {
            "建档历史用量小于已核销的喷数，请先检查相关流水。"
        }
        dao.save(canister)
    }

    suspend fun save(use: SprayUse, editing: Boolean) = db.withTransaction { saveUse(use, editing) }

    private suspend fun saveUse(use: SprayUse, editing: Boolean) {
        val previous = dao.use(use.id)
        if (!editing && previous != null) return
        require(!editing || previous != null)
        require(use.sprays > 0 && use.historyCredit >= 0 && use.minute in 0..1439)
        require(use.day <= LocalDate.now().toEpochDay())
        val canister = checkNotNull(dao.canister(use.canisterId))
        val others = dao.historyCredits(canister.id, use.id)
        require(others + use.historyCredit <= (canister.baselineSprays ?: 0)) {
            "已计入建档历史的喷数超出未列明的历史用量。"
        }
        val retainsCredit = previous != null && previous.canisterId == use.canisterId &&
            previous.historyCredit == use.historyCredit
        require(use.historyCredit == 0 || retainsCredit || canister.beforeBaseline(use.day, use.minute)) {
            "仅可为建档基准前已计入历史用量的流水核销喷数。"
        }
        if (use.kind == SprayKind.TEST) {
            require(dao.referenceCount(use.id) == 0) { "这条流水已关联不适记录。解除关联后才能更改为试喷。" }
        }
        if (editing) dao.update(use) else dao.insert(use)
    }

    suspend fun save(record: Discomfort, newRelief: SprayUse?, editing: Boolean) = db.withTransaction {
        val previous = dao.record(record.id)
        if (!editing && previous != null) return@withTransaction
        require(!editing || previous != null)
        require(record.day <= LocalDate.now().toEpochDay())
        require(record.nightOf == null || record.nightOf <= record.day)
        require((record.nightOf == null) == (record.sleepImpact == null))
        require(record.sleepImpact != SleepImpact.YES || record.wokeDuringNight || record.wokeEarly)
        require(record.symptoms.isNotEmpty() || record.yellowCondition.isNotBlank() || record.redCondition.isNotBlank())
        if (newRelief != null) {
            require(newRelief.id == record.reliefId && newRelief.kind == SprayKind.RELIEF)
            saveUse(newRelief, editing = false)
        }
        record.reliefId?.let { require(dao.use(it)?.kind == SprayKind.RELIEF) }
        if (editing) dao.update(record) else dao.insert(record)
    }
}
