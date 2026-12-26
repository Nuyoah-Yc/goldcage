package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.DeptWriteRequest
import com.scaffold.system.service.SysDeptService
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
class SysDeptController(private val service: SysDeptService) {

    @GetMapping("/depts/export")
    @RequiresPermission("system:dept:list")
    fun exportDepts(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): ResponseEntity<ByteArray> = excelAttachment("depts.xlsx", service.exportDepts(keyword, status))

    @GetMapping("/depts/tree")
    @RequiresPermission("system:dept:list")
    fun depts(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): R<List<Map<String, Any?>>> = R.success(service.depts(keyword, status))

    @PostMapping("/depts")
    @RequiresPermission("system:dept:add")
    @OperLog(module = "部门管理", action = "新增")
    @NoRepeatSubmit
    fun createDept(@RequestBody request: DeptWriteRequest): R<IdResponse> = R.success(service.createDept(request))

    @PutMapping("/depts/{id}")
    @RequiresPermission("system:dept:edit")
    @OperLog(module = "部门管理", action = "修改")
    fun updateDept(@PathVariable id: Long, @RequestBody request: DeptWriteRequest): R<Unit> {
        service.updateDept(id, request)
        return R.ok()
    }

    @DeleteMapping("/depts/{id}")
    @RequiresPermission("system:dept:remove")
    @OperLog(module = "部门管理", action = "删除")
    fun deleteDept(@PathVariable id: Long): R<Unit> {
        service.deleteDept(id)
        return R.ok()
    }
}
