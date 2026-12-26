package com.scaffold.system.service

import com.scaffold.framework.audit.OperationLogEntry
import com.scaffold.framework.audit.OperationLogRecorder
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

@Component
class JdbcOperationLogRecorder(private val jdbcTemplate: JdbcTemplate) : OperationLogRecorder {

    override fun record(entry: OperationLogEntry) {
        jdbcTemplate.update(
            """
            INSERT INTO sys_oper_log (module, action, request_method, request_url, request_params,
                oper_name, dept_name, ip, location, cost, result, error_msg)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            entry.module,
            entry.action,
            entry.requestMethod,
            entry.requestUrl,
            entry.requestParams,
            entry.operator,
            null,
            entry.ip,
            location(entry.ip),
            entry.cost,
            entry.result,
            entry.errorMessage,
        )
    }

    private fun location(ip: String?): String? {
        if (ip.isNullOrBlank()) {
            return null
        }
        return if (ip == "127.0.0.1" || ip == "0:0:0:0:0:0:0:1") "本机" else "内网"
    }
}
