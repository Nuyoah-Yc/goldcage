package com.scaffold.common.util

import com.scaffold.common.exception.BusinessException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TextsTest {

    @Test
    fun blankTextCountsAsMissing() {
        assertThat(trimToNull("  \t ")).isNull()
        assertThat(trimToNull(" a b ")).isEqualTo("a b")
        assertThat(defaultString(" ", "默认")).isEqualTo("默认")
        assertThat(requireText(" 名称 ", "不能为空")).isEqualTo("名称")
        assertThatThrownBy { requireText(" ", "名称不能为空") }.isInstanceOf(BusinessException::class.java).hasMessage("名称不能为空")
    }
}
