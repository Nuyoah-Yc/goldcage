package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.requireText
import com.scaffold.common.util.treeOf
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.DeptWriteRequest
import com.scaffold.system.mapper.SysDeptMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 部门管理。 */
@Service
class SysDeptService(private val mapper: SysDeptMapper) {

    fun depts(keyword: String?, status: Int?): List<Map<String, Any?>> = treeOf(mapper.selectDepts(keyword, status))

    fun exportDepts(keyword: String?, status: Int?): ByteArray = excelOf(
        "部门",
        listOf("部门名称", "负责人", "联系电话", "邮箱", "排序", "状态"),
        mapper.selectDepts(keyword, status).map { row ->
            listOf(row["name"], row["leader"], row["phone"], row["email"], row["sort"], statusText(row["status"]))
        },
    )

    @Transactional
    fun createDept(request: DeptWriteRequest): IdResponse {
        val name = requireText(request.name, "部门名称不能为空")
        val parentId = request.parentId ?: 0L
        val row = linkedMapOf<String, Any?>(
            "parentId" to parentId,
            "ancestors" to ancestorsFor(parentId),
            "name" to name,
            "leader" to request.leader,
            "phone" to request.phone,
            "email" to request.email,
            "sort" to (request.sort ?: 0),
            "status" to (request.status ?: 1),
        )
        mapper.insertDept(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    @Transactional
    fun updateDept(id: Long, request: DeptWriteRequest) {
        val previousAncestors = mapper.selectDeptAncestors(id)
        val ancestors = request.parentId?.let(::ancestorsFor)
        // ancestors 含上级自身，因此同时覆盖「上级是自己」与「上级是自己的下级」
        if (ancestors != null && id.toString() in ancestors.split(",")) {
            throw BusinessException("上级部门不能是自身或其下级部门")
        }
        val row = mapOf(
            "parentId" to request.parentId,
            "ancestors" to ancestors,
            "name" to trimToNull(request.name),
            "leader" to request.leader,
            "phone" to request.phone,
            "email" to request.email,
            "sort" to request.sort,
            "status" to request.status,
        )
        if (mapper.updateDept(id, row, currentUsername()) == 0) {
            throw BusinessException("部门不存在或已删除")
        }
        if (ancestors != null && ancestors != previousAncestors) {
            mapper.updateDescendantAncestors(id, ancestorsFor(id), currentUsername())
        }
    }

    @Transactional
    fun deleteDept(id: Long) {
        if (mapper.countDeptChildren(id) > 0) {
            throw BusinessException("存在下级部门，不能删除")
        }
        if (mapper.countDeptUsers(id) > 0) {
            throw BusinessException("部门已关联用户，不能删除")
        }
        if (mapper.softDeleteDept(id, currentUsername()) == 0) {
            throw BusinessException("部门不存在或已删除")
        }
    }

    private fun ancestorsFor(parentId: Long): String {
        if (parentId == 0L) {
            return ""
        }
        val parentAncestors = mapper.selectDeptAncestors(parentId) ?: throw BusinessException("上级部门不存在或已删除")
        return if (parentAncestors.isBlank()) parentId.toString() else "$parentAncestors,$parentId"
    }
}
