package com.scaffold.common.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PageResultTest {

    @Test
    fun createsFrontendPaginationShape() {
        val result = PageResult.of(listOf("admin"), 56L, 1, 10)

        assertThat(result.rows).containsExactly("admin")
        assertThat(result.total).isEqualTo(56L)
        assertThat(result.pageNum).isEqualTo(1)
        assertThat(result.pageSize).isEqualTo(10)
    }
}
