package com.scaffold.framework.param

/** 读取「参数管理」中的参数（sys_config），键名不区分大小写；由系统模块提供实现，业务模块直接注入本接口。 */
fun interface ParamReader {

    /** 参数值；参数不存在或值为空白时为 null。 */
    fun text(key: String): String?

    /** 整数参数；参数不存在或不是整数时取默认值。 */
    fun int(key: String, defaultValue: Int): Int = text(key)?.toIntOrNull() ?: defaultValue

    /** 开关参数；参数不存在或不是 true / false 时取默认值。 */
    fun boolean(key: String, defaultValue: Boolean): Boolean =
        text(key)?.lowercase()?.toBooleanStrictOrNull() ?: defaultValue
}

/** 业务模块可校验自己使用的参数。value 为 null 表示删除。 */
fun interface ParamValidator {
    fun validate(key: String, value: String?)
}
