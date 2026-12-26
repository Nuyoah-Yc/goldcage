package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** 登录账号、角色 / 岗位编码、字典类型、参数键名不区分大小写。 */
@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CaseInsensitiveCodeApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @AfterEach
    fun cleanup() {
        jdbc.update("DELETE FROM sys_login_log WHERE lower(username) LIKE 'case_probe_%'")
    }

    @Test
    fun loginIgnoresUsernameCaseAndKeepsStoredUsername() {
        val headers = bearerHeaders(TestAuthClient.login(restTemplate, "ADMIN", "admin123"))

        val me = restTemplate.getJson("/api/auth/me", headers)

        assertThat(me.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(dataOf(me.body)).containsEntry("username", "admin")
    }

    @Test
    fun writeApisRejectCodesDifferingOnlyInCase() {
        val headers = adminHeaders()
        val cases = listOf(
            Triple("/api/system/users", mapOf("username" to "Admin", "nickname" to "重复账号"), "登录账号已存在"),
            Triple("/api/system/roles", mapOf("name" to "重复角色", "code" to "Super_Admin"), "角色编码已存在"),
            Triple("/api/system/posts", mapOf("postCode" to "CEO", "postName" to "重复岗位"), "岗位编码已存在"),
            Triple("/api/system/dict/types", mapOf("dictName" to "重复字典", "dictType" to "SYS_YES_NO"), "字典类型已存在"),
            Triple(
                "/api/system/configs",
                mapOf("name" to "重复参数", "key" to "SYS.USER.INITPASSWORD", "value" to "x"),
                "参数键名已存在",
            ),
        )
        for ((path, body, message) in cases) {
            val response = restTemplate.exchangeJson(path, HttpMethod.POST, body, headers)
            assertThat(response.statusCode).describedAs(path).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(response.body).describedAs(path).containsEntry("message", message)
        }
    }

    @Test
    fun uniqueIndexesRejectCodesDifferingOnlyInCase() {
        val statements = listOf(
            "INSERT INTO sys_user (username, password, nickname) VALUES ('Admin', 'x', 'x')",
            "INSERT INTO sys_role (role_name, role_code) VALUES ('x', 'Super_Admin')",
            "INSERT INTO sys_post (post_code, post_name) VALUES ('CEO', 'x')",
            "INSERT INTO sys_dict_type (dict_name, dict_type) VALUES ('x', 'SYS_YES_NO')",
            "INSERT INTO sys_config (config_name, config_key, config_value) VALUES ('x', 'SYS.USER.INITPASSWORD', 'x')",
        )
        for (sql in statements) {
            // 始终回滚：索引缺失时断言失败，但不会留下重复数据
            assertThatThrownBy {
                TransactionTemplate(transactionManager).executeWithoutResult { status ->
                    status.setRollbackOnly()
                    jdbc.update(sql)
                }
            }.describedAs(sql).isInstanceOf(DuplicateKeyException::class.java)
        }
    }

    @Test
    fun dictOptionsIgnoreTypeCase() {
        val options = listDataOf(restTemplate.getJson("/api/system/dict/options/SYS_NORMAL_DISABLE", adminHeaders()).body)

        assertThat(options).isNotEmpty()
    }

    @Test
    fun loginFailureAlertMergesUsernameCaseVariants() {
        val probe = "case_probe_${System.nanoTime()}"
        repeat(3) {
            for (username in listOf(probe, probe.uppercase())) {
                jdbc.update(
                    "INSERT INTO sys_login_log (username, status, msg, login_time) VALUES (?, 0, '账号或密码错误', LOCALTIMESTAMP(0))",
                    username,
                )
            }
        }

        val heatmap = dataOf(restTemplate.getJson("/api/monitor/login-logs/heatmap?days=7", adminHeaders()).body)

        val matched = mapList(heatmap["anomalies"]).filter { it["key"].toString().equals(probe, ignoreCase = true) }
        assertThat(matched).hasSize(1)
        assertThat((matched[0]["failed"] as Number).toLong()).isEqualTo(6L)
    }

    private fun adminHeaders(): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
