package com.scaffold.system.service

/*
 * 系统管理各导出表共用的状态文字，以及布尔值到 0 / 1 列的转换。
 */

internal fun statusText(value: Any?): String = if (isOne(value)) "正常" else "停用"

internal fun resultText(value: Any?): String = if (isOne(value)) "成功" else "失败"

internal fun boolAsInt(value: Boolean?): Int = if (value == true) 1 else 0

private fun isOne(value: Any?): Boolean = if (value is Number) value.toInt() == 1 else value.toString() == "1"
