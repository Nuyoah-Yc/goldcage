package com.scaffold.framework.audit

import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import org.springframework.web.multipart.MultipartFile

/** 接口参数中可以序列化的部分，供操作日志和防重复提交使用：去掉请求 / 响应对象，上传文件只留文件名和大小。 */
internal fun readableArgs(args: Array<Any?>): List<Any?> =
    args.filterNot { it is ServletRequest || it is ServletResponse }.map(::readableArg)

private fun readableArg(arg: Any?): Any? = when (arg) {
    is MultipartFile -> mapOf("fileName" to arg.originalFilename, "size" to arg.size)
    is Array<*> -> arg.map(::readableArg)
    is Collection<*> -> arg.map(::readableArg)
    else -> arg
}
