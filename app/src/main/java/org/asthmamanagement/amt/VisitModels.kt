package org.asthmamanagement.amt

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable

internal enum class VisitType(val label: String) {
    FOLLOW_UP("计划复查"), CLINIC("临时门诊"), EMERGENCY("急诊"), INPATIENT("住院"),
}

internal enum class VisitReason(val label: String, val bit: Int) {
    WORSE("症状加重", 1), TRIGGER("新疑似诱因", 2), SIDE_EFFECT("药物不良反应", 4), OTHER("其他", 8),
}

internal enum class VisitPrescriptionStatus(val label: String) {
    PENDING("待补录"), NONE("无调整"), CHANGED("有调整"),
}

@Entity(tableName = "visits", indices = [Index("day")])
internal data class Visit(
    @PrimaryKey val id: String,
    val day: Long,
    val type: VisitType = VisitType.FOLLOW_UP,
    val reasons: Int = 0,
    val reasonNote: String = "",
    val hospital: String = "",
    val department: String = "",
    val conclusion: String = "",
    val nextDay: Long? = null,
    val note: String = "",
    val prescriptionStatus: VisitPrescriptionStatus = VisitPrescriptionStatus.PENDING,
    val recordedAt: Long = 0,
) : Serializable {
    val title get() = "${eventDateTime(day, null)} · ${type.label}"
    val facility get() = listOf(hospital, department).filter { it.isNotBlank() }.joinToString(" · ")
}

internal enum class CheckKind(val label: String) {
    FENO("FeNO"), EOS("血嗜酸粒细胞"), IGE("IgE"), SPIROMETRY("肺功能"), OTHER("其他检查"),
}

internal enum class CheckStatus(val label: String) {
    PENDING("待出结果"), RECORDED("已录入"), NOT_DONE("未检查"),
}

internal enum class FindingCondition(val label: String) {
    UNKNOWN("未记录"), YES("是"), NO("否"),
}

internal enum class SpirometryPhase(val label: String) {
    UNKNOWN("阶段未注明"), PRE("舒张前"), POST("舒张后"),
}

internal enum class CheckMetric(val kind: CheckKind, val label: String, val defaultUnit: String) {
    FENO(CheckKind.FENO, "FeNO", "ppb"),
    EOS_ABSOLUTE(CheckKind.EOS, "嗜酸粒细胞绝对计数", "×10⁹/L"),
    EOS_PERCENT(CheckKind.EOS, "嗜酸粒细胞百分比", "%"),
    TOTAL_IGE(CheckKind.IGE, "总 IgE", "IU/mL"),
    SPECIFIC_IGE(CheckKind.IGE, "特异性 IgE", "kUA/L"),
    FEV1(CheckKind.SPIROMETRY, "FEV₁", "L"),
    FVC(CheckKind.SPIROMETRY, "FVC", "L"),
    FEV1_FVC(CheckKind.SPIROMETRY, "FEV₁/FVC", "%"),
    OTHER(CheckKind.OTHER, "自定义指标", ""),
}

@Entity(
    tableName = "visit_checks",
    foreignKeys = [ForeignKey(
        entity = Visit::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("visitId")],
)
internal data class VisitCheck(
    @PrimaryKey val id: String,
    val visitId: String,
    val kind: CheckKind = CheckKind.FENO,
    val status: CheckStatus = CheckStatus.PENDING,
    val sampleDay: Long? = null,
    val customName: String = "",
    val exacerbation: FindingCondition = FindingCondition.UNKNOWN,
    val systemicSteroids: FindingCondition = FindingCondition.UNKNOWN,
    val note: String = "",
    val recordedAt: Long = 0,
) : Serializable {
    val title get() = if (kind == CheckKind.OTHER) customName else kind.label
}

@Entity(
    tableName = "visit_check_results",
    foreignKeys = [ForeignKey(
        entity = VisitCheck::class, parentColumns = ["id"], childColumns = ["checkId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("checkId")],
)
internal data class VisitCheckResult(
    @PrimaryKey val id: String,
    val checkId: String,
    val position: Int,
    val metric: CheckMetric,
    val subject: String = "",
    val phase: SpirometryPhase = SpirometryPhase.UNKNOWN,
    val rawValue: String = "",
    val unit: String = metric.defaultUnit,
    val reference: String = "",
    val flag: String = "",
    val grade: String = "",
    val predictedPercent: String = "",
    val zScore: String = "",
) : Serializable {
    val title get() = when (metric) {
        CheckMetric.OTHER -> subject
        CheckMetric.SPECIFIC_IGE -> "${metric.label} · $subject"
        else -> metric.label
    }
    val reported get() = listOf(rawValue, unit.takeIf { rawValue.isNotBlank() }.orEmpty())
        .filter { it.isNotBlank() }.joinToString(" ").ifBlank { "原值未填" }
}

@Entity(
    tableName = "visit_prescription_links",
    foreignKeys = [
        ForeignKey(entity = Visit::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = PrescriptionEvent::class, parentColumns = ["id"], childColumns = ["eventId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("visitId")],
)
internal data class VisitPrescriptionLink(@PrimaryKey val eventId: String, val visitId: String)

@Entity(
    tableName = "visit_discomfort_links",
    foreignKeys = [
        ForeignKey(entity = Visit::class, parentColumns = ["id"], childColumns = ["visitId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Discomfort::class, parentColumns = ["id"], childColumns = ["discomfortId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("visitId")],
)
internal data class VisitDiscomfortLink(@PrimaryKey val discomfortId: String, val visitId: String)

internal class VisitData(
    val visits: List<Visit>,
    checks: List<VisitCheck>,
    results: List<VisitCheckResult>,
    prescriptions: List<VisitPrescriptionLink>,
    discomforts: List<VisitDiscomfortLink>,
) {
    private val byId = visits.associateBy { it.id }
    private val checkById = checks.associateBy { it.id }
    private val checksByVisit = checks.groupBy { it.visitId }
    private val resultsByCheck = results.groupBy { it.checkId }
    private val prescriptionByVisit = prescriptions.groupBy { it.visitId }
    private val discomfortByVisit = discomforts.groupBy { it.visitId }
    private val visitByEvent = prescriptions.associate { it.eventId to it.visitId }
    private val visitByDiscomfort = discomforts.associate { it.discomfortId to it.visitId }

    fun visit(id: String?) = byId[id]
    fun check(id: String?) = checkById[id]
    fun checksFor(id: String) = checksByVisit[id].orEmpty()
    fun resultsFor(id: String) = resultsByCheck[id].orEmpty()
    fun eventsFor(id: String) = prescriptionByVisit[id].orEmpty().map { it.eventId }
    fun discomfortsFor(id: String) = discomfortByVisit[id].orEmpty().map { it.discomfortId }
    fun forEvent(id: String) = visit(visitByEvent[id])
    fun forDiscomfort(id: String) = visit(visitByDiscomfort[id])

    fun observations(): List<CheckObservation> = visits.flatMap { visit ->
        checksFor(visit.id).filter { it.status == CheckStatus.RECORDED }.flatMap { check ->
            resultsFor(check.id).map { result -> CheckObservation(visit, check, result) }
        }
    }
}
