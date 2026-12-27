package com.scaffold.modules.desktop.domain

import com.scaffold.modules.desktop.engine.isVolumeName
import java.math.BigDecimal

/** 上网方式的取值。 */
object ProxyType {
    const val SOCKS5 = "socks5"
    const val HTTP = "http"
    const val SUBSCRIPTION = "subscription"
    const val DIRECT = "direct"
    val ALL = listOf(SOCKS5, HTTP, SUBSCRIPTION, DIRECT)
}

/** 桌面内保存文件的目录。数据卷挂在 [HOME]，其余几个由桌面镜像链接到它下面的同名目录，如 /config/workspace/code。 */
object MountTarget {
    const val HOME = "/config"
    const val SKILLS = "/skills"
    const val DESKTOP = "/workspace/Desktop"
    const val DOWNLOADS = "/workspace/Downloads"
    const val CODE = "/workspace/code"
    val OTHERS = listOf(SKILLS, DESKTOP, DOWNLOADS, CODE)
}

/** desktop_instance 表的一行，字段含义见建表脚本的列注释。含密码，不能直接返回给前端。 */
class DesktopInstance {
    var id: Long = 0
    var instanceKey: String = ""
    var instanceName: String = ""
    var remark: String? = null
    var hostname: String = ""
    var timezone: String = ""
    var pageTitle: String = "Desktop"
    var scale: Int = 1
    var memoryMb: Int = 0
    var cpuLimit: BigDecimal? = null
    var lanAccess: Boolean = false
    var allowedOrigins: String? = null
    var loginUser: String = "desktop"
    var loginPassword: String = ""
    var keyringPassword: String? = null
    var proxyType: String = ProxyType.SOCKS5
    var proxyHost: String? = null
    var proxyPort: Int? = null
    var proxyUsername: String? = null
    var proxyPassword: String? = null
    var subscriptionUrl: String? = null
    var proxyNode: String? = null
    var hostAccess: Boolean = false
    var microphone: Boolean = false
    var webcam: Boolean = false
    var hardwareKey: String? = null
    /** 按标识关联读取的参数值，随本次容器创建使用，不写回桌面表。 */
    var hardwareJson: String? = null
    var dataVolume: String = ""
    var importSources: String? = null
    var composeProject: String? = null
    var appliedHash: String? = null
    var desiredRunning: Boolean = false
    var lastError: String? = null
    var createBy: String? = null
    var networkId: String? = null
    var networkIp: String? = null
    var networkMember: String? = null
    var networkIdentity: String? = null

    /** 是否通过订阅里的节点上网；这样的桌面多一个代理容器。 */
    val subscribed: Boolean get() = proxyType == ProxyType.SUBSCRIPTION

    /** 等待合并进数据卷的旧目录：桌面内路径 → 原来的数据卷名或宿主机目录。 */
    fun imports(): Map<String, String> = importSources.orEmpty().lines().filter { it.isNotBlank() }
        .associateTo(linkedMapOf()) { it.substringBefore('=') to it.substringAfter('=') }
        .filterKeys { it == MountTarget.HOME || it in MountTarget.OTHERS }

    /** 属于这台桌面的数据卷：桌面内路径 → 数据卷名。没有待合并的旧目录时只有一个。 */
    fun volumes(): Map<String, String> = linkedMapOf(MountTarget.HOME to dataVolume) + imports().filterValues(::isVolumeName)
}
