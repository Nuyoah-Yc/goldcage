package com.scaffold.framework.audit

/**
 * 操作日志注解：标注在写接口上，由 [OperationLogAspect] 记录到操作日志。
 *
 * @property module 业务模块名称
 * @property action 操作类型
 * @property maskFields 额外打码的请求字段名；密码、令牌类字段已默认打码，无需列出
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class OperLog(val module: String, val action: String, val maskFields: Array<String> = [])
