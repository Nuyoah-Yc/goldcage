package com.scaffold.modules.desktop

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.modules.desktop.domain.BLOCKED_NODE
import com.scaffold.modules.desktop.domain.ProxyNode
import com.scaffold.modules.desktop.domain.SubscriptionView
import com.scaffold.modules.desktop.domain.nodeHosts
import com.scaffold.modules.desktop.domain.subscriptionFailure
import com.scaffold.modules.desktop.domain.subscriptionOf
import com.scaffold.modules.desktop.domain.subscriptionProblem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class SubscriptionsTest {

    private val now: Instant = Instant.parse("2026-12-26T00:00:00Z")

    /** 内容取自 mihomo 的真实回复，删去了用不到的字段。 */
    @Test
    fun readsNodesAndTrafficFromMihomo() {
        val view = subscriptionOf(
            jacksonObjectMapper().readTree(
                """{"name":"subscription","type":"Proxy","updatedAt":"2026-12-26T08:00:00.5+08:00",
                    "subscriptionInfo":{"Upload":100,"Download":400,"Total":1000,"Expire":1893456000},
                    "proxies":[
                      {"name":"🇭🇰 香港 01","type":"Vless","history":[{"time":"2026-12-26T00:00:01Z","delay":0},{"time":"2026-12-26T00:10:01Z","delay":87}]},
                      {"name":"断开","type":"Shadowsocks","history":[{"time":"2026-12-26T00:00:01Z","delay":0}]},
                      {"name":"未测","type":"Hysteria2","history":[]}]}"""
            ),
            "🇭🇰 香港 01",
        )

        assertThat(view.nodes).containsExactly(ProxyNode("🇭🇰 香港 01", "Vless", 87, true), ProxyNode("断开", "Shadowsocks", null, true), ProxyNode("未测", "Hysteria2", null, false))
        assertThat(listOf(view.usedBytes, view.totalBytes)).containsExactly(500L, 1000L)
        assertThat(view.expiresAt).isEqualTo(Instant.ofEpochSecond(1893456000))
        assertThat(view.updatedAt).isEqualTo(Instant.parse("2026-12-26T00:00:00.5Z"))
        assertThat(view.current).isEqualTo("🇭🇰 香港 01")
    }

    @Test
    fun missingTrafficAndDownloadTimeStayEmpty() {
        val view = subscriptionOf(jacksonObjectMapper().readTree("""{"updatedAt":"0001-01-01T00:00:00Z","proxies":[]}"""))

        assertThat(view).isEqualTo(SubscriptionView(emptyList()))
    }

    @Test
    fun reportsOnlyTheMostImportantProblem() {
        val good = ProxyNode("好", "Vless", 50, true)
        val bad = ProxyNode("坏", "Vless", null, true)
        val fresh = ProxyNode("新", "Vless", null, false)
        val view = SubscriptionView(listOf(good, bad, fresh))
        fun problem(view: SubscriptionView, wanted: String? = null, selected: String? = wanted) = subscriptionProblem(view, wanted, selected, now)

        assertThat(problem(view)).isNull()
        assertThat(problem(view, "好")).isNull()
        assertThat(problem(view, "新")).isNull()
        assertThat(problem(view, "坏")).contains("「坏」连不上")
        assertThat(problem(view, "没有", BLOCKED_NODE)).contains("「没有」不在正在使用的订阅里", "桌面已断网")
        assertThat(problem(view, "没有", null)).contains("「没有」不在正在使用的订阅里", "重启桌面前仍为自动选择")
        assertThat(problem(view, "没有", "好")).contains("重启桌面前仍使用「好」")
        assertThat(problem(view, "好", null)).contains("还没有生效")
        assertThat(problem(view, "好", BLOCKED_NODE)).contains("还没有生效")
        assertThat(problem(view, null, BLOCKED_NODE)).contains("自动选择还没有生效")
        assertThat(problem(SubscriptionView(emptyList()))).contains("还没有读到节点")
        assertThat(problem(SubscriptionView(listOf(bad)))).isEqualTo("全部节点都连不上")
        assertThat(problem(view.copy(usedBytes = 10, totalBytes = 10))).contains("流量已用完")
        assertThat(problem(view.copy(expiresAt = now.minusSeconds(1)), "坏")).isEqualTo("订阅已到期")
        assertThat(problem(view.copy(usedBytes = 9, totalBytes = 10, expiresAt = now.plusSeconds(1)))).isNull()
    }

    @Test
    fun onlyTheMappingsThatNodesNeedAreTaken() {
        val nodes = "proxies:\n  - {name: \"\\U0001F1ED 香港\", server: a.node.test, port: 1}\n  - {name: b, server: B.other.test, port: 2}\n  - {name: c, server: 1.2.3.4, port: 3}\n"
        fun hosts(vararg lines: String) = nodeHosts(nodes + "hosts:\n" + lines.joinToString("") { "  $it\n" })

        assertThat(hosts("a.node.test: real.test", "www.gstatic.com: 10.0.0.1", "'*.apple.com': x.test")).isEqualTo(mapOf("a.node.test" to "real.test"))
        // 换算结果可能还要再换一次；大小写不影响
        assertThat(hosts("a.node.test: next.test", "next.test: 5.6.7.8", "b.OTHER.test: [1.1.1.1, '2001:db8::1']"))
            .isEqualTo(mapOf("a.node.test" to "next.test", "next.test" to "5.6.7.8", "b.other.test" to listOf("1.1.1.1", "2001:db8::1")))
        for (pattern in listOf("+.node.test", "*.node.test", ".node.test", "+.a.node.test")) assertThat(hosts("'$pattern': real.test")).describedAs(pattern).containsOnlyKeys(pattern)
        for (pattern in listOf("+.ode.test", "*.a.node.test", "node.test")) assertThat(hosts("'$pattern': real.test")).describedAs(pattern).isEmpty()
        // 互相指向时不会一直循环，由 mihomo 判断要不要采用
        assertThat(hosts("a.node.test: x.test", "x.test: a.node.test")).hasSize(2)
        // 写错的条目会让 mihomo 拒绝整份配置，所以跳过
        assertThat(hosts("a.node.test: lan", "b.other.test: [1.1.1.1, bad host]")).isEmpty()
        for (other in listOf("", nodes, "dm1lc3M6Ly9leGFtcGxl", "<html>", "a: [", "hosts: 1\nproxies: x")) assertThat(nodeHosts(other)).describedAs(other).isEmpty()
    }

    /** 左边是 mihomo 的真实报错；里面常带着完整的链接，不能原样显示。 */
    @Test
    fun failuresAreExplainedWithoutTheLink() {
        val cases = mapOf(
            "403 Forbidden" to "返回 403",
            "file doesn't have any proxy" to "没有可用的节点",
            "yaml: unmarshal errors:\n  line 1: cannot unmarshal !!str `<html>` into provider.ProxySchema, convert v2ray subscribe error: format invalid" to "不是 Clash 或 V2Ray 订阅",
            """Get "https://sub.example.com/s?token=secret": tls: failed to verify certificate: x509: certificate signed by unknown authority""" to "证书无效",
            """Get "https://sub.example.com/s?token=secret": all DNS requests failed, first error: couldn't find ip""" to "找不到订阅服务器",
            """Get "https://sub.example.com/s?token=secret": context deadline exceeded""" to "连不上订阅服务器",
            null to "连不上订阅服务器",
        )

        for ((message, expected) in cases) assertThat(subscriptionFailure(message)).contains(expected).doesNotContain("secret", "example.com")
    }
}
