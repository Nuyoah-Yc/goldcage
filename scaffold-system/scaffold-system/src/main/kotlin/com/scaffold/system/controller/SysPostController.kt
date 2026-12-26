package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.PostWriteRequest
import com.scaffold.system.service.SysPostService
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
class SysPostController(private val service: SysPostService) {

    @GetMapping("/posts/export")
    @RequiresPermission("system:post:list")
    fun exportPosts(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): ResponseEntity<ByteArray> = excelAttachment("posts.xlsx", service.exportPosts(query, keyword, status))

    @GetMapping("/posts")
    @RequiresPermission("system:post:list")
    fun posts(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.posts(query, keyword, status))

    @PostMapping("/posts")
    @RequiresPermission("system:post:add")
    @OperLog(module = "岗位管理", action = "新增")
    @NoRepeatSubmit
    fun createPost(@RequestBody request: PostWriteRequest): R<IdResponse> = R.success(service.createPost(request))

    @PutMapping("/posts/{id}")
    @RequiresPermission("system:post:edit")
    @OperLog(module = "岗位管理", action = "修改")
    fun updatePost(@PathVariable id: Long, @RequestBody request: PostWriteRequest): R<Unit> {
        service.updatePost(id, request)
        return R.ok()
    }

    @DeleteMapping("/posts/{id}")
    @RequiresPermission("system:post:remove")
    @OperLog(module = "岗位管理", action = "删除")
    fun deletePost(@PathVariable id: Long): R<Unit> {
        service.deletePost(id)
        return R.ok()
    }
}
