package com.scaffold.common.util

/*
 * Mapper 返回的 Map 行的通用处理：数值与布尔转换、取列、ID 列表展开、组装树。
 */

/** 数值列转 Long；null 保持 null。 */
fun numberAsLongOrNull(value: Any?): Long? = when (value) {
    null -> null
    is Number -> value.toLong()
    else -> value.toString().toLong()
}

/** 数值列转 Long；null 视为 0。 */
fun numberAsLong(value: Any?): Long = numberAsLongOrNull(value) ?: 0L

/** 把 0 / 1 列转成布尔值，返回新行。 */
fun booleanRow(row: Map<String, Any?>, vararg keys: String): MutableMap<String, Any?> =
    LinkedHashMap(row).apply { keys.forEach { put(it, numberAsLong(get(it)) == 1L) } }

fun booleanRows(rows: List<Map<String, Any?>>, vararg keys: String): List<Map<String, Any?>> =
    rows.map { booleanRow(it, *keys) }

/** 按给定顺序只保留指定列。 */
fun Map<String, Any?>.pick(vararg keys: String): Map<String, Any?> =
    keys.associateWithTo(LinkedHashMap()) { this[it] }

/** 把 SQL 聚合出的 `xxxText`（逗号分隔的 ID，可为 null）换成 `xxx` ID 列表。 */
fun MutableMap<String, Any?>.expandIds(vararg keys: String): Map<String, Any?> = apply {
    for (key in keys) {
        val text = remove("${key}Text")?.toString().orEmpty()
        put(key, text.split(",").filter { it.isNotBlank() }.map { it.toLong() })
    }
}

/** 按 id / parentId 组装树，节点为原行的副本并追加 children；找不到上级的节点作为根。 */
fun treeOf(rows: List<Map<String, Any?>>): List<Map<String, Any?>> {
    val children = HashMap<Long, MutableList<Map<String, Any?>>>()
    val byId = LinkedHashMap<Long, Map<String, Any?>>()
    for (row in rows) {
        val id = numberAsLong(row["id"])
        val nodeChildren = mutableListOf<Map<String, Any?>>()
        children[id] = nodeChildren
        byId[id] = LinkedHashMap(row).apply { put("children", nodeChildren) }
    }
    val roots = mutableListOf<Map<String, Any?>>()
    for (node in byId.values) {
        val parentChildren = children[numberAsLong(node["parentId"])]
        if (parentChildren == null) roots += node else parentChildren += node
    }
    return roots
}
