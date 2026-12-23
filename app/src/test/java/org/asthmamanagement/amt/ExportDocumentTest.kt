package org.asthmamanagement.amt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportDocumentTest {
    @Test
    fun selectedCategoriesUseTabDelimitedTextAndKeepMultilineNotesOnOneRow() {
        val document = buildString {
            writeExport(ExportFormat.TEXT, "2026-12-18T14:00:00+08:00", mapOf(
                ExportCategory.DISCOMFORT to listOf(ExportTable(
                    "不适明细", listOf("时间", "备注"), listOf(listOf(null, "咳嗽\n夜间\t醒来\\补记")),
                )),
                ExportCategory.MEDICATION to emptyList(),
            ))
        }
        assertTrue(document.contains("\n\t咳嗽\\n夜间\\t醒来\\\\补记\n"))
        assertTrue(document.contains("【用药记录】\n\n暂无记录。"))
        assertFalse(document.contains("峰流速记录"))
    }

    @Test
    fun markdownProtectsTableColumnsAndReportOperators() {
        val document = buildString {
            writeExport(ExportFormat.MARKDOWN, "2026-12-18T14:00:00+08:00", mapOf(
                ExportCategory.INDICATORS to listOf(ExportTable(
                    "报告", listOf("原值", "备注"), listOf(listOf("<0.10", "A|B & C\r\n*原文*")),
                )),
            ))
        }
        assertTrue(document.contains("| --- | --- |"))
        assertTrue(document.contains("| &#60;0.10 | A&#124;B &#38; C<br>&#42;原文&#42; |"))
    }

    @Test
    fun indicatorExportKeepsRawReportsAndUsesComparableResultsForDifferences() {
        val first = Visit("visit-1", 10)
        val latest = Visit("visit-2", 12)
        val waiting = Visit("visit-3", 14)
        val checks = listOf(
            VisitCheck("check-1", first.id, CheckKind.EOS, CheckStatus.RECORDED, sampleDay = 9),
            VisitCheck("check-2", latest.id, CheckKind.EOS, CheckStatus.RECORDED),
            VisitCheck("check-3", waiting.id, CheckKind.EOS, CheckStatus.PENDING),
        )
        val results = checks.zip(listOf("2.5", "4.0", "20.0")).map { (check, raw) ->
            VisitCheckResult(check.id, check.id, 0, CheckMetric.EOS_PERCENT, rawValue = raw)
        }
        val tables = indicatorTables(VisitData(listOf(first, latest, waiting), checks, results, emptyList(), emptyList()))
        val (reports, trends) = tables
        assertEquals(listOf("2.5", "4.0", "20.0"), reports.rows.map { it[5] })
        assertEquals(listOf("采样或检查日", "就诊日", "就诊日"), reports.rows.map { it[1] })
        assertEquals("待出结果", reports.rows.last().last())
        assertEquals(listOf("4", "%", "1970-01-10", "2.5", "1.5", "百分点"), trends.rows.single().drop(3))
    }
}
