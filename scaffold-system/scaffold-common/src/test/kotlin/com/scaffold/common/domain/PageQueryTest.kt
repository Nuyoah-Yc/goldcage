package com.scaffold.common.domain

import com.scaffold.common.exception.BusinessException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PageQueryTest {

    @Test
    fun normalizesMissingAndInvalidPaginationValues() {
        val query = PageQuery(0, 500, "createTime", "descending")

        assertThat(query.normalizedPageNum()).isEqualTo(1)
        assertThat(query.normalizedPageSize()).isEqualTo(100)
    }

    @Test
    fun keepsValidPaginationValues() {
        val query = PageQuery(2, 20, "username", "asc")

        assertThat(query.normalizedPageNum()).isEqualTo(2)
        assertThat(query.normalizedPageSize()).isEqualTo(20)
        assertThat(query.sortField).isEqualTo("username")
    }

    @Test
    fun defaultsWhenAllValuesMissing() {
        val query = PageQuery()

        assertThat(query.normalizedPageNum()).isEqualTo(PageQuery.DEFAULT_PAGE_NUM)
        assertThat(query.normalizedPageSize()).isEqualTo(PageQuery.DEFAULT_PAGE_SIZE)
    }

    @Test
    fun offsetSkipsPreviousPagesWithoutOverflow() {
        assertThat(PageQuery().offset()).isZero()
        assertThat(PageQuery(pageNum = 3, pageSize = 20).offset()).isEqualTo(40)
        assertThat(PageQuery(pageNum = Int.MAX_VALUE, pageSize = 100).offset()).isEqualTo(Int.MAX_VALUE)
    }

    @Test
    fun orderByOnlyAcceptsWhitelistedFields() {
        val columns = mapOf("createTime" to "u.create_time")

        assertThat(PageQuery().orderBy("u.id", columns).sql).isEqualTo("u.id")
        assertThat(PageQuery(sortField = " ").orderBy("u.id", columns).sql).isEqualTo("u.id")
        assertThat(PageQuery(sortField = "createTime", sortOrder = "asc").orderBy("u.id", columns).sql)
            .isEqualTo("u.create_time ASC NULLS LAST, u.id")
        // 方向只会得到 ASC 或 DESC，传入其他内容不会进入 SQL
        assertThat(PageQuery(sortField = "createTime", sortOrder = "asc; DROP TABLE x").orderBy("u.id", columns).sql)
            .isEqualTo("u.create_time DESC NULLS LAST, u.id")
        assertThatThrownBy { PageQuery(sortField = "u.password").orderBy("u.id", columns) }
            .isInstanceOf(BusinessException::class.java)
            .hasMessage("不支持按 u.password 排序")
    }
}
