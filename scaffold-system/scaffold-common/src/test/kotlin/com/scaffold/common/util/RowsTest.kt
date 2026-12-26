package com.scaffold.common.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RowsTest {

    @Test
    fun treeOfNestsChildrenAndKeepsOrphansAsRoots() {
        val rows = listOf(
            mapOf("id" to 1L, "parentId" to 0L),
            mapOf("id" to 2, "parentId" to 1),
            mapOf("id" to 3L, "parentId" to 2L),
            mapOf("id" to 4L, "parentId" to 99L),
        )

        val tree = treeOf(rows)

        assertThat(tree.map { it["id"] }).containsExactly(1L, 4L)
        assertThat(childrenOf(tree[0]).map { it["id"] }).containsExactly(2)
        assertThat(childrenOf(childrenOf(tree[0])[0]).map { it["id"] }).containsExactly(3L)
        assertThat(rows[0]).doesNotContainKey("children")
    }

    @Test
    fun rowHelpersConvertNumbersBooleansAndIds() {
        assertThat(numberAsLong(null)).isZero()
        assertThat(numberAsLongOrNull(null)).isNull()
        assertThat(numberAsLongOrNull("12")).isEqualTo(12L)
        assertThat(booleanRow(mapOf("a" to 1, "b" to 0.toShort(), "c" to null), "a", "b", "c"))
            .isEqualTo(mapOf("a" to true, "b" to false, "c" to false))
        assertThat(mapOf("a" to 1, "b" to 2).pick("b", "x")).isEqualTo(mapOf("b" to 2, "x" to null))
        assertThat(linkedMapOf<String, Any?>("roleIdsText" to "3,5", "postIdsText" to null).expandIds("roleIds", "postIds"))
            .isEqualTo(mapOf("roleIds" to listOf(3L, 5L), "postIds" to emptyList<Long>()))
    }

    @Suppress("UNCHECKED_CAST")
    private fun childrenOf(node: Map<String, Any?>) = node["children"] as List<Map<String, Any?>>
}
