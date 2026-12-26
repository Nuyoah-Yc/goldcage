package com.scaffold.common.domain

import com.scaffold.common.exception.BusinessException

/**
 * Unified pagination request model.
 *
 * @property pageNum 当前页码
 * @property pageSize 每页数量
 * @property sortField 排序字段（接口字段名），可用的字段由各列表决定
 * @property sortOrder 排序方向：asc 升序，其余为降序
 */
data class PageQuery(
    val pageNum: Int? = null,
    val pageSize: Int? = null,
    val sortField: String? = null,
    val sortOrder: String? = null,
) {

    fun normalizedPageNum(): Int = pageNum?.takeIf { it >= 1 } ?: DEFAULT_PAGE_NUM

    fun normalizedPageSize(): Int {
        val size = pageSize
        if (size == null || size < 1) {
            return DEFAULT_PAGE_SIZE
        }
        return minOf(size, MAX_PAGE_SIZE)
    }

    /** SQL OFFSET：跳过的行数；页码过大时取 Int 上限，避免溢出成负数。 */
    fun offset(): Int =
        ((normalizedPageNum() - 1L) * normalizedPageSize()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /**
     * 列表排序：前端传来的 [sortField] 只能从 [columns]（接口字段名到 SQL 列）中选取，未传时用 [default]。
     * [default] 同时附在后面，排序列的值相同时各页的顺序仍然固定。
     */
    fun orderBy(default: String, columns: Map<String, String> = emptyMap()): OrderBy {
        val field = sortField?.takeIf { it.isNotBlank() } ?: return OrderBy(default)
        val column = columns[field] ?: throw BusinessException("不支持按 $field 排序")
        val direction = if ("asc".equals(sortOrder, ignoreCase = true)) "ASC" else "DESC"
        return OrderBy("$column $direction NULLS LAST, $default")
    }

    companion object {
        const val DEFAULT_PAGE_NUM = 1
        const val DEFAULT_PAGE_SIZE = 10
        const val MAX_PAGE_SIZE = 100
    }
}

/** 可以直接拼入 SQL 的排序片段，只能由 [PageQuery.orderBy] 产生；在 Mapper 中写作 `ORDER BY ${orderBy.sql}`。 */
class OrderBy internal constructor(val sql: String)
