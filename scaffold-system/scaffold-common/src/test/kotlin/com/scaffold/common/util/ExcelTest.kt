package com.scaffold.common.util

import com.scaffold.common.exception.BusinessException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.dhatim.fastexcel.Workbook
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExcelTest {

    private val columns = listOf(
        ExcelColumn("name", "名称", required = true, maxLength = 5),
        ExcelColumn("code", "编号"),
        ExcelColumn("tags", "标签"),
    )

    @Test
    fun exportedContentCanBeReadBackUnchanged() {
        val content = excelOf(
            "数据", listOf("编号", "多余列", "名称", "标签"),
            listOf(
                listOf("001", null, "=1+1", "甲、乙, 丙；丁"),
                listOf(null, null, null, null),
                listOf(13800000000L, "x", " <a> ", "含\u0001控制符"),
            ),
        )

        val rows = readExcel(content, columns)

        // 空行跳过，行号仍与表格一致
        assertThat(rows.map { it.number }).containsExactly(2, 4)
        assertThat(rows[0]["code"]).isEqualTo("001")
        assertThat(rows[0]["name"]).isEqualTo("=1+1")
        assertThat(rows[0].list("tags")).containsExactly("甲", "乙", "丙", "丁")
        assertThat(rows[1]["code"]).isEqualTo("13800000000")
        assertThat(rows[1]["name"]).isEqualTo("<a>")
        assertThat(rows[1].list("name")).containsExactly("<a>")
    }

    @Test
    fun datesAndDecimalsAreReadAsText() {
        val output = ByteArrayOutputStream()
        Workbook(output, "test", null).use { workbook ->
            workbook.newWorksheet("s").use { sheet ->
                listOf("名称", "编号", "标签").forEachIndexed { index, title -> sheet.value(0, index, title) }
                sheet.value(1, 0, 12.5)
                sheet.value(1, 1, LocalDate.of(2026, 12, 24))
                sheet.style(1, 1).format("yyyy-MM-dd").set()
                sheet.value(1, 2, 100)
            }
        }

        val row = readExcel(output.toByteArray(), columns).single()

        assertThat(listOf(row["name"], row["code"], row["tags"])).containsExactly("12.5", "2026-12-24", "100")
    }

    @Test
    fun untouchedTemplateExampleIsNotImported() {
        val withExample = listOf(columns[0].copy(example = "示例"), columns[1], columns[2].copy(example = "多个用逗号分隔"))
        // 模板的表头带必填标记，仍能与列对应
        assertThat(readExcel(excelTemplate("模板", withExample), columns).single()["name"]).isEqualTo("示例")

        assertThatThrownBy { readExcel(excelTemplate("模板", withExample), withExample) }.hasMessage("文件中没有数据")
        val filled = excelOf("模板", listOf("名称*", "编号", "标签"), listOf(listOf("示例", null, "多个用逗号分隔"), listOf("示例", "1", "多个用逗号分隔")))
        assertThat(readExcel(filled, withExample).map { it.number }).containsExactly(3)
    }

    @Test
    fun problemOfChecksRequiredAndLength() {
        assertThat(ExcelRow(2, emptyMap()).problemOf(columns)).isEqualTo("名称不能为空")
        assertThat(ExcelRow(2, mapOf("name" to "超过五个字符")).problemOf(columns)).isEqualTo("名称不能超过 5 个字符")
        assertThat(ExcelRow(2, mapOf("name" to "正好五个字")).problemOf(columns)).isNull()
    }

    @Test
    fun rejectsArchivesThatExpandTooMuch() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val block = ByteArray(1024 * 1024)
            repeat(101) { zip.write(block) }
        }

        assertThatThrownBy { readExcel(output.toByteArray(), columns) }
            .isInstanceOf(BusinessException::class.java)
            .hasMessage("文件内容过大，请拆分后再导入")
    }
}
