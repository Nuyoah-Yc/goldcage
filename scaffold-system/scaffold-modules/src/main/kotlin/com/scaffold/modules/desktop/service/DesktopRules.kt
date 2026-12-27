package com.scaffold.modules.desktop.service

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.trimToNull
import com.scaffold.modules.desktop.domain.DesktopHardware
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.engine.isVolumeName
import com.scaffold.modules.desktop.mapper.HARDWARE_PREFIX
import java.security.SecureRandom
import java.time.ZoneId

/** 桌面配置的合并、校验和随机生成；不访问数据库和容器引擎。 */
object DesktopRules {

    private val random = SecureRandom()
    private val json = jacksonObjectMapper()
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    private val HARDWARE_KEY = Regex("[a-z0-9][a-z0-9_-]{0,63}")
    private val HOSTNAME = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    private val ZONE = Regex("[A-Za-z0-9_+-]+(/[A-Za-z0-9_+-]+)*")
    private val LOGIN_USER = Regex("[A-Za-z0-9._-]{1,32}")
    private val LOGIN_PASSWORD = Regex("[A-Za-z0-9._~-]{16,128}")
    private val PROXY_HOST = Regex("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")
    private val SUBSCRIPTION_URL = Regex("https://[A-Za-z0-9.-]+(:\\d{1,5})?([/?#][^\\s\\p{Cntrl}\\\\]*)?")
    private val ORIGIN = Regex("https?://[A-Za-z0-9.-]+(:\\d{1,5})?")

    private const val NAMES = "alex amy andrew anna ben beth brian carlos chris claire daniel david diana emily emma eric ethan grace hannah henry isaac " +
        "jack james jason jenny jessica john jordan josh julia kate kevin kyle laura leo linda lucas luke maria mark matt maya megan michael mike nate nick " +
        "nina noah olivia omar paul peter rachel ryan sam sara sean sophia steve tom tony tyler victor will zoe"
    private const val SUFFIXES = "desktop desktop desktop pc pc workstation linux debian dev home office tower"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"

    const val MIN_MEMORY_MB = 2048
    const val MAX_MEMORY_MB = 1_048_576

    /** 像一台真实电脑的主机名，避免所有桌面共用同一个名字。 */
    fun randomHostname(): String = pick(NAMES.split(" ")) + "-" + pick(SUFFIXES.split(" "))

    fun randomPassword(): String = String(CharArray(24) { ALPHABET[random.nextInt(ALPHABET.length)] })

    fun randomKey(): String = ByteArray(6).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** 卷名在桌面内的挂载信息里可见，所以用通用名字。 */
    fun volumeName(instanceKey: String): String = "desktop_data_$instanceKey"

    private fun pick(values: List<String>): String = values[random.nextInt(values.size)]

    /** 把请求中出现的字段合并到 [row]；未传的保持原值。 */
    fun merge(row: DesktopInstance, request: DesktopWriteRequest) {
        request.name?.let { row.instanceName = it.trim() }
        request.remark?.let { row.remark = trimToNull(it) }
        trimToNull(request.hostname)?.let { row.hostname = it.lowercase() }
        trimToNull(request.timezone)?.let { row.timezone = it }
        trimToNull(request.pageTitle)?.let { row.pageTitle = it }
        request.scale?.let { row.scale = it }
        request.memoryMb?.let { row.memoryMb = it }
        request.cpuLimit?.let { row.cpuLimit = it.takeIf { value -> value.signum() != 0 } }
        request.lanAccess?.let { row.lanAccess = it }
        request.allowedOrigins?.let { row.allowedOrigins = trimToNull(it)?.split(",")?.joinToString(",") { origin -> origin.trim().trimEnd('/') } }
        trimToNull(request.loginUser)?.let { row.loginUser = it }
        trimToNull(request.loginPassword)?.let { row.loginPassword = it }
        request.proxyType?.let { row.proxyType = it }
        request.proxyHost?.let { row.proxyHost = normalizeProxyHost(it) }
        request.proxyPort?.let { row.proxyPort = it }
        request.proxyUsername?.let { row.proxyUsername = trimToNull(it) }
        request.proxyPassword?.let { row.proxyPassword = it.takeIf { value -> value.isNotEmpty() } }
        trimToNull(request.subscriptionUrl)?.let { url ->
            // 换了订阅，原来的节点多半不存在了
            if (url != row.subscriptionUrl) row.proxyNode = null
            row.subscriptionUrl = url
        }
        request.proxyNode?.let { row.proxyNode = it.ifEmpty { null } }
        request.hostAccess?.let { row.hostAccess = it }
        request.microphone?.let { row.microphone = it }
        request.webcam?.let { row.webcam = it }
        request.hardwareKey?.let { row.hardwareKey = trimToNull(it)?.lowercase() }
    }

    /** 只向桌面下发约定的字段。参数修改或删除后，启动前仍要重新校验。 */
    fun hardwareConfig(row: DesktopInstance): String? {
        val key = row.hardwareKey ?: return null
        val text = row.hardwareJson ?: throw BusinessException("找不到硬件配置，请检查「参数配置」中的 $HARDWARE_PREFIX$key")
        return parseHardware(text, key)
    }

    fun parseHardware(text: String, key: String): String {
        require(HARDWARE_KEY.matches(key)) { "硬件配置标识应为 1 到 64 位字母、数字、下划线或短横线，首位须为字母或数字" }
        require(text.length <= 8192) { "硬件配置不能超过 8192 个字符" }
        val hardware = try {
            json.readValue(text, DesktopHardware::class.java)
        } catch (_: JsonProcessingException) {
            null
        } ?: throw BusinessException("请检查「参数配置」中的 $HARDWARE_PREFIX$key，硬件 JSON 格式错误")
        return json.writeValueAsString(normalizeHardware(hardware))
    }

    private fun normalizeHardware(hw: DesktopHardware): DesktopHardware {
        fun field(value: String, label: String): String {
            require(value.isNotBlank() && value.length <= 128 && value.none { it.isISOControl() }) {
                "$label 需要填写 1 到 128 个字符，不能包含换行或控制字符"
            }
            return value.trim()
        }
        fun models(values: List<String?>, label: String): List<String> {
            require(values.size <= 16) { "$label 最多填写 16 项" }
            return values.map { field(it.orEmpty(), label) }
        }
        require(hw.cpuCores in 1..256) { "CPU 物理核心数应为 1 到 256" }
        require(hw.threadsPerCore in 1..2) { "每个核心的线程数只能是 1 或 2" }
        hw.logicalProcessors?.let { require(it in hw.cpuCores..(hw.cpuCores * hw.threadsPerCore)) { "逻辑处理器数量与物理核心数不符" } }
        hw.memoryMb?.let { require(it > 0) { "内存容量必须为正整数" } }
        require(hw.diskSizeGb in 1..1_048_576) { "硬盘容量应为 1 到 1048576 GiB" }
        return hw.copy(
            cpuModel = field(hw.cpuModel, "CPU 型号"),
            diskModel = field(hw.diskModel, "硬盘型号"),
            diskSerial = hw.diskSerial?.takeIf { it.isNotEmpty() }?.let { field(it, "硬盘序列号") },
            boardVendor = field(hw.boardVendor, "主板厂商"),
            boardName = field(hw.boardName, "主板型号"),
            boardSerial = hw.boardSerial?.takeIf { it.isNotEmpty() }?.let { field(it, "主板序列号") },
            networkAdapters = models(hw.networkAdapters, "网卡型号"),
            monitors = models(hw.monitors, "显示器型号"),
            gpuModels = models(hw.gpuModels, "显卡型号"),
        )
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
        row.hardwareKey?.let { require(HARDWARE_KEY.matches(it)) { "硬件配置标识限 1 到 64 位英文字母、数字、下划线或短横线，首位须为字母或数字" } }
        require(row.instanceName.isNotEmpty()) { "桌面名称不能为空" }
        require(row.instanceName.length <= 50) { "桌面名称不能超过 50 个字符" }
        require((row.remark?.length ?: 0) <= 500) { "备注不能超过 500 个字符" }
        require(HOSTNAME.matches(row.hostname)) { "主机名只能使用小写字母、数字和连字符，且不能以连字符开头或结尾" }
        require(ZONE.matches(row.timezone) && row.timezone in ZoneId.getAvailableZoneIds()) { "时区无效，请使用 IANA 时区名，如 America/New_York" }
        require(row.pageTitle.length <= 50 && row.pageTitle.none { it.isISOControl() }) { "页面标题不能超过 50 个字符" }
        require(row.scale in 1..2) { "显示缩放只能是 1 或 2" }
        require(row.memoryMb in MIN_MEMORY_MB..MAX_MEMORY_MB) { "内存上限不能低于 $MIN_MEMORY_MB MB" }
        row.cpuLimit?.let { require(it.toDouble() in 0.5..512.0) { "CPU 上限不能低于 0.5 核" } }
        row.allowedOrigins?.takeIf { it.isNotEmpty() }?.split(",")?.forEach { require(ORIGIN.matches(it)) { "网页来源格式不正确：$it" } }
        require(LOGIN_USER.matches(row.loginUser)) { "登录账号只能使用英文字母、数字和 . _ -，最多 32 位" }
        require(LOGIN_PASSWORD.matches(row.loginPassword)) { "登录密码为 16 到 128 位，只能使用英文字母、数字和 . _ ~ -" }
        validateProxy(row)
        require(isVolumeName(row.dataVolume)) { "数据卷名称格式不正确：${row.dataVolume}" }
    }

    private fun validateProxy(row: DesktopInstance) {
        require(row.proxyType in ProxyType.ALL) { "不支持的代理类型：${row.proxyType}" }
        if (row.proxyType == ProxyType.DIRECT) return
        if (row.subscribed) {
            requireSubscriptionUrl(row.subscriptionUrl)
            // 节点名来自订阅，可以含有表情和空格，只排除不可能是名字的内容
            row.proxyNode?.let { node -> require(node.length <= 255 && node.none { it.isISOControl() }) { "节点名称格式不正确" } }
            return
        }
        require(PROXY_HOST.matches(row.proxyHost.orEmpty())) { "代理地址格式不正确" }
        require(row.proxyPort in 1..65_535) { "代理端口要在 1 到 65535 之间" }
    }

    /** 不在提示里重复链接：它相当于订阅的密码，而提示会写入操作日志。 */
    fun requireSubscriptionUrl(url: String?): String {
        require(!url.isNullOrEmpty()) { "请填写订阅链接" }
        require(url!!.length <= 2048) { "订阅链接不能超过 2048 个字符" }
        require(SUBSCRIPTION_URL.matches(url)) { "订阅链接要以 https:// 开头，不能包含空格或账号密码" }
        return url
    }

    private inline fun require(condition: Boolean, message: () -> String) {
        if (!condition) throw BusinessException(message())
    }
}
