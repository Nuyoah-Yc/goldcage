package com.scaffold.modules.alert.controller

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.modules.alert.domain.AlertSettingRequest
import com.scaffold.modules.alert.service.AlertService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

private const val MODULE = "故障告警"

@RestController
@RequestMapping("/api/alerts")
class AlertController(private val service: AlertService) {

    /** state：open 未恢复，resolved 已恢复，不传为全部。 */
    @GetMapping
    @RequiresPermission("alert:record:list")
    fun list(
        query: PageQuery,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) kind: String?,
        @RequestParam(required = false) keyword: String?,
        range: DateRange,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.list(query, state, kind, keyword, range))

    @GetMapping("/open")
    @RequiresPermission("alert:record:list")
    fun open(): R<Map<String, Any?>> = R.success(service.open())

    @GetMapping("/setting")
    @RequiresPermission("alert:setting:edit")
    fun setting(): R<Map<String, Any?>> = R.success(service.setting())

    @PutMapping("/setting")
    @RequiresPermission("alert:setting:edit")
    @OperLog(module = MODULE, action = "修改推送设置", maskFields = ["url"])
    fun update(@RequestBody request: AlertSettingRequest): R<Unit> {
        service.update(request)
        return R.ok()
    }

    @PostMapping("/setting/test")
    @RequiresPermission("alert:setting:edit")
    @OperLog(module = MODULE, action = "发送测试消息", maskFields = ["url"])
    @NoRepeatSubmit
    fun test(@RequestBody request: AlertSettingRequest): R<Unit> {
        service.test(request)
        return R.ok()
    }
}
