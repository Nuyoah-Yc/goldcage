package com.scaffold.framework.file

import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * 文件内容的存放位置。默认存本地目录；要改用 MinIO、OSS 等对象存储时，
 * 注册一个标注 `@Primary` 的实现即可替换。名称由系统生成，只含随机字符与扩展名，不使用用户提供的文件名。
 */
interface FileStorage {

    fun save(name: String, content: InputStream)

    /** 文件不存在时为 null。 */
    fun open(name: String): Resource?

    /** 文件不存在时不报错。 */
    fun delete(name: String)
}

/** 本地磁盘存储，按名称前两位分子目录，避免单个目录文件过多。 */
class LocalFileStorage(dir: String) : FileStorage {

    private val root: Path = Path.of(dir).toAbsolutePath().normalize()

    override fun save(name: String, content: InputStream) {
        val target = resolve(name)
        Files.createDirectories(target.parent)
        try {
            Files.copy(content, target)
        } catch (error: Exception) {
            // 写到一半失败（如磁盘已满）不留残缺文件
            Files.deleteIfExists(target)
            throw error
        }
    }

    override fun open(name: String): Resource? = FileSystemResource(resolve(name)).takeIf { it.isReadable }

    override fun delete(name: String) {
        Files.deleteIfExists(resolve(name))
    }

    private fun resolve(name: String): Path {
        require(name.length > 2) { "文件名称不正确" }
        val target = root.resolve(name.take(2)).resolve(name).normalize()
        require(target.startsWith(root) && target.parent != root) { "文件名称不正确" }
        return target
    }
}
