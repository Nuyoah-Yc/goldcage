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
class OperationLogAspectApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun annotatedWriteEndpointCreatesOperationLog() {
        val suffix = System.nanoTime().toString()
        val postName = "日志切面测试岗位$suffix"
        val headers = adminHeaders()

        val create = restTemplate.exchangeJson(
            "/api/system/posts",
            HttpMethod.POST,
            mapOf(
                "postCode" to "log_$suffix",
                "postName" to postName,
                "sort" to 88,
                "status" to 1,
                "remark" to "操作日志切面测试",
            ),
            headers,
        )
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)
        val id = idOf(create.body)

        val log = jdbcTemplate.queryForMap(
            """
            SELECT module, action, request_method, request_url, request_params, oper_name, result, error_msg
            FROM sys_oper_log
            WHERE module = '岗位管理' AND action = '新增' AND request_url = '/api/system/posts'
            ORDER BY id DESC
            LIMIT 1
            """.trimIndent()
        )
        assertThat(log).containsEntry("module", "岗位管理")
        assertThat(log).containsEntry("action", "新增")
        assertThat(log).containsEntry("request_method", "POST")
        assertThat(log).containsEntry("request_url", "/api/system/posts")
        assertThat(log).containsEntry("oper_name", "admin")
        assertThat((log["result"] as Number).toInt()).isEqualTo(1)
        assertThat(log["request_params"] as String).contains(postName)
        assertThat(log["error_msg"]).isNull()

        val logs = restTemplate.getJson("/api/monitor/oper-logs?pageNum=1&pageSize=5&keyword=$postName", headers)
        assertThat(logs.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(rowsOf(dataOf(logs.body))).anyMatch {
            it["module"] == "岗位管理" && it["action"] == "新增" && it["url"] == "/api/system/posts"
        }

        restTemplate.exchangeJson("/api/system/posts/$id", HttpMethod.DELETE, null, headers)
    }

    @Test
    fun operationLogMasksPasswordFields() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val id = createUser(headers, suffix)

        val reset = restTemplate.exchangeJson(
            "/api/system/users/$id/password",
            HttpMethod.PUT,
            mapOf("password" to "Sensitive@123"),
            headers,
        )
        assertThat(reset.statusCode).isEqualTo(HttpStatus.OK)

        val params = jdbcTemplate.queryForObject(
            """
            SELECT request_params
            FROM sys_oper_log
            WHERE module = '用户管理' AND action = '重置密码' AND request_url = ?
            ORDER BY id DESC
            LIMIT 1
            """.trimIndent(),
            String::class.java,
            "/api/system/users/$id/password",
        )
        assertThat(params).doesNotContain("Sensitive@123")
        assertThat(params).contains("\"password\":\"******\"")

        restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, headers)
    }

    @Test
    fun operationLogMasksConfigValues() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val key = "it.log.$suffix"

        val create = restTemplate.exchangeJson(
            "/api/system/configs",
            HttpMethod.POST,
            mapOf("name" to "日志打码参数$suffix", "key" to key, "value" to "raw-create-$suffix", "type" to "N"),
            headers,
        )
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)
        val id = idOf(create.body)
        val update = restTemplate.exchangeJson(
            "/api/system/configs/$id",
            HttpMethod.PUT,
            mapOf("name" to "日志打码参数$suffix", "value" to "raw-update-$suffix"),
            headers,
        )
        assertThat(update.statusCode).isEqualTo(HttpStatus.OK)

        val params = jdbcTemplate.queryForList(
            "SELECT request_params FROM sys_oper_log WHERE module = '参数配置' AND request_params LIKE ? ORDER BY id",
            String::class.java,
            "%日志打码参数$suffix%",
        )
        assertThat(params).hasSize(2)
        assertThat(params[0]).contains(key)
        params.forEach {
            assertThat(it).contains("\"value\":\"******\"")
            assertThat(it).doesNotContain("raw-create-$suffix", "raw-update-$suffix")
        }

        restTemplate.exchangeJson("/api/system/configs/$id", HttpMethod.DELETE, null, headers)
    }

    @Test
    fun forgedForwardedForNeitherBreaksRequestNorReachesLog() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders().apply { add("X-Forwarded-For", "9".repeat(80)) }

        val create = restTemplate.exchangeJson(
            "/api/system/posts",
            HttpMethod.POST,
            mapOf("postCode" to "xff_$suffix", "postName" to "伪造来源岗位$suffix"),
            headers,
        )
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)

        val ip = jdbcTemplate.queryForObject(
            "SELECT ip FROM sys_oper_log WHERE request_params LIKE ? ORDER BY id DESC LIMIT 1",
            String::class.java,
            "%xff_$suffix%",
        )
        assertThat(ip).isNotBlank().doesNotContain("9999")

        restTemplate.exchangeJson("/api/system/posts/${idOf(create.body)}", HttpMethod.DELETE, null, headers)
    }

    private fun createUser(headers: HttpHeaders, suffix: String): Long {
        val create = restTemplate.exchangeJson(
            "/api/system/users",
            HttpMethod.POST,
            mapOf(
                "username" to "log_user_$suffix",
                "nickname" to "日志切面用户$suffix",
                "password" to "admin123",
                "phone" to "",
                "email" to "log_user_$suffix@example.com",
                "deptId" to 6,
                "status" to 1,
                "roleIds" to listOf(4),
                "postIds" to listOf(6),
            ),
            headers,
        )
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)
        return idOf(create.body)
    }

    private fun adminHeaders(): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
