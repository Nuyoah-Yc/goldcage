package com.scaffold.modules.desktop.domain

import java.math.BigDecimal

/**
 * 桌面新增 / 修改。修改时未传的字段保持原值；可清空的文本字段传空字符串表示清空。
 *
 * @property name 桌面名称
 * @property remark 备注
 * @property hostname 桌面主机名；新增时留空自动生成
 * @property timezone IANA 时区名
 * @property pageTitle 浏览器标签页标题
 * @property scale 显示缩放倍率：1 或 2
 * @property memoryMb 内存上限（MB）
 * @property cpuLimit CPU 上限（核），0 表示不限制
 * @property lanAccess 是否允许局域网访问
 * @property allowedOrigins 允许的网页来源，多个用英文逗号分隔；空表示只接受同一地址打开的网页
 * @property loginUser 桌面网页登录账号
 * @property loginPassword 桌面网页登录密码；新增时留空自动生成，修改时留空表示不变
 * @property proxyType 上网方式：socks5、http、subscription、direct
 * @property proxyHost 上游代理地址
 * @property proxyPort 上游代理端口
 * @property proxyUsername 上游代理账号
 * @property proxyPassword 上游代理密码；修改时不传表示不变，空字符串表示清空
 * @property subscriptionUrl 订阅链接；修改时留空表示不变，换了链接而没有同时传 [proxyNode] 时改回自动选择
 * @property proxyNode 使用订阅里的哪个节点，空字符串表示自动选择
 * @property hostAccess 是否允许桌面访问宿主机与局域网
 * @property microphone 是否按需转发麦克风
 * @property webcam 是否按需转发摄像头
 * @property hardwareKey 引用 desktop.hardware.<标识> 的标识，未传保留，空字符串解除关联
 * @property networkId 加入的虚拟网络，空字符串表示退出；不传表示不变
 * @property userIds 使用人的用户主键，整体替换；修改时不传表示不变
 * @property retained 继续使用已删除桌面保留下来的数据，值为那台桌面的主键（仅新增）；留空自动创建数据卷
 * @property start 新增后是否立即启动（仅新增）
 */
data class DesktopWriteRequest(
    val name: String? = null,
    val remark: String? = null,
    val hostname: String? = null,
    val timezone: String? = null,
    val pageTitle: String? = null,
    val scale: Int? = null,
    val memoryMb: Int? = null,
    val cpuLimit: BigDecimal? = null,
    val lanAccess: Boolean? = null,
    val allowedOrigins: String? = null,
    val loginUser: String? = null,
    val loginPassword: String? = null,
    val proxyType: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
    val subscriptionUrl: String? = null,
    val proxyNode: String? = null,
    val hostAccess: Boolean? = null,
    val microphone: Boolean? = null,
    val webcam: Boolean? = null,
    val hardwareKey: String? = null,
    val networkId: String? = null,
    val userIds: List<Long>? = null,
    val retained: Long? = null,
    val start: Boolean? = null,
)

/** 采集工具保存的硬件数据。核数指物理核心数，混合架构额外记录实际逻辑处理器总数。 */
@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
data class DesktopHardware(
    val cpuModel: String = "",
    val cpuCores: Int = 0,
    val threadsPerCore: Int = 1,
    val diskModel: String = "",
    val diskSizeGb: Int = 0,
    val diskSerial: String? = null,
    val boardVendor: String = "",
    val boardName: String = "",
    val boardSerial: String? = null,
    val logicalProcessors: Int? = null,
    val memoryMb: Int? = null,
    val networkAdapters: List<String?> = emptyList(),
    val monitors: List<String?> = emptyList(),
    val gpuModels: List<String?> = emptyList(),
)

/** 保存之前先读取订阅：[url] 为新填写的链接；留空时使用桌面 [id] 已保存的。 */
data class SubscriptionPreviewRequest(val url: String? = null, val id: Long? = null)

/** 接入由 Compose 创建的已有桌面：[project] 为 Compose 项目名，[name] 为接入后的桌面名称。 */
data class DesktopAdoptRequest(val project: String? = null, val name: String? = null)

/** 删除桌面的范围。 */
enum class RemoveScope {
    /** 只移出管理，容器保持原样；仅用于尚未按数据库配置重建过的接入桌面 */
    RECORD,

    /** 删除容器，保留数据卷 */
    CONTAINER,

    /** 删除容器和数据卷；宿主机目录始终保留 */
    DATA,
}
