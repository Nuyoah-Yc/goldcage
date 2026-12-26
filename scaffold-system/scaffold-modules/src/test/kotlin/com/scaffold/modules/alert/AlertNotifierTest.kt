package com.scaffold.modules.alert

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.modules.alert.domain.AlertRecord
import com.scaffold.modules.alert.domain.AlertSetting
import com.scaffold.modules.alert.service.AlertNotifier
import com.scaffold.modules.alert.service.NoticeException
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Flow

/** 推送的格式、签名和失败处理。只连本机的模拟接口。 */
class AlertNotifierTest {

    private val json = jacksonObjectMapper()
    private val received = CopyOnWriteArrayList<Pair<String, String>>()
    private var status = 200
    private var reply = "{\"errcode\":0}"
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            received += exchange.requestURI.toString() to exchange.requestBody.readAllBytes().toString(Charsets.UTF_8)
            val bytes = reply.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val address = "127.0.0.1:${server.address.port}"
    private val time: Instant = Instant.ofEpochMilli(1_700_000_000_123)

    @AfterEach
    fun close() = server.stop(0)

    private fun setting(channel: String, url: String, secret: String? = null) = AlertSetting().apply {
        this.channel = channel
        this.url = url
        this.secret = secret
    }

    private fun record(resolved: LocalDateTime? = null) = AlertRecord().apply {
        kind = "desktop"
        target = "工作机"
        detail = "桌面容器已退出（退出码 137）"
        startedAt = LocalDateTime.of(2026, 12, 26, 19, 20)
        resolvedAt = resolved
    }

    /** 期望值用 Python 按两家文档的算法另外算出，不与实现共用代码。 */
    @Test
    fun signaturesFollowEachPlatform() {
        val notifier = AlertNotifier(json, "")
        val ding = notifier.request(setting("dingtalk", "https://oapi.dingtalk.com/robot/send?access_token=t", "SECdemo"), "告警", emptyList(), time)
        assertThat(ding.uri().rawQuery).isEqualTo("access_token=t&timestamp=1700000000123&sign=NhbevkDbYRW2yKX6TyqwoJP0bHe5xpu5AApi0R446wU%3D")
        assertThat(bodyOf(ding).at("/text/content").asText()).isEqualTo("告警")

        val feishu = bodyOf(notifier.request(setting("feishu", "https://open.feishu.cn/open-apis/bot/v2/hook/x", "demo"), "告警", emptyList(), time))
        assertThat(feishu["timestamp"].asText()).isEqualTo("1700000000")
        assertThat(feishu["sign"].asText()).isEqualTo("8oT2n3SMKFfEnDoiwer8BUM/SjKLwe9SqoEIHlhDTKo=")
        assertThat(feishu.at("/content/text").asText()).isEqualTo("告警")

        val unsigned = notifier.request(setting("dingtalk", "https://oapi.dingtalk.com/robot/send?access_token=t"), "告警", emptyList(), time)
        assertThat(unsigned.uri().rawQuery).isEqualTo("access_token=t")
        assertThat(bodyOf(notifier.request(setting("wecom", "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=k"), "告警", emptyList(), time))["msgtype"].asText()).isEqualTo("text")
    }

    @Test
    fun customAddressGetsTextAndStructuredRecords() {
        AlertNotifier(json, "").send(setting("webhook", "http://$address/hook"), "告警内容", listOf(record()))
        val body = json.readTree(received.single().second)
        assertThat(body["text"].asText()).isEqualTo("告警内容")
        assertThat(body.at("/alerts/0/target").asText()).isEqualTo("工作机")
        assertThat(body.at("/alerts/0/resolvedAt").isNull).isTrue()
    }

    /** 机器人拒收时仍返回 200，原因在内容里；错误说明里不能带推送地址。 */
    @Test
    fun rejectionsAreReportedWithoutLeakingTheAddress() {
        val notifier = AlertNotifier(json, "")
        reply = "{\"errcode\":93000,\"errmsg\":\"invalid webhook url\"}"
        assertThatThrownBy { notifier.send(setting("wecom", "http://$address/send?key=private-key"), "x") }
            .isInstanceOf(NoticeException::class.java).hasMessage("企业微信没有接受消息：invalid webhook url")
        reply = "{\"code\":19021,\"msg\":\"sign match fail\"}"
        assertThatThrownBy { notifier.send(setting("feishu", "http://$address/hook"), "x") }.hasMessageContaining("sign match fail")
        reply = "<html>"
        assertThatThrownBy { notifier.send(setting("dingtalk", "http://$address/send?a=b"), "x") }.hasMessageContaining("无法识别")
        status = 500
        assertThatThrownBy { notifier.send(setting("webhook", "http://$address/private-path"), "x") }.hasMessage("自定义地址返回错误状态 500")

        val closed = ServerSocket(0).use { it.localPort }
        assertThatThrownBy { notifier.send(setting("webhook", "http://127.0.0.1:$closed/private-path"), "x") }
            .hasMessageContaining("连不上").hasMessageNotContaining("private-path")
    }

    /** 本机代理软件的虚拟地址段会让容器直接连不上外网，这时改走代理；已经送到的不会重发。 */
    @Test
    fun proxyIsUsedOnlyWhenTheAddressCannotBeReached() {
        val notifier = AlertNotifier(json, address)
        val closed = ServerSocket(0).use { it.localPort }
        notifier.send(setting("webhook", "http://127.0.0.1:$closed/hook"), "x")
        assertThat(received.single().first).isEqualTo("http://127.0.0.1:$closed/hook")

        status = 500
        assertThatThrownBy { notifier.send(setting("webhook", "http://$address/direct"), "x") }.isInstanceOf(NoticeException::class.java)
        assertThat(received.map { it.first }).containsExactly("http://127.0.0.1:$closed/hook", "/direct")
    }

    @Test
    fun messageStaysWithinThePlatformLimit() {
        val text = AlertNotifier.textOf(listOf(record(), record(LocalDateTime.of(2026, 12, 26, 21, 25))))
        assertThat(text).startsWith("【GoldCage 告警】")
            .contains("● 桌面异常：工作机\n桌面容器已退出（退出码 137）\n开始于 12-26 19:20")
            .contains("○ 已恢复 · 桌面异常：工作机\n持续 2 小时 5 分钟，12-26 19:20 开始")

        val many = AlertNotifier.textOf(List(30) { record().apply { detail = "很长的原因".repeat(100) } })
        assertThat(many.toByteArray().size).isLessThanOrEqualTo(2000)
        assertThat(many).doesNotContain("\uFFFD")
    }

    private fun bodyOf(request: HttpRequest): JsonNode {
        val body = HttpResponse.BodySubscribers.ofString(Charsets.UTF_8)
        request.bodyPublisher().get().subscribe(object : Flow.Subscriber<ByteBuffer> {
            override fun onSubscribe(subscription: Flow.Subscription) = body.onSubscribe(subscription)
            override fun onNext(item: ByteBuffer) = body.onNext(listOf(item))
            override fun onError(throwable: Throwable) = body.onError(throwable)
            override fun onComplete() = body.onComplete()
        })
        return json.readTree(body.body.toCompletableFuture().get())
    }
}
