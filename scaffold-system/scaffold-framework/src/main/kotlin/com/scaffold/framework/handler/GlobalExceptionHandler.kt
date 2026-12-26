package com.scaffold.framework.handler

import com.scaffold.common.domain.R
import com.scaffold.common.exception.BusinessException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.context.request.async.AsyncRequestNotUsableException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler(
    @Value("\${spring.servlet.multipart.max-file-size:1MB}") private val maxFileSize: String,
) {

    @ExceptionHandler(BusinessException::class)
    fun handleBusinessException(ex: BusinessException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, ex.code, ex.message)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(ex: MethodArgumentNotValidException): ResponseEntity<R<Unit>> {
        val message = ex.bindingResult.fieldErrors.firstOrNull()
            ?.let { if (it.isBindingFailure) "参数格式错误: ${it.field}" else "${it.field} ${it.defaultMessage}" }
            ?: "请求参数校验失败"
        return error(HttpStatus.BAD_REQUEST, 400, message)
    }

    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDeniedException(ex: AccessDeniedException): ResponseEntity<R<Unit>> =
        error(HttpStatus.FORBIDDEN, 403, "没有访问权限")

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, "请求体格式错误")

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun handleTypeMismatch(ex: MethodArgumentTypeMismatchException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, "参数类型错误: ${ex.name}")

    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun handleMissingParameter(ex: MissingServletRequestParameterException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, "缺少参数: ${ex.parameterName}")

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleUploadTooLarge(ex: MaxUploadSizeExceededException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, "文件超过大小上限 $maxFileSize")

    /** 未按表单上传方式提交，或表单中没有文件。 */
    @ExceptionHandler(MultipartException::class, MissingServletRequestPartException::class)
    fun handleMissingFile(ex: Exception): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, "请选择要上传的文件")

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgument(ex: IllegalArgumentException): ResponseEntity<R<Unit>> =
        error(HttpStatus.BAD_REQUEST, 400, ex.message)

    /** 并发写入绕过服务层的重复检查时，由数据库唯一约束兜底。 */
    @ExceptionHandler(DuplicateKeyException::class)
    fun handleDuplicateKey(ex: DuplicateKeyException): ResponseEntity<R<Unit>> {
        log.warn("唯一约束冲突: {}", ex.message)
        return error(HttpStatus.BAD_REQUEST, 400, "数据已存在，请检查账号或编码是否重复")
    }

    /** 超出字段长度、缺少必填列、引用不存在的数据等由数据库拒绝的写入。 */
    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleDataIntegrity(ex: DataIntegrityViolationException): ResponseEntity<R<Unit>> {
        log.warn("数据不符合数据库约束: {}", ex.message)
        return error(HttpStatus.BAD_REQUEST, 400, "数据不符合要求，请检查内容是否过长或缺失")
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotSupported(ex: HttpRequestMethodNotSupportedException): ResponseEntity<R<Unit>> =
        error(HttpStatus.METHOD_NOT_ALLOWED, 405, "不支持的请求方法: ${ex.method}")

    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNoResource(ex: NoResourceFoundException): ResponseEntity<R<Unit>> =
        error(HttpStatus.NOT_FOUND, 404, "资源不存在")

    /** 推送或下载过程中浏览器已断开，连接不可用，不需要也无法再返回内容。 */
    @ExceptionHandler(AsyncRequestNotUsableException::class)
    fun handleDisconnected() = Unit

    @ExceptionHandler(Exception::class)
    fun handleUncaught(ex: Exception): ResponseEntity<R<Unit>> {
        log.error("未处理异常", ex)
        return error(HttpStatus.INTERNAL_SERVER_ERROR, 500, "系统内部错误")
    }

    private fun error(status: HttpStatus, code: Int, message: String?): ResponseEntity<R<Unit>> =
        ResponseEntity.status(status).body(R.error(code, message))

    companion object {
        private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)
    }
}
