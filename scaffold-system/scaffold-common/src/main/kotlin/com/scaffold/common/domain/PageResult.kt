package com.scaffold.common.domain

/**
 * Unified pagination response model.
 *
 * @property rows 当前页数据
 * @property total 总记录数
 * @property pageNum 当前页码
 * @property pageSize 每页数量
 */
data class PageResult<T>(
    val rows: List<T>,
    val total: Long,
    val pageNum: Int,
    val pageSize: Int,
) {

    companion object {
        @JvmStatic
        fun <T> of(rows: List<T>, total: Long, pageNum: Int, pageSize: Int): PageResult<T> =
            PageResult(rows, total, pageNum, pageSize)

        /** 页码与每页数量取查询条件归一化后的值。 */
        @JvmStatic
        fun <T> of(rows: List<T>, total: Long, query: PageQuery): PageResult<T> =
            PageResult(rows, total, query.normalizedPageNum(), query.normalizedPageSize())
    }
}
