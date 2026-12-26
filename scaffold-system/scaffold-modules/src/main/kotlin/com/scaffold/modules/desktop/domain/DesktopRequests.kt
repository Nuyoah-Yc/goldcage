package com.scaffold.modules.desktop.domain

import java.math.BigDecimal

/**
 * 桌面新增 / 修改。修改时未传的字段保持原值；可清空的文本字段传空字符串表示清空。
 *
 * @property name 桌面名称
 * @property remark 备注
 * @property image 桌面镜像，须为本机已构建的桌面镜像
 * @property hostname 桌面主机名；新增时留空自动生成
 * @property timezone IANA 时区名
 * @property pageTitle 浏览器标签页标题
 * @property scale 显示缩放倍率：1 或 2
 * @property memoryMb 内存上限（MB）
 * @property cpuLimit CPU 上限（核），0 表示不限制
 * @property lanAccess 是否允许局域网访问
 * @property httpPort 网页访问端口；新增时留空自动分配
 * @property httpsPort HTTPS 访问端口，0 表示不开放
 * @property allowedOrigins 允许的网页来源，多个用英文逗号分隔；空表示按监听范围自动处理
 * @property loginUser 桌面网页登录账号
 * @property loginPassword 桌面网页登录密码；新增时留空自动生成，修改时留空表示不变
 * @property proxyType 上游代理类型：socks5、http、direct
 * @property proxyHost 上游代理地址
 * @property proxyPort 上游代理端口
 * @property proxyUsername 上游代理账号
 * @property proxyPassword 上游代理密码；修改时不传表示不变，空字符串表示清空
 * @property hostAccess 是否允许桌面访问宿主机与局域网
 * @property microphone 是否按需转发麦克风
 * @property webcam 是否按需转发摄像头
 * @property homeSource 用户数据的存放位置：数据卷名或宿主机目录；新增时留空自动创建数据卷
 * @property skillsSource /skills 的存放位置，规则同上
 * @property desktopSource /workspace/Desktop 的存放位置，规则同上
 * @property downloadsSource /workspace/Downloads 的存放位置，规则同上
 * @property codeSource /workspace/code 的存放位置，规则同上
 * @property start 新增后是否立即启动（仅新增）
 */
data class DesktopWriteRequest(
    val name: String? = null,
    val remark: String? = null,
    val image: String? = null,
    val hostname: String? = null,
    val timezone: String? = null,
    val pageTitle: String? = null,
    val scale: Int? = null,
    val memoryMb: Int? = null,
    val cpuLimit: BigDecimal? = null,
    val lanAccess: Boolean? = null,
    val httpPort: Int? = null,
    val httpsPort: Int? = null,
    val allowedOrigins: String? = null,
    val loginUser: String? = null,
    val loginPassword: String? = null,
    val proxyType: String? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
    val hostAccess: Boolean? = null,
    val microphone: Boolean? = null,
    val webcam: Boolean? = null,
    val homeSource: String? = null,
    val skillsSource: String? = null,
    val desktopSource: String? = null,
    val downloadsSource: String? = null,
    val codeSource: String? = null,
    val start: Boolean? = null,
)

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
