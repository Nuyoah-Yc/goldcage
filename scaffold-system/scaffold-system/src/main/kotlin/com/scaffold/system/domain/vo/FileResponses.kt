package com.scaffold.system.domain.vo

/**
 * 已上传的文件；业务表保存 [url] 即可，显示与下载都用它。
 *
 * @property id 文件 ID
 * @property name 原始文件名
 * @property url 访问地址，需要登录后访问
 * @property contentType 文件类型，由扩展名决定
 * @property size 文件大小（字节）
 */
data class FileResponse(val id: Long, val name: String, val url: String, val contentType: String, val size: Long)
