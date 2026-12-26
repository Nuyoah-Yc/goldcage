package com.scaffold.system.service

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.excelOf
import com.scaffold.system.mapper.SysLogMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 操作日志与登录日志的查询、导出和清理。 */
@Service
class SysLogService(private val mapper: SysLogMapper) {

    fun operLogs(query: PageQuery, keyword: String?, result: Int?, range: DateRange): PageResult<Map<String, Any?>> {
        val total = mapper.countOperLogs(keyword, result, range)
        val rows = mapper.selectOperLogs(keyword, result, range, query.orderBy(OPER_LOG_ORDER, OPER_LOG_SORTS), query.offset(), query.normalizedPageSize())
        return PageResult.of(rows, total, query)
    }

    fun exportOperLogs(query: PageQuery, keyword: String?, result: Int?, range: DateRange): ByteArray = exportOf(
        mapper.countOperLogs(keyword, result, range),
        "操作日志",
        listOf("模块", "类型", "请求方式", "请求地址", "请求参数", "操作人", "部门", "IP", "地点", "耗时", "结果", "操作时间", "异常信息"),
        mapper.selectOperLogs(keyword, result, range, query.orderBy(OPER_LOG_ORDER, OPER_LOG_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(
                row["module"],
                row["action"],
                row["method"],
                row["url"],
                row["params"],
                row["operName"],
                row["dept"],
                row["ip"],
                row["location"],
                row["cost"],
                resultText(row["result"]),
                row["operTime"],
                row["errorMsg"],
            )
        },
    )

    @Transactional
    fun deleteOperLog(id: Long) {
        if (mapper.deleteOperLog(id) == 0) {
            throw BusinessException("操作日志不存在")
        }
    }

    @Transactional
    fun clearOperLogs() {
        mapper.clearOperLogs()
    }

    fun loginLogs(query: PageQuery, keyword: String?, status: Int?, range: DateRange): PageResult<Map<String, Any?>> {
        val total = mapper.countLoginLogs(keyword, status, range)
        val rows = mapper.selectLoginLogs(keyword, status, range, query.orderBy(LOGIN_LOG_ORDER, LOGIN_LOG_SORTS), query.offset(), query.normalizedPageSize())
        return PageResult.of(rows, total, query)
    }

    fun exportLoginLogs(query: PageQuery, keyword: String?, status: Int?, range: DateRange): ByteArray = exportOf(
        mapper.countLoginLogs(keyword, status, range),
        "登录日志",
        listOf("登录账号", "IP", "地点", "浏览器", "系统", "状态", "描述", "登录时间"),
        mapper.selectLoginLogs(keyword, status, range, query.orderBy(LOGIN_LOG_ORDER, LOGIN_LOG_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(
                row["username"],
                row["ip"],
                row["location"],
                row["browser"],
                row["os"],
                resultText(row["status"]),
                row["msg"],
                row["loginTime"],
            )
        },
    )

    @Transactional
    fun deleteLoginLog(id: Long) {
        if (mapper.deleteLoginLog(id) == 0) {
            throw BusinessException("登录日志不存在")
        }
    }

    @Transactional
    fun clearLoginLogs() {
        mapper.clearLoginLogs()
    }

    /** 日志常在导出留档后清空，悄悄少导出一部分会造成永久丢失，超过上限时直接说明。 */
    private fun exportOf(total: Long, sheetName: String, headers: List<String>, rows: List<List<Any?>>): ByteArray {
        if (total > EXPORT_LIMIT) throw BusinessException("符合条件的日志有 $total 条，单次最多导出 $EXPORT_LIMIT 条，请按时间分批导出")
        return excelOf(sheetName, headers, rows)
    }

    companion object {
        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        private const val OPER_LOG_ORDER = "l.oper_time DESC, l.id DESC"
        private val OPER_LOG_SORTS = mapOf(
            "module" to "l.module", "operName" to "l.oper_name", "cost" to "l.cost",
            "result" to "l.result", "operTime" to "l.oper_time",
        )
        private const val LOGIN_LOG_ORDER = "l.login_time DESC, l.id DESC"
        private val LOGIN_LOG_SORTS = mapOf(
            "username" to "l.username", "ip" to "l.ip", "status" to "l.status", "loginTime" to "l.login_time",
        )
    }
}
