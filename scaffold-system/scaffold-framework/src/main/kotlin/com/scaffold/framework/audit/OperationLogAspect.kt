package com.scaffold.framework.audit

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.scaffold.framework.security.currentUsernameOrNull
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Aspect
@Component
class OperationLogAspect(
    private val recorder: OperationLogRecorder,
    private val objectMapper: ObjectMapper,
) {

    @Around("@annotation(operLog)")
    fun record(joinPoint: ProceedingJoinPoint, operLog: OperLog): Any? {
        val start = System.currentTimeMillis()
        val result = try {
            joinPoint.proceed()
        } catch (error: Throwable) {
            recordQuietly(joinPoint, operLog, start, 0, error)
            throw error
        }
        recordQuietly(joinPoint, operLog, start, 1, null)
        return result
    }

    /** 日志写入失败只记录错误，不影响业务结果。 */
    private fun recordQuietly(joinPoint: ProceedingJoinPoint, operLog: OperLog, start: Long, result: Int, error: Throwable?) {
        try {
            recordEntry(joinPoint, operLog, start, result, error)
        } catch (ex: Exception) {
            log.error("操作日志写入失败：{} {}", operLog.module, operLog.action, ex)
        }
    }

    private fun recordEntry(joinPoint: ProceedingJoinPoint, operLog: OperLog, start: Long, result: Int, error: Throwable?) {
        val request = currentRequest()
        recorder.record(
            OperationLogEntry(
                module = operLog.module,
                action = operLog.action,
                requestMethod = request?.method,
                requestUrl = request?.requestURI,
                requestParams = truncate(params(joinPoint.args, operLog.maskFields), MAX_PARAMS_LENGTH),
                operator = currentUsernameOrNull(),
                ip = request?.let { ClientInfo.ipOf(it) },
                cost = System.currentTimeMillis() - start,
                result = result,
                errorMessage = truncate(error?.message, MAX_ERROR_LENGTH),
            )
        )
    }

    private fun params(args: Array<Any?>, maskFields: Array<String>): String = try {
        val root: JsonNode = objectMapper.valueToTree(readableArgs(args))
        maskSensitiveFields(root, maskFields)
        objectMapper.writeValueAsString(root)
    } catch (error: JsonProcessingException) {
        "[]"
    }

    private fun maskSensitiveFields(node: JsonNode?, maskFields: Array<String>) {
        when (node) {
            is ObjectNode -> node.fieldNames().forEachRemaining { field ->
                val child = node.get(field)
                if (field in maskFields || isSensitive(field)) {
                    node.put(field, "******")
                } else {
                    maskSensitiveFields(child, maskFields)
                }
            }

            is ArrayNode -> node.forEach { maskSensitiveFields(it, maskFields) }
        }
    }

    private fun isSensitive(field: String): Boolean {
        val lower = field.lowercase()
        return SENSITIVE_KEYWORDS.any { lower.contains(it) }
    }

    private fun truncate(value: String?, maxLength: Int): String? =
        if (value == null || value.length <= maxLength) value else value.substring(0, maxLength)

    companion object {
        private const val MAX_PARAMS_LENGTH = 4_000
        private const val MAX_ERROR_LENGTH = 4_000
        private val SENSITIVE_KEYWORDS = listOf("password", "token", "secret", "authorization")
        private val log = LoggerFactory.getLogger(OperationLogAspect::class.java)
    }
}
