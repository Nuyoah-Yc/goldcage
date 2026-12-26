package com.scaffold.modules.desktop.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.trimToNull
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.engine.isVolumeName
import java.security.SecureRandom
import java.time.ZoneId

/** 桌面配置的合并、校验和随机生成；不访问数据库和容器引擎。 */
object DesktopRules {

    private val random = SecureRandom()
    private val HOSTNAME = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    private val ZONE = Regex("[A-Za-z0-9_+-]+(/[A-Za-z0-9_+-]+)*")
    private val LOGIN_USER = Regex("[A-Za-z0-9._-]{1,32}")
    private val LOGIN_PASSWORD = Regex("[A-Za-z0-9._~-]{16,128}")
    private val PROXY_HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")
    private val IMAGE = Regex("[a-z0-9][a-zA-Z0-9._/:@-]{0,254}")
    private val HOST_PATH = Regex("([A-Za-z]:/|/)[^\\x00-\\x1f:*?\"<>|]+")
    private val ORIGIN = Regex("https?://[A-Za-z0-9.-]+(:\\d{1,5})?")

    /** 挂进桌面会直接交出宿主机控制权或密钥的位置。 */
    private val FORBIDDEN_PATHS = listOf("/etc", "/proc", "/sys", "/dev", "/boot", "/root", "/bin", "/sbin", "/usr", "/lib", "/run", "/var/run", "/var/lib/docker")
    private val FORBIDDEN_NAMES = setOf("docker.sock", ".ssh", ".gnupg", ".aws", ".kube", ".docker")

    private const val NAMES = "alex amy andrew anna ben beth brian carlos chris claire daniel david diana emily emma eric ethan grace hannah henry isaac " +
        "jack james jason jenny jessica john jordan josh julia kate kevin kyle laura leo linda lucas luke maria mark matt maya megan michael mike nate nick " +
        "nina noah olivia omar paul peter rachel ryan sam sara sean sophia steve tom tony tyler victor will zoe"
    private const val SUFFIXES = "desktop desktop desktop pc pc workstation linux debian dev home office tower"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"

    const val MIN_MEMORY_MB = 2048
    const val MAX_MEMORY_MB = 1_048_576
    private const val MIN_PORT = 1024

    /** 像一台真实电脑的主机名，避免所有桌面共用同一个名字。 */
    fun randomHostname(): String = pick(NAMES.split(" ")) + "-" + pick(SUFFIXES.split(" "))

    fun randomPassword(): String = String(CharArray(24) { ALPHABET[random.nextInt(ALPHABET.length)] })

    fun randomKey(): String = ByteArray(6).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    private fun pick(values: List<String>): String = values[random.nextInt(values.size)]

    /** 把请求中出现的字段合并到 [row]；未传的保持原值。 */
    fun merge(row: DesktopInstance, request: DesktopWriteRequest) {
        request.name?.let { row.instanceName = it.trim() }
        request.remark?.let { row.remark = trimToNull(it) }
        trimToNull(request.image)?.let { row.image = it }
        trimToNull(request.hostname)?.let { row.hostname = it.lowercase() }
        trimToNull(request.timezone)?.let { row.timezone = it }
        trimToNull(request.pageTitle)?.let { row.pageTitle = it }
        request.scale?.let { row.scale = it }
        request.memoryMb?.let { row.memoryMb = it }
        request.cpuLimit?.let { row.cpuLimit = it.takeIf { value -> value.signum() != 0 } }
        request.lanAccess?.let { row.lanAccess = it }
        request.httpPort?.let { row.httpPort = it }
        request.httpsPort?.let { row.httpsPort = it.takeIf { port -> port != 0 } }
        request.allowedOrigins?.let { row.allowedOrigins = trimToNull(it)?.split(",")?.joinToString(",") { origin -> origin.trim().trimEnd('/') } }
        trimToNull(request.loginUser)?.let { row.loginUser = it }
        trimToNull(request.loginPassword)?.let { row.loginPassword = it }
        request.proxyType?.let { row.proxyType = it }
        request.proxyHost?.let { row.proxyHost = normalizeProxyHost(it) }
        request.proxyPort?.let { row.proxyPort = it }
        request.proxyUsername?.let { row.proxyUsername = trimToNull(it) }
        request.proxyPassword?.let { row.proxyPassword = it.takeIf { value -> value.isNotEmpty() } }
        request.hostAccess?.let { row.hostAccess = it }
        request.microphone?.let { row.microphone = it }
        request.webcam?.let { row.webcam = it }
        trimToNull(request.homeSource)?.let { row.homeSource = normalizeSource(it) }
        trimToNull(request.skillsSource)?.let { row.skillsSource = normalizeSource(it) }
        trimToNull(request.desktopSource)?.let { row.desktopSource = normalizeSource(it) }
        trimToNull(request.downloadsSource)?.let { row.downloadsSource = normalizeSource(it) }
        trimToNull(request.codeSource)?.let { row.codeSource = normalizeSource(it) }
    }

    /** 容器里的 127.0.0.1 是容器自己；用户填本机地址时换成宿主机的别名。 */
    fun normalizeProxyHost(value: String): String? =
        trimToNull(value)?.let { if (it.lowercase() in setOf("localhost", "127.0.0.1", "::1")) "host.docker.internal" else it }

    /** 统一成正斜杠、不带结尾斜杠；Docker Desktop 返回的虚拟机内路径还原成 Windows 路径。 */
    fun normalizeSource(value: String): String {
        val path = value.trim().trim('"').replace('\\', '/')
        val drive = Regex("^/run/desktop/mnt/host/([a-zA-Z])(/.*)?$").find(path)
        val restored = if (drive != null) "${drive.groupValues[1].uppercase()}:${drive.groupValues[2].ifEmpty { "/" }}" else path
        return if (restored.length > 3) restored.trimEnd('/') else restored
    }

    fun validate(row: DesktopInstance) {
        require(row.instanceName.isNotEmpty()) { "桌面名称不能为空" }
        require(row.instanceName.length <= 50) { "桌面名称不能超过 50 个字符" }
        require((row.remark?.length ?: 0) <= 500) { "备注不能超过 500 个字符" }
        require(IMAGE.matches(row.image)) { "镜像名称格式不正确" }
        require(HOSTNAME.matches(row.hostname)) { "主机名只能使用小写字母、数字和连字符，且不能以连字符开头或结尾" }
        require(ZONE.matches(row.timezone) && row.timezone in ZoneId.getAvailableZoneIds()) { "时区无效，请使用 IANA 时区名，如 America/New_York" }
        require(row.pageTitle.length <= 50 && row.pageTitle.none { it.isISOControl() }) { "页面标题不能超过 50 个字符" }
        require(row.scale in 1..2) { "显示缩放只能是 1 或 2" }
        require(row.memoryMb in MIN_MEMORY_MB..MAX_MEMORY_MB) { "内存上限不能低于 $MIN_MEMORY_MB MB" }
        row.cpuLimit?.let { require(it.toDouble() in 0.5..512.0) { "CPU 上限不能低于 0.5 核" } }
        requirePort(row.httpPort, "网页端口")
        row.httpsPort?.let {
            requirePort(it, "HTTPS 端口")
            require(it != row.httpPort) { "HTTPS 端口不能与网页端口相同" }
        }
        row.allowedOrigins?.takeIf { it.isNotEmpty() }?.split(",")?.forEach { require(ORIGIN.matches(it)) { "网页来源格式不正确：$it" } }
        require(LOGIN_USER.matches(row.loginUser)) { "登录账号只能使用英文字母、数字和 . _ -，最多 32 位" }
        require(LOGIN_PASSWORD.matches(row.loginPassword)) { "登录密码为 16 到 128 位，只能使用英文字母、数字和 . _ ~ -" }
        validateProxy(row)
        row.sources().forEach { (target, source) -> validateSource(target, source) }
        require(row.sources().values.map { it.lowercase() }.distinct().size == row.sources().size) { "各目录的存放位置不能重复" }
    }

    private fun validateProxy(row: DesktopInstance) {
        require(row.proxyType in ProxyType.ALL) { "不支持的代理类型：${row.proxyType}" }
        if (row.proxyType == ProxyType.DIRECT) return
        require(PROXY_HOST.matches(row.proxyHost.orEmpty())) { "代理地址格式不正确" }
        require(row.proxyPort in 1..65_535) { "代理端口要在 1 到 65535 之间" }
    }

    private fun validateSource(target: String, source: String) {
        if (isVolumeName(source)) return
        val path = source.lowercase()
        require(source.length <= 500 && HOST_PATH.matches(source)) { "$target 的存放位置应为数据卷名，或宿主机目录的完整路径，如 D:/desktop/data" }
        val segments = path.split('/').filter { it.isNotEmpty() }
        require(".." !in segments) { "$target 的存放位置不能包含 .." }
        require(segments.none { it in FORBIDDEN_NAMES } && FORBIDDEN_PATHS.none { path == it || path.startsWith("$it/") }) {
            "$target 不能使用系统目录或存放密钥的目录：$source"
        }
    }

    private fun requirePort(port: Int, label: String) = require(port in MIN_PORT..65_535) { "$label 要在 $MIN_PORT 到 65535 之间" }

    private inline fun require(condition: Boolean, message: () -> String) {
        if (!condition) throw BusinessException(message())
    }
}
