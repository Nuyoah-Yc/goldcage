package com.scaffold.common.domain

import org.slf4j.MDC

/**
 * Unified API response model.
 *
 * @property code 响应状态码
 * @property message 响应提示信息
 * @property data 响应业务数据
 * @property traceId 请求追踪 ID，用于日志排查
 */
data class R<T>(
    val code: Int?,
    val message: String?,
    val data: T?,
    val traceId: String?,
) {

    companion object {
        const val SUCCESS_CODE = 200
        const val SUCCESS_MESSAGE = "操作成功"

        @JvmStatic
        fun <T> success(data: T?): R<T> = R(SUCCESS_CODE, SUCCESS_MESSAGE, data, MDC.get("traceId"))

        /** 无业务数据的成功响应，data 为 null。 */
        @JvmStatic
        fun ok(): R<Unit> = success(null)

        @JvmStatic
        fun <T> error(code: Int, message: String?): R<T> = R(code, message, null, MDC.get("traceId"))
    }
}
