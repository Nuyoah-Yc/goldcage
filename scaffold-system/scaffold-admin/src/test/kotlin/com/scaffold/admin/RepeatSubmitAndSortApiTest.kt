package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RepeatSubmitAndSortApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    /** 部门没有唯一约束，连点会产生多条相同数据，正好检验防重复提交。 */
    @Test
    fun concurrentIdenticalSubmitsCreateOnlyOneRow() {
        val headers = adminHeaders()
        val name = "防重复部门${System.nanoTime()}"
        val body = mapOf("name" to name, "parentId" to 1)
        Executors.newFixedThreadPool(8).use { pool ->
            val statuses = pool.invokeAll(List(8) { Callable { restTemplate.exchangeJson("/api/system/depts", HttpMethod.POST, body, headers) } })
                .map { it.get() }
            assertThat(statuses.count { it.statusCode == HttpStatus.OK }).isEqualTo(1)
            assertThat(statuses.filter { it.statusCode != HttpStatus.OK }.map { it.body!!["message"] }).containsOnly("请勿重复提交")
        }
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE dept_name = ?", Int::class.java, name)).isEqualTo(1)

        // 内容不同不受影响；其他会话中的同一用户仍会被拦截
        assertThat(restTemplate.exchangeJson("/api/system/depts", HttpMethod.POST, body + ("sort" to 2), headers).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(restTemplate.exchangeJson("/api/system/depts", HttpMethod.POST, body, adminHeaders()).body).containsEntry("message", "请勿重复提交")
        jdbcTemplate.update("DELETE FROM sys_dept WHERE dept_name = ?", name)
    }

    @Test
    fun failedSubmitCanBeRetriedImmediately() {
        val headers = adminHeaders()
        repeat(2) {
            val response = restTemplate.exchangeJson("/api/system/depts", HttpMethod.POST, mapOf("sort" to 1), headers)
            assertThat(response.body).containsEntry("message", "部门名称不能为空")
        }
    }

    @Test
    fun listsAndExportsFollowRequestedSort() {
        val headers = adminHeaders()
        val byCode = rowsOf(dataOf(restTemplate.getJson("/api/system/posts?pageSize=100&sortField=sort&sortOrder=desc", headers).body)).map { it["sort"] as Int }
        assertThat(byCode).isSortedAccordingTo(reverseOrder()).hasSizeGreaterThan(3)
        val exported = restTemplate.getSheet("/api/system/posts/export?sortField=sort&sortOrder=desc", headers).drop(1).map { it[2].toInt() }
        assertThat(exported).isEqualTo(byCode)

        // 逐个检查各列表声明的排序字段都能执行
        val sortable = mapOf(
            "/api/system/users" to listOf("username", "nickname", "deptName", "status", "createTime", "lastLogin"),
            "/api/system/roles" to listOf("name", "code", "status", "createTime"),
            "/api/system/posts" to listOf("postCode", "postName", "sort", "status", "createTime"),
            "/api/system/dict/types" to listOf("dictName", "dictType", "status", "createTime"),
            "/api/system/configs" to listOf("name", "key", "createTime"),
            "/api/monitor/oper-logs" to listOf("module", "operName", "cost", "result", "operTime"),
            "/api/monitor/login-logs" to listOf("username", "ip", "status", "loginTime"),
            "/api/files" to listOf("name", "size", "createBy", "createTime"),
        )
        for ((path, fields) in sortable) {
            for (field in fields) {
                assertThat(restTemplate.getJson("$path?sortField=$field&sortOrder=asc", headers).statusCode).`as`("$path $field").isEqualTo(HttpStatus.OK)
            }
            val rejected = restTemplate.getJson("$path?sortField=id;DROP", headers)
            assertThat(rejected.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(rejected.body!!["message"].toString()).startsWith("不支持按")
        }
    }

    private fun adminHeaders() = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
