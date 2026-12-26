package com.scaffold.framework.datascope

/** 按账号解析数据权限范围的扩展点，由业务模块提供实现。 */
fun interface DataScopeResolver {

    fun resolve(username: String?): DataScopeCriteria
}
