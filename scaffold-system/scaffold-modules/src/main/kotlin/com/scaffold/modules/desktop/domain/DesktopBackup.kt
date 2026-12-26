package com.scaffold.modules.desktop.domain

/**
 * 一份备份的说明，保存在备份目录的 `backup.json` 里，也是备份清单的唯一来源。含钥匙环口令，不能直接返回给前端。
 *
 * @property key 备份目录名：时间-桌面标识
 * @property desktopKey 来源桌面的标识
 * @property desktopName 备份时的桌面名称；桌面删除后仍能认出是哪一台
 * @property owner 桌面的创建人，按它判断数据权限
 * @property operator 执行备份的账号
 * @property createdAt 备份时间，如 2026-12-26 11:30
 * @property keyringPassword 钥匙环口令；没有它，恢复出来的登录状态无法解锁
 */
data class BackupManifest(
    val key: String,
    val desktopKey: String,
    val desktopName: String,
    val owner: String,
    val operator: String,
    val createdAt: String,
    val remark: String? = null,
    val image: String = "",
    val keyringPassword: String? = null,
    val files: List<BackupFile> = emptyList(),
)

/** 备份中的一个数据卷：[target] 为桌面内的路径，[file] 为文件名，[sizeBytes] 为压缩后的大小。 */
data class BackupFile(val target: String, val file: String, val sizeBytes: Long)

/** 立即备份；[remark] 可空。 */
data class BackupRequest(val remark: String? = null)

/** 用备份 [backup] 覆盖桌面现有的数据。 */
data class RestoreRequest(val backup: String? = null)
