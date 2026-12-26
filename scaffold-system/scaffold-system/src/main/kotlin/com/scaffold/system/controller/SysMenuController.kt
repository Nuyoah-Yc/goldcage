package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.MenuWriteRequest
import com.scaffold.system.service.SysMenuService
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
class SysMenuController(private val service: SysMenuService) {

    @GetMapping("/menus/export")
    @RequiresPermission("system:menu:list")
    fun exportMenus(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): ResponseEntity<ByteArray> = excelAttachment("menus.xlsx", service.exportMenus(keyword, status))

    @GetMapping("/menus/tree")
    @RequiresPermission("system:menu:list")
    fun menus(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): R<List<Map<String, Any?>>> = R.success(service.menus(keyword, status))

    @PostMapping("/menus")
    @RequiresPermission("system:menu:add")
    @OperLog(module = "菜单管理", action = "新增")
    @NoRepeatSubmit
    fun createMenu(@RequestBody request: MenuWriteRequest): R<IdResponse> = R.success(service.createMenu(request))

    @PutMapping("/menus/{id}")
    @RequiresPermission("system:menu:edit")
    @OperLog(module = "菜单管理", action = "修改")
    fun updateMenu(@PathVariable id: Long, @RequestBody request: MenuWriteRequest): R<Unit> {
        service.updateMenu(id, request)
        return R.ok()
    }

    @DeleteMapping("/menus/{id}")
    @RequiresPermission("system:menu:remove")
    @OperLog(module = "菜单管理", action = "删除")
    fun deleteMenu(@PathVariable id: Long): R<Unit> {
        service.deleteMenu(id)
        return R.ok()
    }
}
