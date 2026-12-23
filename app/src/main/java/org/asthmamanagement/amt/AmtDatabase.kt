package org.asthmamanagement.amt

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.withTransaction
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
internal interface ControlDao {
    @Query("SELECT * FROM profile WHERE id = 1")
    suspend fun profile(): Profile?

    @Query("SELECT * FROM body_measurements ORDER BY day DESC")
    suspend fun measurements(): List<BodyMeasurement>

    @Query("SELECT * FROM action_plans ORDER BY day DESC")
    suspend fun plans(): List<ActionPlan>

    @Query("SELECT * FROM variation_rules")
    suspend fun rules(): List<VariationRule>

    @Query("SELECT * FROM pef_readings ORDER BY day DESC, slot DESC")
    suspend fun readings(): List<PefReading>

    @Query("SELECT * FROM weekly_alert_state WHERE id = 1")
    suspend fun alertState(): WeeklyAlertState?

    @Upsert suspend fun save(profile: Profile)
    @Upsert suspend fun save(measurement: BodyMeasurement)
    @Insert suspend fun add(plan: ActionPlan)
    @Insert suspend fun add(rules: List<VariationRule>)
    @Upsert suspend fun save(reading: PefReading)
    @Upsert suspend fun save(state: WeeklyAlertState)

    @Query("DELETE FROM pef_readings WHERE day = :day AND slot = :slot")
    suspend fun deleteReading(day: Long, slot: Slot)
}

@Database(
    entities = [Profile::class, BodyMeasurement::class, ActionPlan::class, VariationRule::class,
        PefReading::class, WeeklyAlertState::class, Canister::class, SprayUse::class, Discomfort::class,
        Prescription::class, PrescriptionSlot::class, PrescriptionEvent::class, PrescriptionEventChange::class,
        DoseTimeChange::class, DoseCheckIn::class, DoseNotice::class, Visit::class, VisitCheck::class,
        VisitCheckResult::class, VisitPrescriptionLink::class, VisitDiscomfortLink::class],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
    exportSchema = true,
)
internal abstract class AmtDatabase : RoomDatabase() {
    abstract fun controlDao(): ControlDao
    abstract fun dailyDao(): DailyDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun visitDao(): VisitDao

    companion object {
        @Volatile private var instance: AmtDatabase? = null

        fun get(context: Context): AmtDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AmtDatabase::class.java, "amt.db")
                .build().also { instance = it }
        }
    }
}

internal data class ReadingInput(
    val day: Long,
    val slot: Slot,
    val value: Int,
    val instrument: Instrument,
    val minuteOfDay: Int?,
    val current: Boolean,
)

internal class ControlRepository(private val db: AmtDatabase) {
    private val dao = db.controlDao()

    val data: Flow<ControlData> = db.invalidationTracker.createFlow(
        "profile", "body_measurements", "action_plans", "variation_rules", "pef_readings",
    ).map { db.withTransaction { snapshot() } }

    private suspend fun snapshot() = ControlData(
        dao.profile() ?: Profile(), dao.measurements(), dao.plans(), dao.rules(), dao.readings(),
    )

    suspend fun save(profile: Profile) = db.withTransaction {
        val before = dao.profile()
        dao.save(profile)
        if (before?.adultGrading != profile.adultGrading) dao.save(WeeklyAlertState(warningActive = false))
    }

    suspend fun save(measurement: BodyMeasurement) = dao.save(measurement)

    suspend fun save(plan: ActionPlan, rules: List<VariationRule>) = db.withTransaction {
        dao.add(plan)
        if (rules.isNotEmpty()) dao.add(rules)
    }

    suspend fun save(input: ReadingInput): List<AlertReason> = db.withTransaction {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone).toEpochDay()
        val day = if (input.current) today else input.day
        require(day <= today && input.value > 0)
        val before = snapshot()
        dao.save(PefReading(day, input.slot, input.value, input.instrument, input.minuteOfDay,
            System.currentTimeMillis(), zone.id))
        val after = snapshot()
        buildList {
            if (input.current) after.planOn(today)?.let { plan -> pefAlert(plan, input.value)?.let { add(it) } }
            addAll(trendAlerts(today, day, input.current, before, after))
        }
    }

    suspend fun delete(day: Long, slot: Slot) = db.withTransaction {
        dao.deleteReading(day, slot)
        val today = LocalDate.now().toEpochDay()
        val after = snapshot()
        val grade = after.weekGrade(today, after.variation(today, Window.WEEK))
        val previous = dao.alertState()?.warningActive ?: false
        dao.save(WeeklyAlertState(warningActive = nextWeekWarning(previous, grade)))
    }

    private suspend fun trendAlerts(
        today: Long,
        changedDay: Long,
        current: Boolean,
        before: ControlData,
        after: ControlData,
    ): List<AlertReason> = buildList {
        val weekly = after.variation(today, Window.WEEK)
        val grade = after.weekGrade(today, weekly)
        val previous = dao.alertState()?.warningActive ?: false
        val affectedWeek = changedDay in today - 6..today
        if (affectedWeek) {
            if (grade == WeekGrade.HIGH && !previous) {
                add(AlertReason(AlertLevel.TREND, windowDescription(today, weekly, weekThreshold)))
            }
            dao.save(WeeklyAlertState(warningActive = nextWeekWarning(previous, grade)))
        }

        val plan = after.planOn(today) ?: return@buildList
        for (rule in after.rulesFor(plan.day)) {
            if ((!current && rule.window != Window.WEEK) || changedDay !in today - rule.window.days + 1..today) continue
            val result = after.variation(today, rule.window)
            if (rule.matches(result) && !rule.matches(before.variation(today, rule.window))) {
                add(AlertReason(rule.level, windowDescription(today, result, rule.threshold.toBigDecimal(), rule.comparison), rule.action))
            }
        }
    }
}

internal fun windowDescription(
    end: Long,
    summary: VariationSummary,
    threshold: java.math.BigDecimal,
    comparison: Comparison = Comparison.ABOVE,
): String {
    val startDate = LocalDate.ofEpochDay(end - summary.window.days + 1)
    val endDate = LocalDate.ofEpochDay(end)
    return "${summary.window.label}变异率 ${summary.average?.displayPercent(threshold)} · ${summary.coverageText}\n" +
        "$startDate 至 $endDate · 阈值 ${comparison.label} ${threshold.displayNumber()}%"
}
