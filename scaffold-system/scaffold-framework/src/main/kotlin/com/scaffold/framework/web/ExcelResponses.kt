package com.scaffold.framework.web

import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

private val XLSX = MediaType("application", "vnd.openxmlformats-officedocument.spreadsheetml.sheet")

/** 导出接口统一的 xlsx 附件响应。 */
fun excelAttachment(filename: String, content: ByteArray): ResponseEntity<ByteArray> =
    ResponseEntity.ok()
        .contentType(XLSX)
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
        .body(content)
