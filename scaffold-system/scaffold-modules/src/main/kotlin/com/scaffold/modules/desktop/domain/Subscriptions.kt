package com.scaffold.modules.desktop.domain

import com.fasterxml.jackson.databind.JsonNode
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.YAMLException
import java.time.Instant
import java.time.OffsetDateTime

/** mihomo 自带的节点，选中它时拒绝全部连接。选定的节点用不了时停在这里，不改用别的节点。 */
const val BLOCKED_NODE = "REJECT"

/** 订阅里的一个节点；[delayMs] 为空且 [tested] 为 true 表示连不上。[type] 为协议，如 Vless、Hysteria2。 */
data class ProxyNode(val name: String, val type: String, val delayMs: Int?, val tested: Boolean)

/**
 * 订阅的状态。
 *
 * @property nodes 全部节点，保持订阅里的顺序
 * @property current 正在使用的节点；自动选择时为选中的那个，还没有可用节点或只是试读订阅时为空
 * @property updatedAt 最近一次成功下载订阅的时间
 * @property usedBytes 已用流量；机场没有提供时为空，[totalBytes]、[expiresAt] 相同
 * @property problem 需要用户处理的问题
 * @property untested 重新测速时，到时间还没有新结果的节点数；它们的延迟是上次的
 */
data class SubscriptionView(
    val nodes: List<ProxyNode>,
    val current: String? = null,
    val updatedAt: Instant? = null,
    val usedBytes: Long? = null,
    val totalBytes: Long? = null,
    val expiresAt: Instant? = null,
    val problem: String? = null,
    val untested: Int = 0,
)

/** 从 mihomo 的订阅信息 [provider] 换成页面需要的内容；[current] 为正在使用的节点。 */
fun subscriptionOf(provider: JsonNode, current: String? = null): SubscriptionView {
    val info = provider.path("subscriptionInfo")
    val total = info.path("Total").asLong().takeIf { it > 0 }
    val used = info.path("Upload").asLong() + info.path("Download").asLong()
    return SubscriptionView(
        nodes = provider.path("proxies").map { item ->
            val last = item.path("history").lastOrNull()
            ProxyNode(item.path("name").asText(), item.path("type").asText(), last?.path("delay")?.asInt()?.takeIf { it > 0 }, last != null)
        },
        current = current,
        // 从来没有下载成功时，mihomo 给出公元 1 年
        updatedAt = runCatching { OffsetDateTime.parse(provider.path("updatedAt").asText()).toInstant() }.getOrNull()?.takeIf { it.epochSecond > 0 },
        usedBytes = used.takeIf { total != null || it > 0 },
        totalBytes = total,
        expiresAt = info.path("Expire").asLong().takeIf { it > 0 }?.let(Instant::ofEpochSecond),
    )
}

/**
 * 订阅有没有需要用户处理的问题，按影响大小只取一个。
 *
 * @param wanted 用户选定的节点；为空表示自动选择
 * @param selected 代理现在选定的节点；为空表示自动选择，为 [BLOCKED_NODE] 表示断网
 */
fun subscriptionProblem(view: SubscriptionView, wanted: String?, selected: String?, now: Instant): String? {
    val node = view.nodes.firstOrNull { it.name == wanted }
    return when {
        view.nodes.isEmpty() -> "还没有读到节点，请点「更新订阅」查看原因"
        view.expiresAt?.isBefore(now) == true -> "订阅已到期"
        view.totalBytes != null && (view.usedBytes ?: 0) >= view.totalBytes -> "订阅的流量已用完"
        view.nodes.all { it.tested && it.delayMs == null } -> "全部节点都连不上"
        wanted == null -> if (selected == BLOCKED_NODE) "自动选择还没有生效，请稍候。一直没有生效时请重启桌面" else null
        node == null -> "选定的节点「$wanted」不在正在使用的订阅里，" + when (selected) {
            BLOCKED_NODE -> "桌面已断网，请换一个节点"
            // 换了订阅还没有重启，用的仍是原来的订阅和节点
            null -> "重启桌面前仍为自动选择"
            else -> "重启桌面前仍使用「$selected」"
        }
        selected != wanted -> "选定的节点「$wanted」还没有生效，请稍候。一直没有生效时请重启桌面"
        node.tested && node.delayMs == null -> "正在使用的节点「$wanted」连不上，请换一个"
        else -> null
    }
}

/** 订阅最大的字节数，与 mihomo 的下载上限相同。 */
const val MAX_SUBSCRIPTION = 16 shl 20

private val DOMAIN = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)+")
private val ADDRESS = Regex("[0-9.]+|[0-9a-f:.]*:[0-9a-f:.]*")

/**
 * 订阅原文 [content] 的 hosts 里，节点服务器用得到的条目：域名 → 真正的域名或 IP。
 * 有些机场的节点地址只是代号，不按它换算就连不上。只取用得到的，不让机场改写其他域名；
 * 不是 Clash 格式，或者没有对照表时为空。
 */
fun nodeHosts(content: String): Map<String, Any> {
    val options = LoaderOptions().apply { codePointLimit = MAX_SUBSCRIPTION }
    val root = try {
        Yaml(SafeConstructor(options)).load<Any?>(content) as? Map<*, *>
    } catch (_: YAMLException) {
        null
    } ?: return emptyMap()
    val hosts = (root["hosts"] as? Map<*, *>).orEmpty().entries.mapNotNull { (key, value) -> hostTarget(value)?.let { key.toString().lowercase() to it } }
    val used = sortedMapOf<String, Any>()
    // 换算出来的域名可能还要再换一次
    fun follow(domain: String) {
        for ((pattern, target) in hosts) {
            if (pattern in used || !covers(pattern, domain)) continue
            used[pattern] = target
            if (target is String) follow(target)
        }
    }
    (root["proxies"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("server")?.toString()?.lowercase() }.distinct().forEach(::follow)
    return used
}

/** mihomo 接受一个域名，或者一个到多个 IP；其他内容会让整份配置失效，所以不采用。 */
private fun hostTarget(value: Any?): Any? = when (value) {
    is List<*> -> value.map { it.toString().lowercase() }.takeIf { list -> list.isNotEmpty() && list.all(ADDRESS::matches) }
    else -> value?.toString()?.lowercase()?.takeIf { DOMAIN.matches(it) || ADDRESS.matches(it) }
}

/** [pattern] 可以用 `*.`、`+.` 或 `.` 开头匹配子域名，写法与 mihomo 相同。 */
private fun covers(pattern: String, domain: String): Boolean = when {
    pattern.startsWith("+.") -> domain == pattern.drop(2) || domain.endsWith(pattern.drop(1))
    pattern.startsWith("*.") -> domain.endsWith(pattern.drop(1))
    pattern.startsWith(".") -> domain.endsWith(pattern)
    else -> domain == pattern
}

private val HTTP_STATUS = Regex("^(\\d{3})\\b")

/** 把 mihomo 下载订阅失败的原因换成用户看得懂的说明。原文常带着完整的订阅链接，不能直接展示。 */
fun subscriptionFailure(message: String?): String {
    val text = message.orEmpty()
    val status = HTTP_STATUS.find(text)?.groupValues?.get(1)
    return when {
        status != null -> "订阅服务器返回 $status，链接可能已经失效或到期，请到机场重新复制"
        "have any proxy" in text -> "订阅里没有可用的节点，请检查是否已到期"
        "unmarshal" in text || "yaml" in text || "convert" in text || "format invalid" in text ->
            "链接返回的内容不是 Clash 或 V2Ray 订阅，请确认复制的是订阅链接"
        "x509" in text || "certificate" in text || "tls:" in text -> "订阅服务器的 HTTPS 证书无效"
        "no such host" in text || "couldn't find ip" in text || "dns" in text.lowercase() -> "找不到订阅服务器，请检查链接里的域名"
        else -> "连不上订阅服务器，请检查链接，并确认这台电脑不用代理也能访问它"
    }
}
