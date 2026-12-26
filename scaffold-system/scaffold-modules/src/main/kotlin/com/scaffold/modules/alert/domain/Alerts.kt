package com.scaffold.modules.alert.domain

import java.time.Duration
import java.time.LocalDateTime

/** 会告警的问题。 */
enum class AlertKind(val code: String, val text: String) {
    ENGINE("engine", "Docker 连不上"),
    DESKTOP("desktop", "桌面异常"),
    OFFLINE("offline", "桌面无法上网"),
    ENTRY("entry", "桌面网页打不开"),
    DISK("disk", "磁盘空间不足"),
    CACHE("cache", "Redis 连不上"),
    DATABASE("database", "数据库连不上");

    companion object {
        fun of(code: String?): AlertKind? = entries.firstOrNull { it.code == code }
    }
}

/**
 * 一次巡检看到的一个问题。
 *
 * @property id 同类问题中区分对象，如桌面主键；只有一个对象时为空
 * @property target 出问题的对象，给人看的名称
 * @property confirm 持续多久才告警，为空用默认值
 */
data class Finding(
    val kind: AlertKind,
    val target: String,
    val detail: String,
    val id: String = "",
    val desktopId: Long? = null,
    val confirm: Duration? = null,
) {
    val key: String get() = keyOf(kind, id)

    companion object {
        fun keyOf(kind: AlertKind, id: Any = ""): String = "${kind.code}:$id"
    }
}

/** 一次巡检的结果；[unknown] 判断某个问题这次是否没法确认，这时既不算存在，也不算恢复。 */
class Inspection(val findings: List<Finding>, val unknown: (String) -> Boolean)

/** alert_record 表的一行，字段含义见建表脚本的列注释。 */
class AlertRecord {
    var id: Long = 0
    var alertKey: String = ""
    var kind: String = ""
    var desktopId: Long? = null
    var target: String = ""
    var detail: String = ""
    var startedAt: LocalDateTime = LocalDateTime.MIN
    var resolvedAt: LocalDateTime? = null
    var noticeAttempts: Int = 0

    val title: String get() = AlertKind.of(kind)?.text ?: kind
}

/** 推送方式的取值；[prefixes] 为空表示不限制地址。 */
enum class AlertChannel(val code: String, val text: String, val prefixes: List<String> = emptyList()) {
    NONE("none", "不推送"),
    WECOM("wecom", "企业微信", listOf("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=")),
    DINGTALK("dingtalk", "钉钉", listOf("https://oapi.dingtalk.com/robot/send?access_token=")),
    FEISHU("feishu", "飞书", listOf("https://open.feishu.cn/open-apis/bot/", "https://open.larksuite.com/open-apis/bot/")),
    WEBHOOK("webhook", "自定义地址");

    companion object {
        fun of(code: String?): AlertChannel? = entries.firstOrNull { it.code == code }
    }
}

/** alert_setting 表的唯一一行。含推送地址和密钥，不能直接返回给前端。 */
class AlertSetting {
    var channel: String = AlertChannel.NONE.code
    var url: String? = null
    var secret: String? = null
    var minFreeGb: Int = 20
    var checkNetwork: Boolean = true

    val target: AlertChannel get() = AlertChannel.of(channel) ?: AlertChannel.NONE
}

/**
 * 修改推送方式与阈值，也用来发送测试消息。
 *
 * @property channel 推送方式：none、wecom、dingtalk、feishu、webhook
 * @property url 机器人或自定义地址；留空表示不变，换了推送方式时必须重新填写
 * @property secret 签名密钥；不传表示不变，空字符串表示清空
 * @property minFreeGb 磁盘剩余空间低于多少 GB 时告警
 * @property checkNetwork 是否定期检测运行中的桌面能否上网
 */
data class AlertSettingRequest(
    val channel: String? = null,
    val url: String? = null,
    val secret: String? = null,
    val minFreeGb: Int? = null,
    val checkNetwork: Boolean? = null,
)
