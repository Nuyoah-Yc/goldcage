package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.RoleWriteRequest
import com.scaffold.system.service.SysRoleService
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
class SysRoleController(private val service: SysRoleService) {

    @GetMapping("/roles/export")
    @RequiresPermission("system:role:list")
    fun exportRoles(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): ResponseEntity<ByteArray> = excelAttachment("roles.xlsx", service.exportRoles(query, keyword, status))

    @GetMapping("/roles")
    @RequiresPermission("system:role:list")
    fun roles(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.roles(query, keyword, status))

    @GetMapping("/permissions/graph")
    @RequiresPermission("system:role:list")
    fun permissionGraph(): R<Map<String, Any?>> = R.success(service.permissionGraph())

    @GetMapping("/roles/{id}/menus")
    @RequiresPermission("system:role:list")
    fun roleMenus(@PathVariable id: Long): R<Map<String, Any?>> = R.success(service.roleMenus(id))

    @PostMapping("/roles")
    @RequiresPermission("system:role:add")
    @OperLog(module = "角色管理", action = "新增")
    @NoRepeatSubmit
    fun createRole(@RequestBody request: RoleWriteRequest): R<IdResponse> = R.success(service.createRole(request))

    @PutMapping("/roles/{id}")
    @RequiresPermission("system:role:edit")
    @OperLog(module = "角色管理", action = "修改")
    fun updateRole(@PathVariable id: Long, @RequestBody request: RoleWriteRequest): R<Unit> {
        service.updateRole(id, request)
        return R.ok()
    }

    @DeleteMapping("/roles/{id}")
    @RequiresPermission("system:role:remove")
    @OperLog(module = "角色管理", action = "删除")
    fun deleteRole(@PathVariable id: Long): R<Unit> {
        service.deleteRole(id)
        return R.ok()
    }
}
