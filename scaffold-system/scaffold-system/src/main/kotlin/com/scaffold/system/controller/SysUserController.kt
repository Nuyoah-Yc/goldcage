package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.ImportResult
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.UserPasswordResetRequest
import com.scaffold.system.domain.dto.UserStatusRequest
import com.scaffold.system.domain.dto.UserWriteRequest
import com.scaffold.system.service.SysUserService
import com.scaffold.system.service.UserImportService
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
import org.springframework.web.multipart.MultipartFile

@RestController
@RequestMapping("/api/system")
class SysUserController(
    private val service: SysUserService,
    private val importService: UserImportService,
) {

    @GetMapping("/users")
    @RequiresPermission("system:user:list")
    fun users(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
        @RequestParam(required = false) deptId: Long?,
        @RequestParam(required = false) postId: Long?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.users(query, keyword, status, deptId, postId))

    @GetMapping("/users/import-template")
    @RequiresPermission("system:user:import")
    fun userImportTemplate(): ResponseEntity<ByteArray> = excelAttachment("user-import-template.xlsx", importService.template())

    /** 导入新用户，密码统一为初始密码；任意一行有误时整批不写入，返回每行的错误原因 */
    @PostMapping("/users/import")
    @RequiresPermission("system:user:import")
    @OperLog(module = "用户管理", action = "导入")
    @NoRepeatSubmit
    fun importUsers(@RequestParam file: MultipartFile): R<ImportResult> = R.success(importService.importUsers(file.bytes))

    @GetMapping("/users/options")
    @RequiresPermission("system:user:list")
    fun userOptions(): R<Map<String, Any?>> = R.success(service.userOptions())

    @GetMapping("/users/export")
    @RequiresPermission("system:user:list")
    fun exportUsers(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
        @RequestParam(required = false) deptId: Long?,
        @RequestParam(required = false) postId: Long?,
    ): ResponseEntity<ByteArray> = excelAttachment("users.xlsx", service.exportUsers(query, keyword, status, deptId, postId))

    @PostMapping("/users")
    @RequiresPermission("system:user:add")
    @OperLog(module = "用户管理", action = "新增")
    @NoRepeatSubmit
    fun createUser(@RequestBody request: UserWriteRequest): R<IdResponse> = R.success(service.createUser(request))

    @PutMapping("/users/{id}")
    @RequiresPermission("system:user:edit")
    @OperLog(module = "用户管理", action = "修改")
    fun updateUser(@PathVariable id: Long, @RequestBody request: UserWriteRequest): R<Unit> {
        service.updateUser(id, request)
        return R.ok()
    }

    @PutMapping("/users/{id}/status")
    @RequiresPermission("system:user:edit")
    @OperLog(module = "用户管理", action = "状态变更")
    fun updateUserStatus(@PathVariable id: Long, @RequestBody request: UserStatusRequest): R<Unit> {
        service.updateUserStatus(id, request)
        return R.ok()
    }

    @PutMapping("/users/{id}/password")
    @RequiresPermission("system:user:resetPwd")
    @OperLog(module = "用户管理", action = "重置密码")
    fun resetUserPassword(@PathVariable id: Long, @RequestBody request: UserPasswordResetRequest): R<Unit> {
        service.resetUserPassword(id, request)
        return R.ok()
    }

    @DeleteMapping("/users/{id}")
    @RequiresPermission("system:user:remove")
    @OperLog(module = "用户管理", action = "删除")
    fun deleteUser(@PathVariable id: Long): R<Unit> {
        service.deleteUser(id)
        return R.ok()
    }
}
