package com.scaffold.modules.alert.service

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.datascope.DataScope
import com.scaffold.framework.datascope.DataScopeContext
import com.scaffold.framework.security.currentUsername
import com.scaffold.modules.alert.domain.AlertChannel
import com.scaffold.modules.alert.domain.AlertKind
import com.scaffold.modules.alert.domain.AlertSetting
import com.scaffold.modules.alert.domain.AlertSettingRequest
import com.scaffold.modules.alert.mapper.AlertMapper
import org.springframework.stereotype.Service
import java.net.URI

private const val DEFAULT_ORDER = "a.resolved_at IS NOT NULL, a.started_at DESC, a.id DESC"
private val SORTABLE = mapOf("startedAt" to "a.started_at", "seconds" to "COALESCE(a.resolved_at, LOCALTIMESTAMP) - a.started_at")

/** 告警记录的查询，以及推送方式的设置。 */
@Service
class AlertService(private val mapper: AlertMapper, private val notifier: AlertNotifier) {

    @DataScope
    fun list(query: PageQuery, state: String?, kind: String?, keyword: String?, range: DateRange): PageResult<Map<String, Any?>> {
        val open = when (state) {
            null, "" -> null
            "open" -> true
            "resolved" -> false
            else -> throw BusinessException("不支持的状态：$state")
        }
        val scope = DataScopeContext.current()
        val total = mapper.count(open, kind, keyword, range, scope)
        val rows = mapper.select(open, kind, keyword, range, scope, query.orderBy(DEFAULT_ORDER, SORTABLE), query.offset(), query.normalizedPageSize())
        return PageResult.of(rows.map(::withTitle), total, query)
    }

    /** 还没有恢复的告警：数量和最近几条，供页面顶部的铃铛显示。 */
    @DataScope
    fun open(): Map<String, Any?> {
        val scope = DataScopeContext.current()
        val rows = mapper.select(true, null, null, DateRange(), scope, PageQuery().orderBy(DEFAULT_ORDER), 0, 5)
        return mapOf("count" to mapper.count(true, null, null, DateRange(), scope), "items" to rows.map(::withTitle))
    }

    private fun withTitle(row: Map<String, Any?>) = row + ("title" to (AlertKind.of(row["kind"]?.toString())?.text ?: row["kind"]))

    // ── 设置 ──

    /** 推送地址和密钥只说明是否已设置：拿到地址就能往群里发消息。 */
    fun setting(): Map<String, Any?> {
        val row = mapper.selectSetting()
        return mapOf(
            "channel" to row.channel, "urlHint" to row.url?.let(::hintOf), "secretSet" to !row.secret.isNullOrEmpty(),
            "minFreeGb" to row.minFreeGb, "checkNetwork" to row.checkNetwork,
        )
    }

    fun update(request: AlertSettingRequest) {
        mapper.updateSetting(merge(request), currentUsername())
    }

    /** 用表单里的内容发一条测试消息，不保存。 */
    fun test(request: AlertSettingRequest) {
        val row = merge(request)
        if (row.target == AlertChannel.NONE) throw BusinessException("请先选择推送方式")
        try {
            notifier.send(row, AlertNotifier.plain("这是一条测试消息。收到它说明推送设置正确，发生故障和恢复时会发到这里。"))
        } catch (ex: NoticeException) {
            throw BusinessException(ex.message ?: "发送失败")
        }
    }

    private fun merge(request: AlertSettingRequest): AlertSetting {
        val row = mapper.selectSetting()
        val channel = request.channel?.let { AlertChannel.of(it) ?: throw BusinessException("不支持的推送方式：$it") } ?: row.target
        if (channel != row.target) {
            // 换了平台，原来的地址和密钥都不再适用
            row.url = null
            row.secret = null
        }
        row.channel = channel.code
        trimToNull(request.url)?.let { row.url = it }
        request.secret?.let { row.secret = trimToNull(it) }
        request.minFreeGb?.let { row.minFreeGb = it }
        request.checkNetwork?.let { row.checkNetwork = it }

        if (row.minFreeGb !in 1..10_000) throw BusinessException("磁盘告警线要在 1 到 10000 GB 之间")
        if ((row.secret?.length ?: 0) > 200) throw BusinessException("签名密钥不能超过 200 个字符")
        if (channel != AlertChannel.NONE) requireUrl(channel, row.url)
        return row
    }

    private fun requireUrl(channel: AlertChannel, url: String?) {
        if (url == null) throw BusinessException("请填写${channel.text}的推送地址")
        val parsed = runCatching { URI(url) }.getOrNull()
        val valid = parsed?.scheme?.lowercase() in setOf("http", "https") && !parsed?.host.isNullOrEmpty() && url.length <= 500
        if (!valid) throw BusinessException("推送地址格式不正确，要以 http:// 或 https:// 开头")
        if (channel.prefixes.isNotEmpty() && channel.prefixes.none(url::startsWith)) {
            throw BusinessException("这不是${channel.text}机器人的地址，应以 ${channel.prefixes.first()} 开头")
        }
    }

    private fun hintOf(url: String): String = "${runCatching { URI(url).host }.getOrNull() ?: "已设置"}/…${url.takeLast(4)}"
}
