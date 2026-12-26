package com.scaffold.modules.alert.service

import com.scaffold.framework.file.FileProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** 一块磁盘的剩余空间；[id] 用来认出同一块磁盘。 */
data class Disk(val id: String, val name: String, val freeBytes: Long)

/** 需要关注剩余空间的磁盘；测试使用固定的数值。 */
fun interface DiskProbe {
    fun disks(): List<Disk>
}

/**
 * 后台自己的数据卷在 Docker 的磁盘上，桌面的数据、镜像也都在那里；备份在宿主机的磁盘上。
 * 直接部署在 Linux 上时两者可能是同一块，只算一次。
 */
@Component
class LocalDiskProbe(
    private val files: FileProperties,
    @Value("\${scaffold.desktop.backup-dir:./backups}") private val backupDir: String,
) : DiskProbe {

    override fun disks(): List<Disk> =
        listOfNotNull(read("Docker 数据所在的磁盘", files.dir), read("备份所在的磁盘", backupDir)).distinctBy { it.id }

    private fun read(name: String, directory: String): Disk? = try {
        // 目录可能还没有创建，取最近的上级
        val existing = generateSequence(Path.of(directory.trim()).toAbsolutePath().normalize()) { it.parent }.first(Files::exists)
        val store = Files.getFileStore(existing)
        Disk("%08x".format("${store.name()}|${store.totalSpace}".hashCode()), name, store.usableSpace)
    } catch (ex: IOException) {
        log.debug("读不到 {} 的剩余空间：{}", directory, ex.message)
        null
    }

    private companion object {
        val log = LoggerFactory.getLogger(LocalDiskProbe::class.java)
    }
}
