package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SystemCatalogWriteApiTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun roleCrudPersistsAndSoftDeletesRecord() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()

        val create = exchange(
            "/api/system/roles", HttpMethod.POST,
            mapOf(
                "name" to "集成测试角色$suffix",
                "code" to "it_role_$suffix",
                "dataScope" to "SELF",
                "sort" to 88,
                "status" to 1,
                "remark" to "集成测试创建",
            ),
            headers,
        )
        assertThat(create.statusCode).isEqualTo(HttpStatus.OK)
        val id = idOf(create.body)

        val update = exchange(
            "/api/system/roles/$id", HttpMethod.PUT,
            mapOf(
                "name" to "集成测试角色已更新$suffix",
                "dataScope" to "CUSTOM",
                "deptIds" to listOf(6, 8),
                "sort" to 89,
                "status" to 0,
                "remark" to "已更新",
            ),
            headers,
        )
        assertThat(update.statusCode).isEqualTo(HttpStatus.OK)

        val role = rowsOf(dataOf(exchange("/api/system/roles?pageNum=1&pageSize=10&keyword=$suffix", HttpMethod.GET, null, headers).body))[0]
        assertThat(role).containsEntry("name", "集成测试角色已更新$suffix")
        assertThat(role).containsEntry("dataScope", "自定义数据权限")
        assertThat(role).containsEntry("deptIds", listOf(6, 8))

        assertThat(exchange("/api/system/roles/$id", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
        val afterDelete = exchange("/api/system/roles?pageNum=1&pageSize=10&keyword=$suffix", HttpMethod.GET, null, headers)
        assertThat(rowsOf(dataOf(afterDelete.body))).isEmpty()
    }

    /** 前端按这些名称回填数据权限编码，改动时须同步 Roles.vue 的 SCOPES。 */
    @Test
    fun roleListReturnsScopeNamesAndBlankScopeKeepsValue() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val names = mapOf(
            "ALL" to "全部数据权限",
            "DEPT" to "本部门数据权限",
            "SELF" to "仅本人数据权限",
            "CUSTOM" to "自定义数据权限",
            "DEPT_AND_CHILD" to "本部门及以下数据权限",
        )
        val body = mapOf("name" to "数据权限名称测试$suffix", "code" to "it_scope_$suffix")
        val id = idOf(exchange("/api/system/roles", HttpMethod.POST, body, headers).body)
        fun scopeAfterUpdate(scope: String): Any? {
            val update = exchange("/api/system/roles/$id", HttpMethod.PUT, mapOf("dataScope" to scope), headers)
            assertThat(update.statusCode).isEqualTo(HttpStatus.OK)
            return rowsOf(dataOf(exchange("/api/system/roles?keyword=$suffix", HttpMethod.GET, null, headers).body))[0]["dataScope"]
        }

        for ((code, name) in names) {
            assertThat(scopeAfterUpdate(code)).isEqualTo(name)
        }
        assertThat(scopeAfterUpdate("")).isEqualTo("本部门及以下数据权限")

        assertThat(exchange("/api/system/roles/$id", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun deptAndMenuCrudPersistAndDeleteRecords() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()

        val deptCreate = exchange(
            "/api/system/depts", HttpMethod.POST,
            mapOf(
                "parentId" to 1,
                "name" to "集成测试部门$suffix",
                "leader" to "测试负责人",
                "phone" to "",
                "email" to "dept_$suffix@example.com",
                "sort" to 90,
                "status" to 1,
            ),
            headers,
        )
        assertThat(deptCreate.statusCode).isEqualTo(HttpStatus.OK)
        val deptId = idOf(deptCreate.body)

        val deptUpdate = exchange(
            "/api/system/depts/$deptId", HttpMethod.PUT,
            mapOf("name" to "集成测试部门已更新$suffix", "leader" to "新负责人", "status" to 0),
            headers,
        )
        assertThat(deptUpdate.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(exchange("/api/system/depts/$deptId", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)

        val menuCreate = exchange(
            "/api/system/menus", HttpMethod.POST,
            mapOf(
                "parentId" to 100,
                "name" to "集成测试菜单$suffix",
                "type" to "menu",
                "icon" to "menu",
                "path" to "/system/it-$suffix",
                "component" to "system/it/index",
                "permission" to "system:it:list:$suffix",
                "sort" to 90,
                "visible" to 1,
                "status" to 1,
            ),
            headers,
        )
        assertThat(menuCreate.statusCode).isEqualTo(HttpStatus.OK)
        val menuId = idOf(menuCreate.body)

        val menuUpdate = exchange(
            "/api/system/menus/$menuId", HttpMethod.PUT,
            mapOf("name" to "集成测试菜单已更新$suffix", "visible" to 0, "status" to 0),
            headers,
        )
        assertThat(menuUpdate.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(exchange("/api/system/menus/$menuId", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun movingDeptUpdatesDescendantsAndRejectsCycles() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        fun create(parentId: Long, name: String): Long =
            idOf(exchange("/api/system/depts", HttpMethod.POST, mapOf("parentId" to parentId, "name" to "$name$suffix"), headers).body)

        fun move(id: Long, parentId: Long) = exchange("/api/system/depts/$id", HttpMethod.PUT, mapOf("parentId" to parentId), headers)
        fun ancestorsOf(id: Long) = jdbcTemplate.queryForObject("SELECT ancestors FROM sys_dept WHERE id = ?", String::class.java, id)

        val target = create(1, "移动目标")
        val moved = create(1, "被移动部门")
        val child = create(moved, "下级部门")
        val grandchild = create(child, "下下级部门")
        try {
            assertThat(move(moved, target).statusCode).isEqualTo(HttpStatus.OK)
            val movedPath = "${ancestorsOf(target)},$target,$moved"
            assertThat(ancestorsOf(child)).isEqualTo(movedPath)
            assertThat(ancestorsOf(grandchild)).isEqualTo("$movedPath,$child")

            for (invalidParent in listOf(moved, grandchild)) {
                val response = move(moved, invalidParent)
                assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
                assertThat(response.body).containsEntry("message", "上级部门不能是自身或其下级部门")
            }

            assertThat(move(moved, 0).statusCode).isEqualTo(HttpStatus.OK)
            assertThat(ancestorsOf(grandchild)).isEqualTo("$moved,$child")
        } finally {
            for (id in listOf(grandchild, child, moved, target)) {
                jdbcTemplate.update("DELETE FROM sys_dept WHERE id = ?", id)
            }
        }
    }

    @Test
    fun dictionaryAndConfigCrudPersistAndDeleteRecords() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val dictType = "it_dict_$suffix"

        val dictTypeCreate = exchange(
            "/api/system/dict/types", HttpMethod.POST,
            mapOf("dictName" to "集成测试字典$suffix", "dictType" to dictType, "status" to 1, "remark" to "集成测试创建"),
            headers,
        )
        assertThat(dictTypeCreate.statusCode).isEqualTo(HttpStatus.OK)
        val dictTypeId = idOf(dictTypeCreate.body)

        val dictDataCreate = exchange(
            "/api/system/dict/data", HttpMethod.POST,
            mapOf(
                "dictType" to dictType,
                "label" to "选项A",
                "value" to "A",
                "sort" to 1,
                "status" to 1,
                "tone" to "ok",
                "def" to true,
            ),
            headers,
        )
        assertThat(dictDataCreate.statusCode).isEqualTo(HttpStatus.OK)
        val dictDataId = idOf(dictDataCreate.body)

        val dictData = exchange("/api/system/dict/data/$dictType", HttpMethod.GET, null, headers)
        val options = listDataOf(dictData.body)
        assertThat(options.map { it["label"] }).contains("选项A")
        assertThat(options.first { it["label"] == "选项A" }).containsEntry("def", true)

        assertThat(exchange("/api/system/dict/data/$dictDataId", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
        assertThat(exchange("/api/system/dict/types/$dictTypeId", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)

        val configCreate = exchange(
            "/api/system/configs", HttpMethod.POST,
            mapOf(
                "name" to "集成测试参数$suffix",
                "key" to "it.config.$suffix",
                "value" to "enabled",
                "type" to "N",
                "builtin" to false,
                "remark" to "集成测试创建",
            ),
            headers,
        )
        assertThat(configCreate.statusCode).isEqualTo(HttpStatus.OK)
        val configId = idOf(configCreate.body)

        val configUpdate = exchange(
            "/api/system/configs/$configId", HttpMethod.PUT,
            mapOf("name" to "集成测试参数已更新$suffix", "value" to "disabled", "remark" to "已更新"),
            headers,
        )
        assertThat(configUpdate.statusCode).isEqualTo(HttpStatus.OK)

        val config = rowsOf(dataOf(exchange("/api/system/configs?pageNum=1&pageSize=10&keyword=$suffix", HttpMethod.GET, null, headers).body))[0]
        assertThat(config).containsEntry("name", "集成测试参数已更新$suffix")
        assertThat(config).containsEntry("value", "disabled")
        assertThat(config).containsEntry("builtin", false)

        assertThat(exchange("/api/system/configs/$configId", HttpMethod.DELETE, null, headers).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    fun configExportMasksSecretValues() {
        val suffix = System.nanoTime().toString()
        val headers = adminHeaders()
        val ids = listOf("it.secret.$suffix" to "raw-secret-$suffix", "it.plain.$suffix" to "raw-plain-$suffix").map { (key, value) ->
            idOf(exchange("/api/system/configs", HttpMethod.POST, mapOf("name" to key, "key" to key, "value" to value, "type" to "N"), headers).body)
        }

        val export = restTemplate.getSheet("/api/system/configs/export?keyword=$suffix", headers)
        assertThat(export.drop(1).associate { it[1] to it[2] })
            .isEqualTo(mapOf("it.secret.$suffix" to "••••••", "it.plain.$suffix" to "raw-plain-$suffix"))

        ids.forEach { exchange("/api/system/configs/$it", HttpMethod.DELETE, null, headers) }
    }

    private fun exchange(path: String, method: HttpMethod, body: Any?, headers: HttpHeaders): ResponseEntity<JsonMap> =
        restTemplate.exchangeJson(path, method, body, headers)

    private fun adminHeaders(): HttpHeaders = bearerHeaders(TestAuthClient.login(restTemplate, "admin", "admin123"))
}
