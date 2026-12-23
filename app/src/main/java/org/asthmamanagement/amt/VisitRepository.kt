package org.asthmamanagement.amt

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import kotlinx.coroutines.flow.map

@Dao
internal interface VisitDao {
    @Query("SELECT * FROM visits ORDER BY day DESC, recordedAt DESC")
    suspend fun visits(): List<Visit>

    @Query("SELECT * FROM visit_checks ORDER BY sampleDay DESC, recordedAt DESC")
    suspend fun checks(): List<VisitCheck>

    @Query("SELECT * FROM visit_check_results ORDER BY position")
    suspend fun results(): List<VisitCheckResult>

    @Query("SELECT * FROM visit_prescription_links ORDER BY eventId")
    suspend fun prescriptionLinks(): List<VisitPrescriptionLink>

    @Query("SELECT * FROM visit_discomfort_links ORDER BY discomfortId")
    suspend fun discomfortLinks(): List<VisitDiscomfortLink>

    @Query("SELECT * FROM visits WHERE id = :id")
    suspend fun visit(id: String): Visit?

    @Query("SELECT * FROM visit_checks WHERE id = :id")
    suspend fun check(id: String): VisitCheck?

    @Query("DELETE FROM visit_check_results WHERE checkId = :check")
    suspend fun clearResults(check: String)

    @Query("DELETE FROM visit_prescription_links WHERE visitId = :visit")
    suspend fun clearPrescriptions(visit: String)

    @Query("DELETE FROM visit_discomfort_links WHERE discomfortId = :id")
    suspend fun unlinkDiscomfort(id: String)

    @Upsert suspend fun save(visit: Visit)
    @Upsert suspend fun save(check: VisitCheck)
    @Insert suspend fun addResults(results: List<VisitCheckResult>)
    @Insert suspend fun addPrescriptionLinks(links: List<VisitPrescriptionLink>)
    @Upsert suspend fun save(link: VisitDiscomfortLink)
}

internal class VisitRepository(private val db: AmtDatabase) {
    private val dao = db.visitDao()

    val data = db.invalidationTracker.createFlow(
        "visits", "visit_checks", "visit_check_results", "visit_prescription_links", "visit_discomfort_links",
    ).map {
        db.withTransaction {
            VisitData(dao.visits(), dao.checks(), dao.results(), dao.prescriptionLinks(), dao.discomfortLinks())
        }
    }

    suspend fun save(visit: Visit, eventIds: List<String>) = db.withTransaction {
        require(visit.nextDay == null || visit.nextDay >= visit.day) { "下次复查日期须在本次就诊当天或之后。" }
        require((visit.prescriptionStatus == VisitPrescriptionStatus.CHANGED) == eventIds.isNotEmpty()) {
            "选为「有调整」时，请关联至少一条处方变化。"
        }
        val links = dao.prescriptionLinks()
        require(links.none { it.eventId in eventIds && it.visitId != visit.id }) {
            "有处方变化已关联其他就诊。请先解除原关联。"
        }
        val recordedAt = dao.visit(visit.id)?.recordedAt ?: System.currentTimeMillis()
        dao.save(visit.copy(recordedAt = recordedAt))
        dao.clearPrescriptions(visit.id)
        dao.addPrescriptionLinks(eventIds.distinct().map { VisitPrescriptionLink(it, visit.id) })
    }

    suspend fun save(check: VisitCheck, results: List<VisitCheckResult>) = db.withTransaction {
        require(dao.visit(check.visitId) != null) { "请先保存就诊。" }
        require(check.kind != CheckKind.OTHER || check.customName.isNotBlank()) { "请填写检查名称。" }
        require(check.status != CheckStatus.RECORDED || results.isNotEmpty()) { "请添加至少一项结果。" }
        results.forEach { result ->
            require(result.metric.kind == check.kind) { "结果指标须属于当前检查项目。" }
            val needsSubject = result.metric in setOf(CheckMetric.SPECIFIC_IGE, CheckMetric.OTHER)
            require(!needsSubject || result.subject.isNotBlank()) { "请填写过敏原或自定义指标名称。" }
            require(listOf(
                result.rawValue, result.flag, result.grade, result.predictedPercent, result.zScore,
            ).any { it.isNotBlank() }) { "每项结果至少填写报告原值、标记、分级、预计值百分比或 z 分数之一。" }
        }
        val existing = dao.check(check.id)
        require(existing == null || existing.visitId == check.visitId)
        val recordedAt = existing?.recordedAt ?: System.currentTimeMillis()
        dao.save(check.copy(recordedAt = recordedAt))
        if (check.status == CheckStatus.RECORDED) {
            dao.clearResults(check.id)
            dao.addResults(results.mapIndexed { position, result -> result.copy(checkId = check.id, position = position) })
        }
    }

    suspend fun linkDiscomfort(id: String, visitId: String?) = db.withTransaction {
        if (visitId == null) dao.unlinkDiscomfort(id)
        else dao.save(VisitDiscomfortLink(id, visitId))
    }
}
