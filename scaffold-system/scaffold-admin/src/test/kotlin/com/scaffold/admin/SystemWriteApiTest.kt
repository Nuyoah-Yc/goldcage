package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SystemWriteApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Test
    fun backendPermissionAnnotationRejectsUserWithoutPermission() {
        val response = restTemplate.getJson("/api/system/users", bearerHeaders(login("chensy", "admin123")))

        assertThat(response.statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.body).containsEntry("code", 403)
        assertThat(response.body).containsEntry("message", "没有访问权限")
    }

    @Test
    fun postCrudPersistsAndSoftDeletesRecord() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val createBody = mapOf(
            "postCode" to "qa_$suffix",
            "postName" to "测试岗位$suffix",
            "sort" to 99,
            "status" to 1,
            "remark" to "集成测试创建",
        )

        val create = restTemplate.exchangeJson("/api/system/posts", HttpMethod.POST, createBody, headers)
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)
        val id = idOf(create.body)

        val update = restTemplate.exchangeJson(
            "/api/system/posts/$id",
            HttpMethod.PUT,
            mapOf("postName" to "测试岗位已更新$suffix", "sort" to 100, "status" to 0, "remark" to "已更新"),
            headers,
        )
        assertThat(update.statusCode).isEqualTo(HttpStatus.OK)

        val row = rowsOf(dataOf(restTemplate.getJson("/api/system/posts?pageNum=1&pageSize=10&keyword=$suffix", headers).body))[0]
        assertThat(row).containsEntry("postName", "测试岗位已更新$suffix")
        assertThat(row).containsEntry("status", 0)

        val delete = restTemplate.exchangeJson("/api/system/posts/$id", HttpMethod.DELETE, null, headers)
        assertThat(delete.statusCode).isEqualTo(HttpStatus.OK)

        val afterDelete = restTemplate.getJson("/api/system/posts?pageNum=1&pageSize=10&keyword=$suffix", headers)
        assertThat(rowsOf(dataOf(afterDelete.body))).isEmpty()
    }

    @Test
    fun userCrudPersistsAssignmentsAndSoftDeletesRecord() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val id = createUser(headers, "it_$suffix", "集成测试用户$suffix")

        val update = restTemplate.exchangeJson(
            "/api/system/users/$id",
            HttpMethod.PUT,
            mapOf(
                "nickname" to "集成测试用户已更新$suffix",
                "deptId" to 7,
                "status" to 0,
                "roleIds" to listOf(5),
                "postIds" to listOf(7),
            ),
            headers,
        )
        assertThat(update.statusCode).isEqualTo(HttpStatus.OK)

        val row = rowsOf(dataOf(restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&keyword=$suffix", headers).body))[0]
        assertThat(row).containsEntry("nickname", "集成测试用户已更新$suffix")
        assertThat(row).containsEntry("deptName", "测试质量部")
        assertThat(row).containsEntry("status", 0)

        val delete = restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, headers)
        assertThat(delete.statusCode).isEqualTo(HttpStatus.OK)

        val afterDelete = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&keyword=$suffix", headers)
        assertThat(rowsOf(dataOf(afterDelete.body))).isEmpty()
    }

    @Test
    fun builtinAdminCannotBeDisabledOrDeleted() {
        val headers = adminHeaders()

        val disable = restTemplate.exchangeJson("/api/system/users/1/status", HttpMethod.PUT, mapOf("status" to 0), headers)
        assertThat(disable.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(disable.body).containsEntry("message", "内置管理员不允许停用")

        val delete = restTemplate.exchangeJson("/api/system/users/1", HttpMethod.DELETE, null, headers)
        assertThat(delete.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(delete.body).containsEntry("message", "内置管理员不允许删除")
    }

    @Test
    fun softDeletedUserDoesNotBlockRoleDeletion() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()

        val role = restTemplate.exchangeJson(
            "/api/system/roles",
            HttpMethod.POST,
            mapOf(
                "name" to "软删用户角色$suffix",
                "code" to "soft_user_role_$suffix",
                "dataScope" to "SELF",
                "sort" to 99,
                "status" to 1,
                "menuIds" to listOf(101),
            ),
            headers,
        )
        assertThat(role.statusCode).isEqualTo(HttpStatus.OK)
        val roleId = idOf(role.body)

        val user = restTemplate.exchangeJson(
            "/api/system/users",
            HttpMethod.POST,
            mapOf(
                "username" to "soft_role_$suffix",
                "nickname" to "软删角色用户$suffix",
                "password" to "admin123",
                "deptId" to 6,
                "status" to 1,
                "roleIds" to listOf(roleId),
                "postIds" to listOf(6),
            ),
            headers,
        )
        assertThat(user.statusCode).isEqualTo(HttpStatus.OK)
        val userId = idOf(user.body)

        assertThat(restTemplate.exchangeJson("/api/system/users/$userId", HttpMethod.DELETE, null, headers).statusCode)
            .isEqualTo(HttpStatus.OK)

        val deleteRole = restTemplate.exchangeJson("/api/system/roles/$roleId", HttpMethod.DELETE, null, headers)
        assertThat(deleteRole.statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun userStatusPasswordAndExportApisWork() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val username = "it_user_ext_$suffix"
        val id = createUser(headers, username, "用户增强测试$suffix")

        val disable = restTemplate.exchangeJson("/api/system/users/$id/status", HttpMethod.PUT, mapOf("status" to 0), headers)
        assertThat(disable.statusCode).isEqualTo(HttpStatus.OK)

        val disabledLogin = TestAuthClient.loginResponse(restTemplate, username, "admin123")
        assertThat(disabledLogin.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(disabledLogin.body).containsEntry("message", "账号已停用")

        val enable = restTemplate.exchangeJson("/api/system/users/$id/status", HttpMethod.PUT, mapOf("status" to 1), headers)
        assertThat(enable.statusCode).isEqualTo(HttpStatus.OK)

        val reset = restTemplate.exchangeJson("/api/system/users/$id/password", HttpMethod.PUT, mapOf("password" to "Yy@123456"), headers)
        assertThat(reset.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(login(username, "Yy@123456")).isNotBlank()

        val export = restTemplate.getSheet("/api/system/users/export?keyword=$suffix", headers)
        assertThat(export.first()).containsExactly("登录账号", "用户昵称", "手机号", "邮箱", "部门", "岗位", "角色", "状态", "创建时间", "最近登录")
        assertThat(export.drop(1).map { it[0] }).containsExactly(username)

        restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, headers)
    }

    @Test
    fun deletedUsernameCanBeReusedAndDefaultPasswordComesFromConfig() {
        val username = "it_reuse_${System.nanoTime()}"
        val headers = adminHeaders()
        val body = mapOf("username" to username, "nickname" to "重建账号")

        val first = restTemplate.exchangeJson("/api/system/users", HttpMethod.POST, body, headers)
        assertThat(first.statusCode).isEqualTo(HttpStatus.OK)
        // 未传密码时取参数 sys.user.initPassword（种子值），不再是固定弱密码
        assertThat(login(username, "Yy@123456")).isNotBlank()
        assertThat(TestAuthClient.loginResponse(restTemplate, username, "admin123").statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        restTemplate.exchangeJson("/api/system/users/${idOf(first.body)}", HttpMethod.DELETE, null, headers)

        val second = restTemplate.exchangeJson("/api/system/users", HttpMethod.POST, body + ("nickname" to "再次创建"), headers)
        assertThat(second.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(idOf(second.body)).isNotEqualTo(idOf(first.body))
        restTemplate.exchangeJson("/api/system/users/${idOf(second.body)}", HttpMethod.DELETE, null, headers)

        val shortPassword = restTemplate.exchangeJson("/api/system/users", HttpMethod.POST, body + ("password" to "1"), headers)
        assertThat(shortPassword.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(shortPassword.body).containsEntry("message", "密码长度必须在6到64位之间")
    }

    @Test
    fun userListReturnsAssociationIdsAndEmptyContactClearsValue() {
        val username = "it_multi_${System.nanoTime()}"
        val headers = adminHeaders()
        val id = createUser(headers, username, "多岗位用户")

        val update = restTemplate.exchangeJson(
            "/api/system/users/$id",
            HttpMethod.PUT,
            mapOf("roleIds" to listOf(3, 4), "postIds" to listOf(5, 6), "email" to ""),
            headers,
        )
        assertThat(update.statusCode).isEqualTo(HttpStatus.OK)

        val row = rowsOf(dataOf(restTemplate.getJson("/api/system/users?keyword=$username", headers).body))[0]
        assertThat(row).containsEntry("deptId", 6).containsEntry("email", "")
        assertThat(row).containsEntry("roleIds", listOf(3, 4)).containsEntry("postIds", listOf(5, 6))
        assertThat(row).doesNotContainKeys("roleIdsText", "postIdsText")

        restTemplate.exchangeJson("/api/system/users/$id", HttpMethod.DELETE, null, headers)
    }

    private fun createUser(headers: HttpHeaders, username: String, nickname: String): Long {
        val create = restTemplate.exchangeJson(
            "/api/system/users",
            HttpMethod.POST,
            mapOf(
                "username" to username,
                "nickname" to nickname,
                "password" to "admin123",
                "phone" to "",
                "email" to "$username@example.com",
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

    private fun login(username: String, password: String): String = TestAuthClient.login(restTemplate, username, password)

    private fun adminHeaders(): HttpHeaders = bearerHeaders(login("admin", "admin123"))
}
