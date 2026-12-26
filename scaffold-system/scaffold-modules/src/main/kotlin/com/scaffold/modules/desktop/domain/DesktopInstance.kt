package com.scaffold.modules.desktop.domain

import java.math.BigDecimal

/** 上游代理类型的取值。 */
object ProxyType {
    const val SOCKS5 = "socks5"
    const val HTTP = "http"
    const val DIRECT = "direct"
    val ALL = listOf(SOCKS5, HTTP, DIRECT)
}

/** 桌面内可以指定存放位置的目录。 */
object MountTarget {
    const val HOME = "/config"
    const val SKILLS = "/skills"
    const val DESKTOP = "/workspace/Desktop"
    const val DOWNLOADS = "/workspace/Downloads"
    const val CODE = "/workspace/code"
}

/** desktop_instance 表的一行，字段含义见建表脚本的列注释。含密码，不能直接返回给前端。 */
class DesktopInstance {
    var id: Long = 0
    var instanceKey: String = ""
    var instanceName: String = ""
    var remark: String? = null
    var image: String = ""
    var hostname: String = ""
    var timezone: String = ""
    var pageTitle: String = "Desktop"
    var scale: Int = 1
    var memoryMb: Int = 0
    var cpuLimit: BigDecimal? = null
    var lanAccess: Boolean = false
    var httpPort: Int = 0
    var httpsPort: Int? = null
    var allowedOrigins: String? = null
    var loginUser: String = "desktop"
    var loginPassword: String = ""
    var keyringPassword: String? = null
    var proxyType: String = ProxyType.SOCKS5
    var proxyHost: String? = null
    var proxyPort: Int? = null
    var proxyUsername: String? = null
    var proxyPassword: String? = null
    var hostAccess: Boolean = false
    var microphone: Boolean = false
    var webcam: Boolean = false
    var homeSource: String = ""
    var skillsSource: String = ""
    var desktopSource: String = ""
    var downloadsSource: String = ""
    var codeSource: String = ""
    var composeProject: String? = null
    var appliedHash: String? = null
    var desiredRunning: Boolean = false
    var lastError: String? = null
    var createBy: String? = null

    /** 容器内路径 → 存放位置（数据卷名或宿主机目录）。 */
    fun sources(): Map<String, String> = linkedMapOf(
        MountTarget.HOME to homeSource,
        MountTarget.SKILLS to skillsSource,
        MountTarget.DESKTOP to desktopSource,
        MountTarget.DOWNLOADS to downloadsSource,
        MountTarget.CODE to codeSource,
    )
}
