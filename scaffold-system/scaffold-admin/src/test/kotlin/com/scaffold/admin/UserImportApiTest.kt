package com.scaffold.admin

import com.scaffold.common.util.excelOf
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserImportApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val titles = listOf("登录账号", "用户昵称", "手机号", "邮箱", "部门", "岗位", "角色", "状态")

    @Test
    fun templateMarksRequiredColumns() {
        val headers = adminHeaders()
        val content = restTemplate.exchange("/api/system/users/import-template", HttpMethod.GET, HttpEntity<Any>(headers), ByteArray::class.java).body!!
        val template = sheetRows(content)

        assertThat(template.first()).containsExactly("登录账号*", "用户昵称*", "手机号", "邮箱", "部门*", "岗位", "角色*", "状态")
        // 其余行只有预设的文本格式，没有内容
        assertThat(template.drop(1).filter { row -> row.any { it.isNotEmpty() } }.map { it.first() }).containsExactly("zhangsan")
        // 没填内容就导入：示例行不会变成真实账号
        assertThat(restTemplate.uploadFile("/api/system/users/import", "users.xlsx", content, headers).body).containsEntry("message", "文件中没有数据")
    }

    @Test
    fun importsUsersWithInitialPassword() {
        val suffix = System.nanoTime().toString()

        val result = dataOf(
            import(
                listOf("imp_a_$suffix", "导入甲", 13800000001L, "a@example.com", "研发中心", "架构师,研发工程师", "研发工程师", "正常"),
                listOf("imp_b_$suffix", "导入乙", null, null, "云原科技集团/研发中心/应用开发部", null, "业务管理员、研发工程师", "停用"),
            ).body
        )

        assertThat(result).containsEntry("total", 2).containsEntry("imported", 2).containsEntry("errorCount", 0)
        val rows = rowsOf(dataOf(restTemplate.getJson("/api/system/users?keyword=$suffix", adminHeaders()).body)).associateBy { it["username"] }
        assertThat(rows["imp_a_$suffix"]).containsEntry("phone", "13800000001").containsEntry("deptName", "研发中心")
            .containsEntry("postName", "架构师,研发工程师").containsEntry("roleName", "研发工程师").containsEntry("status", 1)
        assertThat(rows["imp_b_$suffix"]).containsEntry("deptName", "应用开发部").containsEntry("roleName", "业务管理员,研发工程师").containsEntry("status", 0)
        assertThat(TestAuthClient.login(restTemplate, "imp_a_$suffix", "Yy@123456")).isNotBlank()
        cleanUp(suffix)
    }

    @Test
    fun anyInvalidRowRollsBackTheWholeFileAndReportsEveryProblem() {
        val suffix = System.nanoTime().toString()

        val response = import(
            listOf("ok_$suffix", "正确行", null, null, "研发中心", null, "研发工程师", null),
            listOf("ok_$suffix", "文件内重复", null, null, "研发中心", null, "研发工程师", null),
            listOf("bad1_$suffix", null, null, null, "研发中心", null, "研发工程师", null),
            listOf("bad2_$suffix", "部门不存在", null, null, "没有这个部门", null, "研发工程师", null),
            listOf("bad3_$suffix", "手机号", "abc", null, "研发中心", null, "研发工程师", null),
            listOf("bad4_$suffix", "状态", null, null, "研发中心", null, "研发工程师", "未知"),
            listOf("bad5_$suffix", "昵".repeat(65), null, null, "研发中心", null, "研发工程师", null),
            listOf("bad6_$suffix", "停用角色", null, null, "研发中心", null, "只读访客", null),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val result = dataOf(response.body)
        assertThat(result).containsEntry("total", 8).containsEntry("imported", 0).containsEntry("errorCount", 7)
        assertThat(mapList(result["errors"]).associate { it["row"] to it["message"] }).isEqualTo(
            mapOf(
                3 to "登录账号已存在",
                4 to "用户昵称不能为空",
                5 to "部门「没有这个部门」不存在或已停用",
                6 to "手机号格式不正确",
                7 to "状态只能填写正常或停用",
                8 to "用户昵称不能超过 64 个字符",
                9 to "角色「只读访客」不存在或已停用",
            )
        )
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username LIKE ?", Int::class.java, "%$suffix")).isZero()
    }

    @Test
    fun ambiguousDepartmentNeedsFullPath() {
        val suffix = System.nanoTime().toString()
        listOf(2, 3).forEach {
            jdbcTemplate.update("INSERT INTO sys_dept (parent_id, ancestors, dept_name, sort, status) VALUES (?, ?, ?, 9, 1)", it, "0,1,$it", "同名$suffix")
        }
        try {
            val ambiguous = dataOf(import(listOf("dup_$suffix", "同名部门", null, null, "同名$suffix", null, "研发工程师", null)).body)
            assertThat(mapList(ambiguous["errors"]).single()["message"].toString()).startsWith("有多个名为「同名$suffix」的部门")

            val exact = dataOf(import(listOf("dup_$suffix", "同名部门", null, null, "云原科技集团/产品中心/同名$suffix", null, "研发工程师", null)).body)
            assertThat(exact).containsEntry("imported", 1)
        } finally {
            cleanUp(suffix)
            jdbcTemplate.update("DELETE FROM sys_dept WHERE dept_name = ?", "同名$suffix")
        }
    }

    @Test
    fun rejectsFilesThatAreNotUsable() {
        val headers = adminHeaders()
        fun message(content: ByteArray) = restTemplate.uploadFile("/api/system/users/import", "users.xlsx", content, headers).body!!["message"]

        assertThat(message("不是表格".toByteArray())).isEqualTo("无法读取文件，请上传 .xlsx 格式的 Excel 文件")
        assertThat(message(excelOf("用户", listOf("登录账号"), listOf(listOf("x"))))).isEqualTo("文件缺少列：用户昵称、部门、角色，请使用导入模板")
        assertThat(message(excelOf("用户", titles, emptyList()))).isEqualTo("文件中没有数据")
        assertThat(message(excelOf("用户", titles, List(1001) { listOf("u$it") }))).isEqualTo("单次最多导入 1000 行，请拆分文件")
    }

    private fun import(vararg rows: List<Any?>): ResponseEntity<JsonMap> =
        restTemplate.uploadFile("/api/system/users/import", "users.xlsx", excelOf("用户", titles, rows.toList()), adminHeaders())

    private fun cleanUp(suffix: String) {
        val users = "(SELECT id FROM sys_user WHERE username LIKE '%$suffix')"
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id IN $users")
        jdbcTemplate.update("DELETE FROM sys_user_post WHERE user_id IN $users")
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE ?", "%$suffix")
    }

    private fun adminHeaders() = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
