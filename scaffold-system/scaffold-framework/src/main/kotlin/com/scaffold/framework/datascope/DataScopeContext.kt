package com.scaffold.framework.datascope

/** 当前线程的数据权限范围；未经 [DataScope] 切面设置时视为全部数据。 */
object DataScopeContext {

    private val HOLDER = ThreadLocal<DataScopeCriteria>()

    @JvmStatic
    fun set(criteria: DataScopeCriteria?) {
        HOLDER.set(criteria ?: DataScopeCriteria.selfOnly(null))
    }

    @JvmStatic
    fun current(): DataScopeCriteria = HOLDER.get() ?: DataScopeCriteria.all()

    @JvmStatic
    fun clear() {
        HOLDER.remove()
    }
}
