package com.scaffold.system.controller

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.vo.FileResponse
import com.scaffold.system.service.FileService
import org.springframework.core.io.Resource
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/** 统一文件接口：上传与下载登录即可使用，列表、导出和删除需要文件管理权限。 */
@RestController
@RequestMapping("/api/files")
class FileController(private val service: FileService) {

    @PostMapping
    @OperLog(module = "文件管理", action = "上传")
    fun upload(@RequestParam file: MultipartFile): R<FileResponse> = R.success(service.upload(file))

    /** 一律按附件返回，浏览器不会直接打开执行；图片预览由前端取回内容后显示 */
    @GetMapping("/{storageName}")
    fun download(@PathVariable storageName: String): ResponseEntity<Resource> {
        val file = service.open(storageName)
        return ResponseEntity.ok()
            .contentType(file.contentType)
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(file.name, Charsets.UTF_8).build().toString(),
            )
            .body(file.content)
    }

    @GetMapping
    @RequiresPermission("system:file:list")
    fun files(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        range: DateRange,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.files(query, keyword, range))

    @GetMapping("/export")
    @RequiresPermission("system:file:list")
    fun exportFiles(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        range: DateRange,
    ): ResponseEntity<ByteArray> = excelAttachment("files.xlsx", service.exportFiles(query, keyword, range))

    @DeleteMapping("/{id}")
    @RequiresPermission("system:file:remove")
    @OperLog(module = "文件管理", action = "删除")
    fun deleteFile(@PathVariable id: Long): R<Unit> {
        service.delete(id)
        return R.ok()
    }
}
