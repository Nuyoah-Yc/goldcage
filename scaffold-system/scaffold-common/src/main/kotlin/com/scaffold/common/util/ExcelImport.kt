package com.scaffold.common.util

import com.scaffold.common.exception.BusinessException
import org.apache.commons.compress.archivers.zip.ZipFile
import org.dhatim.fastexcel.reader.Cell
import org.dhatim.fastexcel.reader.CellType
import org.dhatim.fastexcel.reader.ExcelReaderException
import org.dhatim.fastexcel.reader.ReadableWorkbook
import org.dhatim.fastexcel.reader.ReadingOptions
import org.dhatim.fastexcel.reader.Row
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.UncheckedIOException
import java.time.format.DateTimeFormatter

/** 单次导入的最大行数。 */
const val IMPORT_LIMIT = 1000

internal const val REQUIRED_MARK = "*"

/** 解压后的大小上限，防止体积很小的压缩包展开后占满内存。 */
private const val MAX_UNZIPPED_BYTES = 100L * 1024 * 1024

private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/**
 * 导入列。
 *
 * @property key 取值用的字段名
 * @property title 表头文字，按文字匹配列，列的先后顺序不限
 * @property required 是否必填
 * @property maxLength 最大字符数，对应数据库列长度
 * @property example 模板示例行的内容；导入时原样保留的示例行会自动跳过
 */
data class ExcelColumn(
    val key: String,
    val title: String,
    val required: Boolean = false,
    val maxLength: Int = 255,
    val example: String = "",
)

/**
 * 导入文件中的一行。
 *
 * @property number 在表格中的行号，与 Excel 左侧显示的一致
 */
class ExcelRow(val number: Int, private val values: Map<String, String>) {

    /** 去掉首尾空白后的单元格文本；空单元格为 null。 */
    operator fun get(key: String): String? = values[key]

    /** 按顿号、逗号、分号拆分的多值单元格。 */
    fun list(key: String): List<String> =
        this[key]?.split('、', ',', '，', ';', '；')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()

    /** 必填与长度校验；通过时为 null。 */
    fun problemOf(columns: List<ExcelColumn>): String? = columns.firstNotNullOfOrNull { column ->
        val value = this[column.key]
        when {
            value == null -> "${column.title}不能为空".takeIf { column.required }
            value.length > column.maxLength -> "${column.title}不能超过 ${column.maxLength} 个字符"
            else -> null
        }
    }
}

/** 读取第一个工作表：首行为表头，跳过空行和没有改动过的模板示例行；文件无法识别、缺少必填列、没有数据或超过行数上限时抛出业务异常。 */
fun readExcel(content: ByteArray, columns: List<ExcelColumn>, limit: Int = IMPORT_LIMIT): List<ExcelRow> {
    requireReasonableSize(content)
    return try {
        ReadableWorkbook(ByteArrayInputStream(content), ReadingOptions(true, false)).use { workbook ->
            workbook.firstSheet.openStream().use { stream -> readRows(stream.iterator(), columns, limit) }
        }
    } catch (error: BusinessException) {
        throw error
    } catch (error: IOException) {
        throw unreadable()
    } catch (error: UncheckedIOException) {
        throw unreadable()
    } catch (error: ExcelReaderException) {
        throw unreadable()
    }
}

private fun readRows(rows: Iterator<Row>, columns: List<ExcelColumn>, limit: Int): List<ExcelRow> {
    if (!rows.hasNext()) throw BusinessException("文件中没有数据")
    val titles = rows.next().associate { textOf(it)?.removeSuffix(REQUIRED_MARK)?.trim() to it.columnIndex }
    val missing = columns.filter { it.required && it.title !in titles }.map { it.title }
    if (missing.isNotEmpty()) throw BusinessException("文件缺少列：${missing.joinToString("、")}，请使用导入模板")
    val positions = columns.mapNotNull { column -> titles[column.title]?.let { column.key to it } }
    val example = columns.filter { it.example.isNotEmpty() }.associate { it.key to it.example }
    val result = mutableListOf<ExcelRow>()
    for (row in rows) {
        val values = positions.mapNotNull { (key, index) ->
            row.getOptionalCell(index).map(::textOf).orElse(null)?.let { key to it }
        }.toMap()
        if (values.isEmpty() || values == example) continue
        if (result.size == limit) throw BusinessException("单次最多导入 $limit 行，请拆分文件")
        result += ExcelRow(row.rowNum, values)
    }
    if (result.isEmpty()) throw BusinessException("文件中没有数据")
    return result
}

/** 单元格文本：整数不带小数点，日期格式的数字还原为日期。 */
private fun textOf(cell: Cell?): String? {
    if (cell == null) return null
    val text = when (cell.type) {
        CellType.NUMBER -> if (isDate(cell)) dateText(cell) else cell.asNumber().stripTrailingZeros().toPlainString()
        else -> cell.text
    }
    return text?.trim()?.ifEmpty { null }
}

private fun isDate(cell: Cell): Boolean = cell.dataFormatString?.lowercase()?.contains("yy") == true

private fun dateText(cell: Cell): String = cell.asDate().format(DATE_TIME).removeSuffix(" 00:00:00")

/** 逐个条目实际解压计数，不信任压缩包里声明的大小。 */
private fun requireReasonableSize(content: ByteArray) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    try {
        ZipFile.builder().setByteArray(content).get().use { zip ->
            for (entry in zip.entries) {
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_UNZIPPED_BYTES) throw BusinessException("文件内容过大，请拆分后再导入")
                    }
                }
            }
        }
    } catch (error: IOException) {
        throw unreadable()
    }
}

private fun unreadable() = BusinessException("无法读取文件，请上传 .xlsx 格式的 Excel 文件")
