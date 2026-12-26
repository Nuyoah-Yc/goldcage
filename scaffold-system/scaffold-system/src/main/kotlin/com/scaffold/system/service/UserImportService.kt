package com.scaffold.system.service

import com.scaffold.common.domain.PageQuery
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.ExcelColumn
import com.scaffold.common.util.ExcelRow
import com.scaffold.common.util.excelTemplate
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.readExcel
import com.scaffold.framework.web.ImportResult
import com.scaffold.framework.web.importRows
import com.scaffold.system.domain.dto.UserWriteRequest
import com.scaffold.system.mapper.SysDeptMapper
import com.scaffold.system.mapper.SysPostMapper
import com.scaffold.system.mapper.SysRoleMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 用户导入：列名与用户导出一致，部门、岗位、角色按名称填写，逐行走 [SysUserService.createUser] 的同一套校验。 */
@Service
class UserImportService(
    private val userService: SysUserService,
    private val roleMapper: SysRoleMapper,
    private val deptMapper: SysDeptMapper,
    private val postMapper: SysPostMapper,
) {

    fun template(): ByteArray = excelTemplate("用户导入", COLUMNS)

    @Transactional
    fun importUsers(content: ByteArray): ImportResult {
        val rows = readExcel(content, COLUMNS)
        val depts = deptIndex()
        val posts = nameIndex(postMapper.selectPosts(null, ENABLED, PageQuery().orderBy("p.id"), 0, EXPORT_LIMIT), "postName")
        val roles = nameIndex(roleMapper.selectRoles(null, ENABLED, PageQuery().orderBy("r.id"), 0, EXPORT_LIMIT), "name")
        // 导入的账号都用初始密码，只加密一次；逐行加密时上千行要等一分钟以上
        val password = userService.encodedInitPassword()
        return importRows(rows, COLUMNS) { row ->
            userService.createUser(
                UserWriteRequest(
                    username = row["username"],
                    nickname = row["nickname"],
                    phone = matching(row, "phone", PHONE, "手机号格式不正确"),
                    email = matching(row, "email", EMAIL, "邮箱格式不正确"),
                    deptId = row["dept"]?.let { resolve(depts, it, "部门", "请填写完整路径，如 总公司/研发部") },
                    status = statusOf(row["status"]),
                    roleIds = row.list("roles").map { resolve(roles, it, "角色", "请先修改角色名称") },
                    postIds = row.list("posts").map { resolve(posts, it, "岗位", "请先修改岗位名称") },
                ),
                password,
            )
        }
    }

    /** 部门既可以只写名称，也可以写「上级/下级」的完整路径；只收录启用的部门。 */
    private fun deptIndex(): Map<String, List<Long>> {
        val rows = deptMapper.selectDepts(null, null)
        val byId = rows.associateBy { numberAsLong(it["id"]) }
        val index = HashMap<String, MutableList<Long>>()
        for (row in rows.filter { numberAsLong(it["status"]) == 1L }) {
            val id = numberAsLong(row["id"])
            val path = generateSequence(row) { byId[numberAsLong(it["parentId"])] }.map { it["name"].toString() }.toList().asReversed()
            setOf(path.last(), path.joinToString("/")).forEach { index.getOrPut(it) { mutableListOf() } += id }
        }
        return index
    }

    private fun nameIndex(rows: List<Map<String, Any?>>, nameKey: String): Map<String, List<Long>> =
        rows.groupBy({ it[nameKey].toString() }, { numberAsLong(it["id"]) })

    private fun resolve(index: Map<String, List<Long>>, name: String, label: String, ambiguousHint: String): Long {
        val ids = index[name] ?: throw BusinessException("$label「$name」不存在或已停用")
        return ids.singleOrNull() ?: throw BusinessException("有多个名为「$name」的$label，$ambiguousHint")
    }

    private fun matching(row: ExcelRow, key: String, pattern: Regex, message: String): String? =
        row[key]?.also { if (!pattern.matches(it)) throw BusinessException(message) }

    private fun statusOf(text: String?): Int = when (text) {
        null, "正常" -> 1
        "停用" -> 0
        else -> throw BusinessException("状态只能填写正常或停用")
    }

    companion object {
        private const val ENABLED = 1

        // 与前端 utils/validate.ts 的规则一致
        private val PHONE = Regex("[\\d-]{7,20}")
        private val EMAIL = Regex("\\S+@\\S+\\.\\S+")

        private val COLUMNS = listOf(
            ExcelColumn("username", "登录账号", required = true, maxLength = 64, example = "zhangsan"),
            ExcelColumn("nickname", "用户昵称", required = true, maxLength = 64, example = "张三"),
            ExcelColumn("phone", "手机号", maxLength = 32, example = "13800000000"),
            ExcelColumn("email", "邮箱", maxLength = 128, example = "zhangsan@example.com"),
            ExcelColumn("dept", "部门", required = true, maxLength = 500, example = "研发中心"),
            ExcelColumn("posts", "岗位", maxLength = 500, example = "多个用逗号分隔，可不填"),
            ExcelColumn("roles", "角色", required = true, maxLength = 500, example = "多个用逗号分隔"),
            ExcelColumn("status", "状态", example = "正常"),
        )
    }
}
