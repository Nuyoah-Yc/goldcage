package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MonitorLogWriteApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun monitorLogDeleteAndClearPersistToDatabase() {
        val headers = adminHeaders()
        val suffix = System.nanoTime().toString()
        val operId = insertOperLog("集成测试模块-$suffix")
        val loginId = insertLoginLog("it_login_$suffix")

        val deleteOper = restTemplate.exchangeJson("/api/monitor/oper-logs/$operId", HttpMethod.DELETE, null, headers)
        assertThat(deleteOper.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(countById("sys_oper_log", operId)).isZero()

        val deleteLogin = restTemplate.exchangeJson("/api/monitor/login-logs/$loginId", HttpMethod.DELETE, null, headers)
        assertThat(deleteLogin.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(countById("sys_login_log", loginId)).isZero()

        insertOperLog("集成测试清空-$suffix")
        insertLoginLog("it_clear_$suffix")

        val clearOper = restTemplate.exchangeJson("/api/monitor/oper-logs", HttpMethod.DELETE, null, headers)
        assertThat(clearOper.statusCode).isEqualTo(HttpStatus.OK)
        // 清空动作本身在删除之后写入，因此只剩这一条审计记录
        val remaining = jdbcTemplate.queryForList("SELECT module, action, oper_name FROM sys_oper_log")
        assertThat(remaining).hasSize(1)
        assertThat(remaining[0]).containsEntry("module", "操作日志").containsEntry("action", "清空").containsEntry("oper_name", "admin")

        val clearLogin = restTemplate.exchangeJson("/api/monitor/login-logs", HttpMethod.DELETE, null, headers)
        assertThat(clearLogin.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_login_log", Long::class.java)).isZero()
        assertThat(jdbcTemplate.queryForList("SELECT action FROM sys_oper_log WHERE module = '登录日志'", String::class.java))
            .containsExactly("清空")
    }

    @Test
    fun exportKeepsFormulaLikeTextAsPlainText() {
        val headers = adminHeaders()
        val suffix = System.nanoTime().toString()
        insertLoginLog("=1+1_$suffix")

        val export = restTemplate.getSheet("/api/monitor/login-logs/export?keyword=$suffix", headers)

        assertThat(export.drop(1).map { it[0] }).containsExactly("=1+1_$suffix")
        jdbcTemplate.update("DELETE FROM sys_login_log WHERE username = ?", "=1+1_$suffix")
    }

    @Test
    fun monitorLogsCanBeExportedAsExcel() {
        val headers = adminHeaders()
        val suffix = System.nanoTime().toString()
        val module = "导出测试模块-$suffix"
        val username = "export_user_$suffix"
        insertOperLog(module)
        insertLoginLog(username)

        val operExport = restTemplate.getSheet("/api/monitor/oper-logs/export?keyword=$module", headers)
        assertThat(operExport.first())
            .containsExactly("模块", "类型", "请求方式", "请求地址", "请求参数", "操作人", "部门", "IP", "地点", "耗时", "结果", "操作时间", "异常信息")
        assertThat(operExport.drop(1).map { it[0] }).containsExactly(module)

        val loginExport = restTemplate.getSheet("/api/monitor/login-logs/export?keyword=$username", headers)
        assertThat(loginExport.first()).containsExactly("登录账号", "IP", "地点", "浏览器", "系统", "状态", "描述", "登录时间")
        assertThat(loginExport.drop(1).map { it[0] }).containsExactly(username)
    }

    @Test
    fun operLogExportIncludesRequestParamsWhenKeywordMatchesParams() {
        val headers = adminHeaders()
        val suffix = "params_${System.nanoTime()}"
        insertOperLogWithParams("参数导出测试", """{"keyword":"$suffix"}""")

        val operExport = restTemplate.getSheet("/api/monitor/oper-logs/export?keyword=$suffix", headers)

        assertThat(operExport.drop(1).map { it[4] }).containsExactly("""{"keyword":"$suffix"}""")
    }

    @Test
    fun logsCanBeFilteredByDateRangeIncludingBothEnds() {
        val headers = adminHeaders()
        val suffix = System.nanoTime().toString()
        listOf("2020-03-01 00:00:00", "2020-03-02 23:59:59", "2020-03-03 00:00:00").forEach { time ->
            jdbcTemplate.update("INSERT INTO sys_login_log (username, status, login_time) VALUES (?, 1, CAST(? AS TIMESTAMP))", "range_$suffix", time)
            jdbcTemplate.update("INSERT INTO sys_oper_log (module, action, result, oper_time) VALUES (?, 'TEST', 1, CAST(? AS TIMESTAMP))", "range_$suffix", time)
        }
        val range = "keyword=$suffix&startDate=2020-03-01&endDate=2020-03-02"

        val logins = dataOf(restTemplate.getJson("/api/monitor/login-logs?$range", headers).body)
        assertThat(logins).containsEntry("total", 2)
        assertThat(rowsOf(logins).map { it["loginTime"] }).containsExactly("2020-03-02 23:59:59", "2020-03-01 00:00:00")
        val ascending = restTemplate.getJson("/api/monitor/oper-logs?$range&sortField=operTime&sortOrder=asc", headers)
        assertThat(rowsOf(dataOf(ascending.body)).map { it["operTime"] }).containsExactly("2020-03-01 00:00:00", "2020-03-02 23:59:59")
        assertThat(restTemplate.getSheet("/api/monitor/oper-logs/export?$range", headers)).hasSize(3)

        val invalid = restTemplate.getJson("/api/monitor/login-logs?startDate=03/01/2020", headers)
        assertThat(invalid.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(invalid.body).containsEntry("message", "参数格式错误: startDate")
    }

    private fun insertOperLog(module: String): Long {
        jdbcTemplate.update(
            """
            INSERT INTO sys_oper_log (module, action, request_method, request_url, request_params,
                oper_name, dept_name, ip, location, cost, result)
            VALUES (?, 'DELETE', 'DELETE', '/api/test', '{}', 'admin', '研发中心', '127.0.0.1', '本机', 12, 1)
            """.trimIndent(),
            module,
        )
        return jdbcTemplate.queryForObject("SELECT id FROM sys_oper_log WHERE module = ?", Long::class.java, module)!!
    }

    private fun insertOperLogWithParams(module: String, params: String) {
        jdbcTemplate.update(
            """
            INSERT INTO sys_oper_log (module, action, request_method, request_url, request_params,
                oper_name, dept_name, ip, location, cost, result)
            VALUES (?, 'POST', 'POST', '/api/test/params', ?, 'admin', '研发中心', '127.0.0.1', '本机', 12, 1)
            """.trimIndent(),
            module, params,
        )
    }

    private fun insertLoginLog(username: String): Long {
        jdbcTemplate.update(
            """
            INSERT INTO sys_login_log (username, ip, location, browser, os, status, msg)
            VALUES (?, '127.0.0.1', '本机', 'JUnit', 'macOS', 1, '集成测试登录日志')
            """.trimIndent(),
            username,
        )
        return jdbcTemplate.queryForObject("SELECT id FROM sys_login_log WHERE username = ?", Long::class.java, username)!!
    }

    private fun countById(tableName: String, id: Long): Long =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName WHERE id = ?", Long::class.java, id)!!

    private fun adminHeaders(): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
