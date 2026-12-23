package org.asthmamanagement.amt

internal enum class ExportCategory(val label: String, val fileTag: String) {
    PEF("峰流速记录", "pef"),
    DISCOMFORT("发作与不适", "symptoms"),
    MEDICATION("用药记录", "medication"),
    INDICATORS("检查指标变化", "indicators"),
}

internal enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    TEXT("TXT", "txt", "text/plain"),
    MARKDOWN("Markdown", "md", "text/markdown"),
}

internal data class ExportTable(
    val title: String,
    val columns: List<String>,
    val rows: List<List<Any?>>,
)

internal fun Appendable.writeExport(
    format: ExportFormat,
    exportedAt: String,
    sections: Map<ExportCategory, List<ExportTable>>,
) {
    val markdown = format == ExportFormat.MARKDOWN
    appendLine(if (markdown) "# A.M.T. 健康记录" else "A.M.T. 健康记录")
    appendLine()
    appendLine("导出时间：$exportedAt")
    if (!markdown) {
        appendLine("表格以制表符分隔。字段内的换行、回车、制表符和反斜杠分别写为 \\n、\\r、\\t、\\\\。")
    }
    for ((category, tables) in sections) {
        appendLine()
        appendLine(if (markdown) "## ${category.label}" else "【${category.label}】")
        if (tables.all { it.rows.isEmpty() }) {
            appendLine()
            appendLine("暂无记录。")
        }
        for (table in tables.filter { it.rows.isNotEmpty() }) {
            appendLine()
            appendLine(if (markdown) "### ${table.title}" else table.title)
            appendLine()
            if (markdown) {
                appendMarkdownRow(table.columns)
                appendMarkdownRow(List(table.columns.size) { "---" })
                table.rows.forEach { appendMarkdownRow(it) }
            } else {
                appendLine(table.columns.joinToString("\t"))
                table.rows.forEach { row -> appendLine(row.joinToString("\t", transform = ::textCell)) }
            }
        }
    }
}

private fun Appendable.appendMarkdownRow(row: List<Any?>) {
    appendLine(row.joinToString(" | ", "| ", " |", transform = ::markdownCell))
}

private fun textCell(value: Any?): String = value?.toString().orEmpty()
    .replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")

private fun markdownCell(value: Any?): String = buildString {
    val cell = value?.toString().orEmpty().replace("\r\n", "\n").replace('\r', '\n')
    for (character in cell) {
        when (character) {
            '\n' -> append("<br>")
            in "\\|&<>*_~[]!$\u0060\t" -> append("&#${character.code};")
            else -> append(character)
        }
    }
}
