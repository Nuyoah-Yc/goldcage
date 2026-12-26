package com.scaffold.common.util

import org.dhatim.fastexcel.Workbook
import org.dhatim.fastexcel.Worksheet
import java.io.ByteArrayOutputStream

/** 单次导出的最大行数。 */
const val EXPORT_LIMIT = 5000

/** xlsx 单元格最多容纳的字符数，超出部分截断。 */
private const val MAX_CELL_LENGTH = 32_767

private const val HEADER_FILL = "EEF2F7"

/**
 * 生成单工作表的 xlsx：首行为加粗表头并冻结，列宽按内容估算。
 * 数值写成数字单元格，其余一律写成文本，长编号不会变成科学计数，`=` 开头的内容也不会当公式执行。
 */
fun excelOf(sheetName: String, headers: List<String>, rows: List<List<Any?>>): ByteArray = workbook(sheetName) { sheet ->
    writeHeader(sheet, headers)
    rows.forEachIndexed { index, row -> row.forEachIndexed { column, value -> writeCell(sheet, index + 1, column, value) } }
    headers.forEachIndexed { column, title ->
        val longest = rows.asSequence().take(200).maxOfOrNull { displayWidth(it.getOrNull(column)?.toString().orEmpty()) } ?: 0
        sheet.width(column, maxOf(displayWidth(title), longest).coerceIn(8, 48) + 2.0)
    }
}

/** 导入模板：表头中的必填列带 `*`，第二行为示例；整列预设为文本格式，手机号等不会被改写。 */
fun excelTemplate(sheetName: String, columns: List<ExcelColumn>): ByteArray = workbook(sheetName) { sheet ->
    sheet.range(1, 0, IMPORT_LIMIT, columns.lastIndex).style().format("@").set()
    writeHeader(sheet, columns.map { if (it.required) it.title + REQUIRED_MARK else it.title })
    columns.forEachIndexed { index, column ->
        sheet.value(1, index, column.example)
        sheet.width(index, maxOf(displayWidth(column.title), displayWidth(column.example)).coerceIn(12, 40) + 2.0)
    }
}

private fun workbook(sheetName: String, write: (Worksheet) -> Unit): ByteArray {
    val output = ByteArrayOutputStream()
    Workbook(output, "scaffold", null).use { workbook ->
        workbook.newWorksheet(sheetName).use(write)
    }
    return output.toByteArray()
}

private fun writeHeader(sheet: Worksheet, titles: List<String>) {
    titles.forEachIndexed { index, title -> sheet.value(0, index, title) }
    sheet.range(0, 0, 0, titles.lastIndex).style().bold().fillColor(HEADER_FILL).format("General").set()
    sheet.freezePane(0, 1)
}

private fun writeCell(sheet: Worksheet, row: Int, column: Int, value: Any?) {
    when (value) {
        null -> Unit
        is Number -> sheet.value(row, column, value)
        else -> sheet.value(row, column, value.toString().take(MAX_CELL_LENGTH))
    }
}

/** 显示宽度：中文等宽字符按两格算。 */
private fun displayWidth(text: String): Int = text.length + text.count { it.code > 0xFF }
