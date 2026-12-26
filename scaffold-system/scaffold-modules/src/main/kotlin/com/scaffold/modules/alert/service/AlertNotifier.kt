package com.scaffold.modules.alert.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.modules.alert.domain.AlertChannel
import com.scaffold.modules.alert.domain.AlertRecord
import com.scaffold.modules.alert.domain.AlertSetting
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** 通知没有送达；[message] 可以直接展示给用户，不含推送地址。 */
class NoticeException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** 把告警发到群机器人或自定义地址。 */
@Component
class AlertNotifier(
    private val json: ObjectMapper,
    /** 直接连不上时改走的 HTTP 代理，形如 `主机:端口`。默认是 Docker Desktop 自带的代理，其他系统上没有这个名字，会自动跳过。 */
    @Value("\${scaffold.alert.proxy:http.docker.internal:3128}") private val proxy: String,
) {

    private val direct = client(null)

    /** 发送一条消息；[records] 只提供给自定义地址，方便对方程序处理。 */
    fun send(setting: AlertSetting, text: String, records: List<AlertRecord> = emptyList()) {
        val request = request(setting, text, records, Instant.now())
        val response = try {
            try {
                direct.send(request, HttpResponse.BodyHandlers.ofString())
            } catch (ex: IOException) {
                // 只在还没有连上时换代理重发，否则对方可能收到两遍
                if (ex !is ConnectException && ex !is HttpConnectTimeoutException) throw ex
                (viaProxy() ?: throw ex).use { it.send(request, HttpResponse.BodyHandlers.ofString()) }
            }
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
            throw NoticeException("发送被中断", ex)
        } catch (ex: IOException) {
            log.debug("告警推送失败", ex)
            throw NoticeException("连不上${setting.target.text}，请检查地址和网络", ex)
        }
        verify(setting.target, response)
    }

    private fun verify(channel: AlertChannel, response: HttpResponse<String>) {
        if (response.statusCode() !in 200..299) throw NoticeException("${channel.text}返回错误状态 ${response.statusCode()}")
        // 自定义地址的返回内容不可信也没有约定，只看状态码
        if (channel == AlertChannel.WEBHOOK) return
        val body: JsonNode? = runCatching { json.readTree(response.body()) }.getOrNull()
        val code = CODE_FIELDS.firstNotNullOfOrNull { name -> body?.get(name)?.takeIf { it.isNumber }?.asInt() }
        if (code == 0) return
        val reason = MESSAGE_FIELDS.firstNotNullOfOrNull { name -> body?.get(name)?.asText()?.takeIf { it.isNotBlank() } } ?: "返回内容无法识别"
        throw NoticeException("${channel.text}没有接受消息：${reason.take(150)}")
    }

    private fun viaProxy(): HttpClient? {
        val port = proxy.substringAfterLast(':', "").toIntOrNull() ?: return null
        val address = InetSocketAddress(proxy.substringBeforeLast(':'), port)
        return if (address.isUnresolved) null else client(ProxySelector.of(address))
    }

    private fun client(proxy: ProxySelector?): HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        // 不跟随跳转：推送地址不会跳转，避免把消息带到别处
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(proxy ?: HttpClient.Builder.NO_PROXY)
        .build()

    internal fun request(setting: AlertSetting, text: String, records: List<AlertRecord>, now: Instant): HttpRequest {
        var url = setting.url.orEmpty()
        val secret = setting.secret?.takeIf { it.isNotEmpty() }
        val body = when (setting.target) {
            AlertChannel.WECOM -> mapOf("msgtype" to "text", "text" to mapOf("content" to text))
            AlertChannel.DINGTALK -> {
                if (secret != null) {
                    val time = now.toEpochMilli()
                    url += "&timestamp=$time&sign=" + URLEncoder.encode(sign(key = secret, content = "$time\n$secret"), Charsets.UTF_8)
                }
                mapOf("msgtype" to "text", "text" to mapOf("content" to text))
            }
            AlertChannel.FEISHU -> {
                val time = now.epochSecond
                val signature = secret?.let { mapOf("timestamp" to "$time", "sign" to sign(key = "$time\n$it", content = "")) }.orEmpty()
                signature + mapOf("msg_type" to "text", "content" to mapOf("text" to text))
            }
            else -> mapOf("text" to text, "alerts" to records.map(::payload))
        }
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build()
    }

    private fun payload(record: AlertRecord): Map<String, Any?> = mapOf(
        "kind" to record.kind, "title" to record.title, "target" to record.target, "detail" to record.detail,
        "startedAt" to record.startedAt.toString(), "resolvedAt" to record.resolvedAt?.toString(),
    )

    private fun sign(key: String, content: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }
        return Base64.getEncoder().encodeToString(mac.doFinal(content.toByteArray()))
    }

    companion object {
        private val log = LoggerFactory.getLogger(AlertNotifier::class.java)
        private val CODE_FIELDS = listOf("errcode", "code", "StatusCode")
        private val MESSAGE_FIELDS = listOf("errmsg", "msg", "StatusMessage")
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

        /** 群机器人按关键词过滤时，可以用「告警」这两个字。 */
        private const val HEADER = "【GoldCage 告警】"

        /** 企业微信限制 2048 字节，其他平台更宽。 */
        private const val MAX_BYTES = 2000
        private const val MAX_ITEMS = 8

        fun textOf(records: List<AlertRecord>): String {
            val lines = records.take(MAX_ITEMS).map { record ->
                val resolved = record.resolvedAt
                if (resolved == null) {
                    "● ${record.title}：${record.target}\n${record.detail.take(160)}\n开始于 ${record.startedAt.format(TIME)}"
                } else {
                    "○ 已恢复 · ${record.title}：${record.target}\n持续 ${lasted(record.startedAt, resolved)}，${record.startedAt.format(TIME)} 开始"
                }
            }
            val more = if (records.size > MAX_ITEMS) listOf("另有 ${records.size - MAX_ITEMS} 条，请到「故障告警」查看") else emptyList()
            return shorten((listOf(HEADER) + lines + more).joinToString("\n\n"))
        }

        fun plain(text: String): String = "$HEADER\n\n$text"

        internal fun lasted(from: LocalDateTime, to: LocalDateTime): String {
            val minutes = Duration.between(from, to).toMinutes().coerceAtLeast(1)
            return when {
                minutes < 60 -> "$minutes 分钟"
                minutes < 1440 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
                else -> "${minutes / 1440} 天 ${minutes % 1440 / 60} 小时"
            }
        }

        /** 按字节截断，不会切断半个汉字。 */
        private fun shorten(text: String): String {
            if (text.toByteArray().size <= MAX_BYTES) return text
            var end = text.length
            while (text.substring(0, end).toByteArray().size > MAX_BYTES - 3) end = end * 9 / 10
            return text.substring(0, end).trimEnd() + "…"
        }
    }
}
