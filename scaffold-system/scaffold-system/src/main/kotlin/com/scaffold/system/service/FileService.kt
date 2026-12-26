package com.scaffold.system.service

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.framework.file.FileProperties
import com.scaffold.framework.file.FileStorage
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.vo.FileResponse
import com.scaffold.system.mapper.FileMapper
import org.springframework.core.io.Resource
import org.springframework.http.MediaType
import org.springframework.http.MediaTypeFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

/**
 * 待下载的文件。
 *
 * @property name 原始文件名
 */
class StoredFile(val name: String, val contentType: MediaType, val content: Resource)

/** 统一文件上传：内容交给 [FileStorage]，文件信息记在 sys_file。 */
@Service
class FileService(
    private val mapper: FileMapper,
    private val storage: FileStorage,
    private val properties: FileProperties,
) {

    @Transactional
    fun upload(file: MultipartFile): FileResponse {
        val name = cleanName(file.originalFilename)
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in properties.extensions) {
            throw BusinessException("不支持上传该类型的文件，可上传：${properties.extensions.joinToString("、")}")
        }
        if (file.isEmpty) {
            throw BusinessException("文件内容为空")
        }
        // 存储名称是随机的，既避免重名，也让地址无法被猜到
        val storageName = "${UUID.randomUUID().toString().replace("-", "")}.$extension"
        val contentType = mediaTypeOf(storageName).toString()
        val url = "$URL_PREFIX$storageName"
        val row = linkedMapOf<String, Any?>(
            "name" to name, "storageName" to storageName, "url" to url, "contentType" to contentType, "size" to file.size,
        )
        mapper.insertFile(row, currentUsername())
        // 先写记录再存内容：存储失败时记录随事务回滚
        file.inputStream.use { storage.save(storageName, it) }
        return FileResponse(numberAsLong(row["id"]), name, url, contentType, file.size)
    }

    fun open(storageName: String): StoredFile {
        val name = mapper.selectOriginalName(storageName)
        val content = name?.let { storage.open(storageName) } ?: throw BusinessException("文件不存在或已删除")
        return StoredFile(name, mediaTypeOf(storageName), content)
    }

    @Transactional
    fun delete(id: Long) {
        val storageName = mapper.selectStorageName(id) ?: throw BusinessException("文件不存在或已删除")
        mapper.deleteFile(id)
        storage.delete(storageName)
    }

    fun files(query: PageQuery, keyword: String?, range: DateRange): PageResult<Map<String, Any?>> {
        val total = mapper.countFiles(keyword, range)
        val rows = mapper.selectFiles(keyword, range, query.orderBy(FILE_ORDER, FILE_SORTS), query.offset(), query.normalizedPageSize())
        return PageResult.of(rows, total, query)
    }

    fun exportFiles(query: PageQuery, keyword: String?, range: DateRange): ByteArray = excelOf(
        "文件",
        listOf("文件名", "类型", "大小（字节）", "上传人", "上传时间", "访问地址"),
        mapper.selectFiles(keyword, range, query.orderBy(FILE_ORDER, FILE_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(row["name"], row["contentType"], row["size"], row["createBy"], row["createTime"], row["url"])
        },
    )

    /** 去掉浏览器可能带上的路径和控制字符，过长时保留扩展名截断。 */
    private fun cleanName(original: String?): String {
        val name = original.orEmpty().substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.trim()
        if (name.length <= MAX_NAME_LENGTH) return name
        val suffix = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        return name.take((MAX_NAME_LENGTH - suffix.length).coerceAtLeast(0)) + suffix.take(MAX_NAME_LENGTH)
    }

    private fun mediaTypeOf(name: String): MediaType =
        MediaTypeFactory.getMediaType(name).orElse(MediaType.APPLICATION_OCTET_STREAM)

    companion object {
        private const val URL_PREFIX = "/api/files/"
        private const val MAX_NAME_LENGTH = 255
        private const val FILE_ORDER = "f.id DESC"
        private val FILE_SORTS = mapOf(
            "name" to "f.original_name", "size" to "f.size", "createBy" to "f.create_by", "createTime" to "f.create_time",
        )
    }
}
