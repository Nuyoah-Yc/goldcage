package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.ConfigWriteRequest
import com.scaffold.system.service.SysConfigService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/system")
class SysConfigController(private val service: SysConfigService) {

    @GetMapping("/configs/export")
    @RequiresPermission("system:config:list")
    fun exportConfigs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
    ): ResponseEntity<ByteArray> = excelAttachment("configs.xlsx", service.exportConfigs(query, keyword))

    @GetMapping("/configs")
    @RequiresPermission("system:config:list")
    fun configs(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.configs(query, keyword))

    @PostMapping("/configs")
    @RequiresPermission("system:config:add")
    @OperLog(module = "参数配置", action = "新增", maskFields = ["value"])
    @NoRepeatSubmit
    fun createConfig(@RequestBody request: ConfigWriteRequest): R<IdResponse> = R.success(service.createConfig(request))

    @PutMapping("/configs/{id}")
    @RequiresPermission("system:config:edit")
    @OperLog(module = "参数配置", action = "修改", maskFields = ["value"])
    fun updateConfig(@PathVariable id: Long, @RequestBody request: ConfigWriteRequest): R<Unit> {
        service.updateConfig(id, request)
        return R.ok()
    }

    @DeleteMapping("/configs/{id}")
    @RequiresPermission("system:config:remove")
    @OperLog(module = "参数配置", action = "删除")
    fun deleteConfig(@PathVariable id: Long): R<Unit> {
        service.deleteConfig(id)
        return R.ok()
    }
}
