package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.PostWriteRequest
import com.scaffold.system.mapper.SysPostMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 岗位管理。 */
@Service
class SysPostService(private val mapper: SysPostMapper) {

    fun posts(query: PageQuery, keyword: String?, status: Int?): PageResult<Map<String, Any?>> {
        val total = mapper.countPosts(keyword, status)
        return PageResult.of(mapper.selectPosts(keyword, status, query.orderBy(POST_ORDER, POST_SORTS), query.offset(), query.normalizedPageSize()), total, query)
    }

    fun exportPosts(query: PageQuery, keyword: String?, status: Int?): ByteArray = excelOf(
        "岗位",
        listOf("岗位编码", "岗位名称", "排序", "状态", "创建时间", "备注"),
        mapper.selectPosts(keyword, status, query.orderBy(POST_ORDER, POST_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(row["postCode"], row["postName"], row["sort"], statusText(row["status"]), row["createTime"], row["remark"])
        },
    )

    @Transactional
    fun createPost(request: PostWriteRequest): IdResponse {
        val postCode = requireText(request.postCode, "岗位编码不能为空")
        val postName = requireText(request.postName, "岗位名称不能为空")
        if (mapper.countPostCode(postCode, null) > 0) {
            throw BusinessException("岗位编码已存在")
        }
        val row = linkedMapOf<String, Any?>(
            "postCode" to postCode,
            "postName" to postName,
            "sort" to (request.sort ?: 0),
            "status" to (request.status ?: 1),
            "remark" to request.remark,
        )
        mapper.insertPost(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    @Transactional
    fun updatePost(id: Long, request: PostWriteRequest) {
        val row = mapOf(
            "postName" to trimToNull(request.postName),
            "sort" to request.sort,
            "status" to request.status,
            "remark" to request.remark,
        )
        if (mapper.updatePost(id, row, currentUsername()) == 0) {
            throw BusinessException("岗位不存在或已删除")
        }
    }

    @Transactional
    fun deletePost(id: Long) {
        if (mapper.softDeletePost(id, currentUsername()) == 0) {
            throw BusinessException("岗位不存在或已删除")
        }
    }

    companion object {
        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        internal const val POST_ORDER = "p.sort, p.id"
        private val POST_SORTS = mapOf(
            "postCode" to "p.post_code", "postName" to "p.post_name", "sort" to "p.sort",
            "status" to "p.status", "createTime" to "p.create_time",
        )
    }
}
