package com.scaffold.framework.file

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 文件上传配置（scaffold.file）。大小上限由 spring.servlet.multipart.max-file-size 控制。
 *
 * @property dir 本地存储目录，相对路径以后端启动目录为准
 * @property extensions 允许上传的扩展名（小写）；不要加入 html、svg 等浏览器会执行脚本的类型
 */
@ConfigurationProperties("scaffold.file")
data class FileProperties(
    val dir: String = "./uploads",
    val extensions: Set<String> = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "zip",
    ),
)
