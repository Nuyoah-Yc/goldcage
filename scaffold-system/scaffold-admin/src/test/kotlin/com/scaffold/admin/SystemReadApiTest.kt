package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SystemReadApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Test
    fun userAndRoleListsReturnFrontendFields() {
        val headers = adminHeaders()

        val users = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=5&keyword=admin", headers)
        assertThat(users.statusCode).isEqualTo(HttpStatus.OK)
        val userPage = dataOf(users.body)
        assertThat((userPage["total"] as Number).toLong()).isGreaterThanOrEqualTo(1)
        val user = rowsOf(userPage)[0]
        assertThat(user).containsEntry("username", "admin")
        assertThat(user).containsKeys("nickname", "deptName", "postName", "roleName", "lastLogin")

        val roles = restTemplate.getJson("/api/system/roles?pageNum=1&pageSize=10&keyword=admin", headers)
        assertThat(roles.statusCode).isEqualTo(HttpStatus.OK)
        val role = rowsOf(dataOf(roles.body))[0]
        assertThat(role).containsEntry("code", "super_admin")
        assertThat(role).containsEntry("builtin", true)
        assertThat((role["userCount"] as Number).toLong()).isGreaterThanOrEqualTo(1)
    }

    @Test
    fun usersListFiltersByPostId() {
        // 种子数据 sys_user_post 仅 (1,3),(2,5),(3,6)：岗位 3 下只有 admin
        val response = restTemplate.getJson("/api/system/users?pageNum=1&pageSize=10&postId=3", adminHeaders())
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val page = dataOf(response.body)
        assertThat((page["total"] as Number).toLong()).isEqualTo(1L)
        assertThat(rowsOf(page)[0]).containsEntry("username", "admin")
    }

    @Test
    fun usersListUsesPaginationDefaultsAndBounds() {
        val headers = adminHeaders()

        val defaults = dataOf(restTemplate.getJson("/api/system/users", headers).body)
        assertThat(defaults).containsEntry("pageNum", 1).containsEntry("pageSize", 10)

        val clamped = dataOf(restTemplate.getJson("/api/system/users?pageNum=0&pageSize=500", headers).body)
        assertThat(clamped).containsEntry("pageNum", 1).containsEntry("pageSize", 100)
    }

    @Test
    fun permissionGraphReturnsRolesMenusAndUserRoleLinks() {
        val response = restTemplate.getJson("/api/system/permissions/graph", adminHeaders())
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val graph = dataOf(response.body)
        assertThat(graph).containsEntry("usersVisible", true)
        val roles = mapList(graph["roles"])
        assertThat(roles.map { it["code"] }).contains("super_admin")
        assertThat(roles[0]).containsKeys("id", "name", "dataScope", "builtin", "userCount", "menuIds")
        assertThat(mapList(graph["menus"]).map { it["permission"] }).contains("system:user:remove")
        val users = mapList(graph["users"])
        assertThat(users.map { it["username"] }).contains("admin")
        assertThat(users[0]).doesNotContainKeys("password", "phone", "email")
        assertThat(graph["userRoles"] as List<*>).anyMatch { (it as List<*>).size == 2 }
    }

    @Test
    fun permissionGraphRequiresLogin() {
        val response = restTemplate.exchange("/api/system/permissions/graph", HttpMethod.GET, HttpEntity.EMPTY, MAP_TYPE)
        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun menuAndDeptApisReturnTreeStructures() {
        val headers = adminHeaders()

        val menus = restTemplate.getJson("/api/system/menus/tree", headers)
        assertThat(menus.statusCode).isEqualTo(HttpStatus.OK)
        val menuTree = listDataOf(menus.body)
        assertThat(menuTree.map { it["path"] }).contains("/dashboard", "/system")
        val systemMenu = menuTree.first { it["path"] == "/system" }
        assertThat(mapList(systemMenu["children"]).map { it["path"] }).contains("/system/user", "/system/role")

        val depts = restTemplate.getJson("/api/system/depts/tree", headers)
        assertThat(depts.statusCode).isEqualTo(HttpStatus.OK)
        val deptTree = listDataOf(depts.body)
        assertThat(deptTree.map { it["name"] }).contains("云原科技集团")
        assertThat(mapList(deptTree[0]["children"]).map { it["name"] }).contains("研发中心", "产品中心")
    }

    @Test
    fun dictionaryConfigAndLogApisReturnData() {
        val headers = adminHeaders()

        val dictTypes = restTemplate.getJson("/api/system/dict/types?pageNum=1&pageSize=20", headers)
        assertThat(dictTypes.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(rowsOf(dataOf(dictTypes.body)).map { it["dictType"] }).contains("sys_user_sex")

        val dictData = restTemplate.getJson("/api/system/dict/data/sys_user_sex", headers)
        assertThat(dictData.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(listDataOf(dictData.body).map { it["label"] }).contains("男", "女")

        val configs = restTemplate.getJson("/api/system/configs?pageNum=1&pageSize=20", headers)
        assertThat(configs.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(rowsOf(dataOf(configs.body)).map { it["key"] }).contains("sys.user.initPassword")

        val loginLogs = restTemplate.getJson("/api/monitor/login-logs?pageNum=1&pageSize=5&keyword=admin", headers)
        assertThat(loginLogs.statusCode).isEqualTo(HttpStatus.OK)
        assertThat((dataOf(loginLogs.body)["total"] as Number).toLong()).isGreaterThanOrEqualTo(1)
    }

    private fun adminHeaders(): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
