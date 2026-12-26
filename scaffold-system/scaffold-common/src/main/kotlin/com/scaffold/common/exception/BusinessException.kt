package com.scaffold.common.exception

/**
 * 业务异常：由全局异常处理统一转换为 HTTP 400 与 [code] 业务码。
 *
 * @property code 业务错误码，默认 400
 */
class BusinessException(val code: Int, message: String) : RuntimeException(message) {

    constructor(message: String) : this(400, message)
}
