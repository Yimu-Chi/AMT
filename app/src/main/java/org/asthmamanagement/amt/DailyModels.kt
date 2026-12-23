package org.asthmamanagement.amt

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.time.LocalTime

internal enum class StartingUsage(val label: String) {
    NEW("全新"), KNOWN("已用且喷数已知"), UNKNOWN("历史用量未知")
}

internal enum class TestSprayPolicy(val label: String) {
    COUNT("计入"), EXCLUDE("不计入"), UNKNOWN("按说明书确认")
}

internal enum class SprayKind(val label: String) {
    RELIEF("缓解用药"), TEST("试喷")
}

@Entity(tableName = "canisters")
internal data class Canister(
    @PrimaryKey val id: String,
    val drug: String,
    val model: String,
    val nickname: String,
    val capacity: Int,
    val startedDay: Long?,
    val active: Boolean,
    val baselineDay: Long,
    val baselineMinute: Int,
    val startingUsage: StartingUsage,
    val baselineSprays: Int?,
    val testPolicy: TestSprayPolicy,
) {
    val title: String get() = if (nickname.isBlank()) drug else "$nickname · $drug"

    fun beforeBaseline(day: Long, minute: Int?): Boolean =
        day < baselineDay || (day == baselineDay && (minute == null || minute <= baselineMinute))
}

@Entity(
    tableName = "spray_uses",
    foreignKeys = [ForeignKey(entity = Canister::class, parentColumns = ["id"], childColumns = ["canisterId"])],
    indices = [Index("canisterId")],
)
internal data class SprayUse(
    @PrimaryKey val id: String,
    val canisterId: String,
    val kind: SprayKind,
    val day: Long,
    val minute: Int,
    val sprays: Int,
    val historyCredit: Int,
    val recordedAtMillis: Long,
    val recordedZone: String,
)

internal data class CanisterBalance(
    val remaining: Long?,
    val inhaled: Long,
    val tested: Long,
    val pendingTestPolicy: Boolean,
    val unitemizedHistory: Long?,
) {
    val label: String get() = remaining?.let { "估算剩余 $it 喷" } ?: "余量未知"
}

internal fun Canister.balance(uses: List<SprayUse>): CanisterBalance {
    val inhaled = uses.filter { it.kind == SprayKind.RELIEF }.sumOf { it.sprays.toLong() }
    val tested = uses.filter { it.kind == SprayKind.TEST }.sumOf { it.sprays.toLong() }
    val pending = testPolicy == TestSprayPolicy.UNKNOWN && tested > 0
    // A historical credit removes the portion of this entry already in the baseline.
    // Subsequent corrections change actual consumption without silently changing that credit.
    val historical = baselineSprays?.minus(uses.sumOf { it.historyCredit.toLong() })
    val remaining = historical?.takeUnless { pending }?.let {
        val testCost = if (testPolicy == TestSprayPolicy.COUNT) tested else 0L
        (capacity - it - inhaled - testCost).coerceAtLeast(0)
    }
    return CanisterBalance(remaining, inhaled, tested, pending, historical)
}

internal enum class DiscomfortKind(val label: String) {
    ASTHMA("哮喘相关不适"), OTHER("其他不适")
}

internal enum class AsthmaSymptom(val label: String, val flag: Int) {
    COUGH("咳嗽", 1), WHEEZE("喘息", 2), TIGHTNESS("胸闷", 4), PAIN("胸痛", 8)
}

internal enum class SleepImpact(val label: String) {
    NONE("未影响睡眠"), YES("有影响"), UNSURE("不确定")
}

@Entity(
    tableName = "discomforts",
    foreignKeys = [ForeignKey(entity = SprayUse::class, parentColumns = ["id"], childColumns = ["reliefId"])],
    indices = [Index("reliefId")],
)
internal data class Discomfort(
    @PrimaryKey val id: String,
    val kind: DiscomfortKind,
    val day: Long,
    val minute: Int?,
    val nightOf: Long?,
    val asthmaSymptoms: Int,
    val customSymptoms: String,
    val sleepImpact: SleepImpact?,
    val wokeDuringNight: Boolean,
    val wokeEarly: Boolean,
    val sleepNote: String,
    val before: String,
    val after: String,
    val suspectedTrigger: String,
    val duration: String,
    val response: String,
    val result: String,
    val note: String,
    val danger: Boolean,
    val yellowCondition: String,
    val redCondition: String,
    val reliefId: String?,
    val recordedAtMillis: Long,
    val recordedZone: String,
) {
    val statisticsDay: Long get() = nightOf ?: day
    val symptoms: List<String> get() = buildList {
        if (kind == DiscomfortKind.ASTHMA) {
            addAll(AsthmaSymptom.entries.filter { asthmaSymptoms and it.flag != 0 }.map { it.label })
            if (danger) add("喘到难以说话")
        }
        if (customSymptoms.isNotBlank()) add(customSymptoms)
    }.distinct()
}

internal data class SymptomCounts(val events: Int, val dates: Int, val symptoms: Map<String, Int>)
internal data class DiscomfortSummary(
    val daytime: SymptomCounts,
    val nighttime: SymptomCounts,
    val affectedNights: Int,
    val wakingNights: Int,
    val earlyNights: Int,
    val uncertainNights: Int,
)

internal fun summarizeDiscomfort(records: List<Discomfort>): DiscomfortSummary {
    val (daytime, nighttime) = records.partition { it.nightOf == null }
    fun counts(entries: List<Discomfort>) = SymptomCounts(
        entries.size,
        entries.distinctBy { it.statisticsDay }.size,
        entries.flatMap { it.symptoms }.groupingBy { it }.eachCount(),
    )
    val affected = nighttime.filter { it.sleepImpact == SleepImpact.YES }
    return DiscomfortSummary(
        counts(daytime), counts(nighttime),
        affected.distinctBy { it.nightOf }.size,
        affected.filter { it.wokeDuringNight }.distinctBy { it.nightOf }.size,
        affected.filter { it.wokeEarly }.distinctBy { it.nightOf }.size,
        nighttime.filter { it.sleepImpact == SleepImpact.UNSURE }.distinctBy { it.nightOf }.size,
    )
}

internal fun symptomAlertReasons(record: Discomfort, plan: ActionPlan?): List<AlertReason> = buildList {
    if (record.kind != DiscomfortKind.ASTHMA) return@buildList
    if (record.danger) add(AlertReason(AlertLevel.URGENT, "当前症状 · 喘到难以说话。", plan?.redAction.orEmpty()))
    if (record.redCondition.isNotBlank()) {
        add(AlertReason(AlertLevel.URGENT, "符合红区症状条件 · ${record.redCondition}",
            if (record.danger) "" else plan?.redAction.orEmpty()))
    }
    if (record.yellowCondition.isNotBlank()) {
        add(AlertReason(AlertLevel.YELLOW, "符合黄区症状条件 · ${record.yellowCondition}", plan?.yellowAction.orEmpty()))
    }
}

internal data class DailyData(
    val canisters: List<Canister>,
    val uses: List<SprayUse>,
    val records: List<Discomfort>,
) {
    private val usesByCanister = uses.groupBy { it.canisterId }
    private val usesById = uses.associateBy { it.id }
    private val canistersById = canisters.associateBy { it.id }

    fun usesFor(canister: Canister): List<SprayUse> = usesByCanister[canister.id].orEmpty()
    fun canister(id: String?): Canister? = canistersById[id]
    fun use(id: String?): SprayUse? = usesById[id]
    fun reliefIn(range: LongRange): List<SprayUse> = uses.filter { it.kind == SprayKind.RELIEF && it.day in range }
    fun symptomsIn(kind: DiscomfortKind, range: LongRange): List<Discomfort> =
        records.filter { it.kind == kind && it.statisticsDay in range }

    fun useLabel(use: SprayUse): String =
        "${eventDateTime(use.day, use.minute)} · ${canister(use.canisterId)?.title.orEmpty()} · ${use.sprays} 喷"
}

internal fun eventDateTime(day: Long, minute: Int?): String =
    "${LocalDate.ofEpochDay(day)}${minute?.let { " ${LocalTime.of(it / 60, it % 60)}" }.orEmpty()}"
