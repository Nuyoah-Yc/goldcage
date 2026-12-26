package com.scaffold.system.controller

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.service.MonitorStatsService
import com.scaffold.system.service.SysLogService
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@RestController
@RequestMapping("/api/monitor")
class MonitorController(
    private val service: SysLogService,
    private val statsService: MonitorStatsService,
) {

    /** 操作日志概览与趋势：range = 24h（按小时）/ 7d / 30d（按天） */
    @GetMapping("/oper-logs/stats")
    @RequiresPermission("monitor:operlog:list")
    fun operLogStats(@RequestParam(required = false, defaultValue = "24h") range: String): R<Map<String, Any?>> =
        R.success(statsService.operStats(range))

    /** 当日操作泳道：按模块分道聚合，date 缺省为数据库当天 */
    @GetMapping("/oper-logs/timeline")
    @RequiresPermission("monitor:operlog:list")
    fun operLogTimeline(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?,
    ): R<Map<String, Any?>> = R.success(statsService.operTimeline(date))

    /** 登录日志概览与趋势 */
    @GetMapping("/login-logs/stats")
    @RequiresPermission("monitor:loginlog:list")
    fun loginLogStats(@RequestParam(required = false, defaultValue = "24h") range: String): R<Map<String, Any?>> =
        R.success(statsService.loginStats(range))

    /** 登录热力（星期 × 小时）与失败聚合告警，days 取 7 或 30 */
    @GetMapping("/login-logs/heatmap")
    @RequiresPermission("monitor:loginlog:list")
    fun loginLogHeatmap(@RequestParam(required = false, defaultValue = "7") days: Int): R<Map<String, Any?>> =
        R.success(statsService.loginHeatmap(days))

    @GetMapping("/oper-logs")
    @RequiresPermission("monitor:operlog:list")
    fun operLogs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) result: Int?,
        range: DateRange,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.operLogs(query, keyword, result, range))

    @GetMapping("/oper-logs/export")
    @RequiresPermission("monitor:operlog:list")
    fun exportOperLogs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) result: Int?,
        range: DateRange,
    ): ResponseEntity<ByteArray> = excelAttachment("oper-logs.xlsx", service.exportOperLogs(query, keyword, result, range))

    @DeleteMapping("/oper-logs/{id}")
    @RequiresPermission("monitor:operlog:remove")
    @OperLog(module = "操作日志", action = "删除")
    fun deleteOperLog(@PathVariable id: Long): R<Unit> {
        service.deleteOperLog(id)
        return R.ok()
    }

    @DeleteMapping("/oper-logs")
    @RequiresPermission("monitor:operlog:remove")
    @OperLog(module = "操作日志", action = "清空")
    fun clearOperLogs(): R<Unit> {
        service.clearOperLogs()
        return R.ok()
    }

    @GetMapping("/login-logs")
    @RequiresPermission("monitor:loginlog:list")
    fun loginLogs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
        range: DateRange,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.loginLogs(query, keyword, status, range))

    @GetMapping("/login-logs/export")
    @RequiresPermission("monitor:loginlog:list")
    fun exportLoginLogs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
        range: DateRange,
    ): ResponseEntity<ByteArray> = excelAttachment("login-logs.xlsx", service.exportLoginLogs(query, keyword, status, range))

    @DeleteMapping("/login-logs/{id}")
    @RequiresPermission("monitor:loginlog:remove")
    @OperLog(module = "登录日志", action = "删除")
    fun deleteLoginLog(@PathVariable id: Long): R<Unit> {
        service.deleteLoginLog(id)
        return R.ok()
    }

    @DeleteMapping("/login-logs")
    @RequiresPermission("monitor:loginlog:remove")
    @OperLog(module = "登录日志", action = "清空")
    fun clearLoginLogs(): R<Unit> {
        service.clearLoginLogs()
        return R.ok()
    }
}
