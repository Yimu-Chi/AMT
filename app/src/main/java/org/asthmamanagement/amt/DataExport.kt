package org.asthmamanagement.amt

import androidx.room.withTransaction
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal suspend fun AmtDatabase.exportTables(
    categories: Set<ExportCategory>,
): Map<ExportCategory, List<ExportTable>> = withTransaction {
    val daily = if (ExportCategory.DISCOMFORT in categories || ExportCategory.MEDICATION in categories) {
        val dao = dailyDao()
        DailyData(dao.canisters(), dao.uses(), dao.records())
    } else null
    buildMap {
        for (category in ExportCategory.entries.filter { it in categories }) {
            put(category, when (category) {
                ExportCategory.PEF -> listOf(pefTable(controlDao().readings()))
                ExportCategory.DISCOMFORT -> listOf(discomfortTable(checkNotNull(daily), visitDao()))
                ExportCategory.MEDICATION -> medicationTables(checkNotNull(daily), maintenanceDao())
                ExportCategory.INDICATORS -> {
                    val dao = visitDao()
                    indicatorTables(VisitData(dao.visits(), dao.checks(), dao.results(), emptyList(), emptyList()))
                }
            })
        }
    }
}

private fun pefTable(readings: List<PefReading>) = ExportTable(
    "实测峰流速",
    listOf("测量日期", "早晚", "测量时间", "峰流速 (L/min)", "仪器"),
    readings.sortedWith(compareBy({ it.day }, { it.slot })).map { reading ->
        listOf(date(reading.day), reading.slot.label, time(reading.minuteOfDay), reading.value, reading.instrument.label)
    },
)

private suspend fun discomfortTable(daily: DailyData, visits: VisitDao): ExportTable {
    val visitsById = visits.visits().associateBy { it.id }
    val visitLinks = visits.discomfortLinks().associate { it.discomfortId to it.visitId }
    return ExportTable(
        "发作与不适明细",
        listOf(
            "日期", "时间", "类型", "归属夜晚", "症状", "持续时间", "发作前", "发作后",
            "疑似诱因", "处理", "结果", "睡眠影响", "夜间醒来", "提前醒来", "睡眠备注",
            "黄区条件", "红区条件", "备注", "关联缓解用药", "关联就诊",
        ),
        daily.records.asReversed().map { record ->
            listOf(
                date(record.day), time(record.minute), record.kind.label, date(record.nightOf),
                record.symptoms.joinToString("、"), record.duration, record.before, record.after,
                record.suspectedTrigger, record.response, record.result, record.sleepImpact?.label,
                yesNo(record.wokeDuringNight).takeIf { record.nightOf != null },
                yesNo(record.wokeEarly).takeIf { record.nightOf != null }, record.sleepNote,
                record.yellowCondition, record.redCondition, record.note,
                daily.use(record.reliefId)?.let(daily::useLabel), visitsById[visitLinks[record.id]]?.title,
            )
        },
    )
}

private suspend fun medicationTables(daily: DailyData, dao: MaintenanceDao): List<ExportTable> {
    val prescriptions = dao.prescriptions().associateBy { it.id }
    val slots = dao.slots().groupBy { it.versionId }
    val times = dao.times().groupBy { it.versionId to it.slotId }
    val changes = dao.changes().groupBy { it.eventId }
    fun prescriptionLabel(id: String?): String? = prescriptions[id]?.let {
        "${it.name} ${it.strength} · ${it.doseText} · ${date(it.startDay)} 起"
    }

    return listOf(
        ExportTable(
            "维持用药打卡",
            listOf("计划日期", "时段", "计划时间", "药品", "规格", "单次用量", "单位", "状态", "实际用药时间"),
            dao.checkIns().sortedWith(compareBy({ it.day }, { it.plannedMinute }, { it.versionId }, { it.slotId }))
                .map { entry ->
                    val prescription = prescriptions[entry.versionId]
                    listOf(
                        date(entry.day), slots[entry.versionId]?.firstOrNull { it.id == entry.slotId }?.label,
                        time(entry.plannedMinute), prescription?.name, prescription?.strength, prescription?.amount,
                        prescription?.unit, if (entry.used) "已用" else "确认漏用", actualDoseTime(entry),
                    )
                },
        ),
        ExportTable(
            "缓解用药与试喷",
            listOf("日期", "时间", "类型", "药品", "型号", "药罐昵称", "喷数"),
            daily.uses.asReversed().map { use ->
                val canister = daily.canister(use.canisterId)
                listOf(date(use.day), time(use.minute), use.kind.label, canister?.drug, canister?.model,
                    canister?.nickname, use.sprays)
            },
        ),
        ExportTable(
            "维持处方与用药时段",
            listOf("生效日期", "停用日期", "药品", "剂型", "规格", "单次用量", "单位", "用药说明", "时段及时间变化"),
            prescriptions.values.sortedWith(compareBy({ it.startDay }, { it.name })).map { prescription ->
                val schedule = slots[prescription.id].orEmpty().joinToString("；") { slot ->
                    val revisions = times[slot.versionId to slot.id].orEmpty().map {
                        "${date(it.startDay)} 起 ${time(it.minute) ?: "未设定"}"
                    }
                    (listOf("${slot.label} ${time(slot.minute) ?: "未设定"}") + revisions).joinToString(" → ")
                }
                listOf(
                    date(prescription.startDay), date(prescription.stopDay), prescription.name, prescription.form,
                    prescription.strength, prescription.amount, prescription.unit, prescription.instructions, schedule,
                )
            },
        ),
        ExportTable(
            "处方变化",
            listOf("生效日期", "原因", "备注", "调整前", "调整后"),
            dao.events().asReversed().flatMap { event ->
                changes[event.id].orEmpty().map { change ->
                    listOf(date(event.day), event.reasons, event.note, prescriptionLabel(change.beforeId) ?: "新增",
                        prescriptionLabel(change.afterId) ?: "停用")
                }
            },
        ),
    )
}

internal fun indicatorTables(data: VisitData): List<ExportTable> {
    val reports = data.visits.flatMap { visit ->
        data.checksFor(visit.id).flatMap { check ->
            data.resultsFor(check.id).map { result -> CheckObservation(visit, check, result) }
        }
    }.sortedWith(compareBy(
        { it.day }, { it.check.recordedAt }, { it.check.id }, { it.result.position },
    ))
    val series = reports.filter { it.check.status == CheckStatus.RECORDED }
        .flatMap { it.trendReadings() }.groupBy { it.group }
    return listOf(
        ExportTable(
            "检查报告明细",
            listOf(
                "结果日期", "日期来源", "就诊日期", "检查", "指标", "报告原值", "单位",
                "参考区间", "报告标记", "分级", "肺功能阶段", "预计值百分比", "z 分数",
                "急性加重", "近期全身激素", "检查备注", "检查状态",
            ),
            reports.map { (visit, check, result) ->
                listOf(
                    date(check.sampleDay ?: visit.day), if (check.sampleDay == null) "就诊日" else "采样或检查日",
                    date(visit.day), check.title, result.title, result.rawValue, result.unit,
                    result.reference, result.flag, result.grade,
                    result.phase.label.takeIf { check.kind == CheckKind.SPIROMETRY },
                    result.predictedPercent, result.zScore,
                    check.exacerbation.label.takeIf { check.kind == CheckKind.FENO },
                    check.systemicSteroids.label.takeIf { check.kind == CheckKind.FENO }, check.note, check.status.label,
                )
            },
        ),
        ExportTable(
            "指标变化（最近一次与上一次可比结果）",
            listOf("指标", "报告条件", "最近日期", "最近值", "单位", "上一次可比日期", "上一次可比值", "差值", "差值单位"),
            series.mapNotNull { (group, readings) ->
                val comparison = compareReadings(readings) ?: return@mapNotNull null
                val (latest, previous, difference) = comparison
                listOf(
                    group.metric.label, group.title, date(latest.day),
                    latest.value?.displayNumber() ?: latest.raw, group.unit,
                    date(previous?.day), previous?.value?.displayNumber(), difference?.displayNumber(),
                    (if (group.unit == "%") "百分点" else group.unit).takeIf { difference != null },
                )
            },
        ),
    )
}

private fun date(day: Long?) = day?.let { LocalDate.ofEpochDay(it).toString() }

private fun time(minute: Int?) = minute?.let { LocalTime.of(it / 60, it % 60).toString() }

private fun yesNo(value: Boolean) = if (value) "是" else "否"

private fun actualDoseTime(entry: DoseCheckIn) = entry.actualAt?.let { millis ->
    val instant = Instant.ofEpochMilli(millis)
    val zone = entry.actualZone?.let(ZoneId::of)
    if (zone == null) instant.toString() else DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(instant.atZone(zone))
}
