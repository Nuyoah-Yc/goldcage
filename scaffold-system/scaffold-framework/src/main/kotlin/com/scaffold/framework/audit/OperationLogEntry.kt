package com.scaffold.framework.audit

/**
 * 一条待写入的操作日志。
 *
 * @property module 业务模块
 * @property action 操作类型
 * @property requestMethod HTTP 方法
 * @property requestUrl 请求路径
 * @property requestParams 脱敏后的请求参数 JSON
 * @property operator 操作人账号
 * @property ip 客户端 IP
 * @property cost 耗时（毫秒）
 * @property result 结果：1 成功，0 失败
 * @property errorMessage 失败时的异常信息
 */
data class OperationLogEntry(
    val module: String,
    val action: String,
    val requestMethod: String?,
    val requestUrl: String?,
    val requestParams: String?,
    val operator: String?,
    val ip: String?,
    val cost: Long,
    val result: Int,
    val errorMessage: String?,
)
