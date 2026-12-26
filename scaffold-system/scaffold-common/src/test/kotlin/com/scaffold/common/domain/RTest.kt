package com.scaffold.common.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RTest {

    @Test
    fun successBuildsUnifiedResponseShape() {
        val response = R.success("ok")

        assertThat(response.code).isEqualTo(200)
        assertThat(response.message).isEqualTo("操作成功")
        assertThat(response.data).isEqualTo("ok")
    }

    @Test
    fun okAndErrorCarryNoData() {
        assertThat(R.ok().data).isNull()
        assertThat(R.ok().code).isEqualTo(R.SUCCESS_CODE)

        val error = R.error<Unit>(403, "没有访问权限")
        assertThat(error.code).isEqualTo(403)
        assertThat(error.message).isEqualTo("没有访问权限")
        assertThat(error.data).isNull()
    }
}
