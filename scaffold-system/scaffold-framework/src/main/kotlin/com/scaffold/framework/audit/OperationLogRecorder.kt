package com.scaffold.framework.audit

/** 操作日志持久化扩展点，由业务模块提供实现。 */
fun interface OperationLogRecorder {

    fun record(entry: OperationLogEntry)
}
