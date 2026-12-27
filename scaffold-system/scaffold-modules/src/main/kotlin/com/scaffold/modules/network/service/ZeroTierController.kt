package com.scaffold.modules.network.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** 虚拟网络服务没有响应，或拒绝了请求；[message] 可以直接展示给用户。 */
class ControllerException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * ZeroTier 控制器的接口，即 `compose.admin.yaml` 里的 zerotier 服务。网络和设备都保存在控制器里，后台不另存一份。
 * 修改时只传要改的字段，但 `routes` 这类数组会整体替换。
 */
@Component
class ZeroTierController(
    private val json: ObjectMapper,
    @Value("\${scaffold.network.controller-url}") private val url: String,
    /** 控制器首次启动时生成的访问令牌，两边共用一个数据卷。 */
    @Value("\${scaffold.network.token-file}") private val tokenFile: String,
) {

    private val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2))
        // 控制器就在旁边，不能被全局代理设置带走
        .proxy(HttpClient.Builder.NO_PROXY).build()

    /** 控制器自己的状态：address、version、online。 */
    fun status(): JsonNode = need("GET", "/status")

    /** 最近几分钟内和控制器通信过的设备。 */
    fun peers(): List<JsonNode> = need("GET", "/peer").filter { it.path("role").asText() == "LEAF" }

    fun networks(): List<JsonNode> = need("GET", "/controller/network").mapNotNull { network(it.asText()) }

    fun network(id: String): JsonNode? = call("GET", "/controller/network/$id")

    /** 网络 ID 的前 10 位是控制器自己的地址，后 6 位由控制器随机生成。 */
    fun createNetwork(settings: Map<String, Any?>): JsonNode = need("POST", "/controller/network/${status().path("address").asText()}______", settings)

    fun updateNetwork(id: String, settings: Map<String, Any?>): JsonNode = need("POST", "/controller/network/$id", settings)

    /** 连同其中的全部设备一起删除；不存在时不报错。 */
    fun deleteNetwork(id: String) {
        call("DELETE", "/controller/network/$id")
    }

    fun members(networkId: String): List<JsonNode> =
        call("GET", "/controller/network/$networkId/member")?.fieldNames()?.asSequence()?.mapNotNull { member(networkId, it) }?.toList().orEmpty()

    fun member(networkId: String, id: String): JsonNode? = call("GET", "/controller/network/$networkId/member/$id")

    /** 设备还没有加入过也可以提前写入。 */
    fun saveMember(networkId: String, id: String, settings: Map<String, Any?>): JsonNode =
        need("POST", "/controller/network/$networkId/member/$id", settings)

    /** 不存在时不报错。 */
    fun deleteMember(networkId: String, id: String) {
        call("DELETE", "/controller/network/$networkId/member/$id")
    }

    private fun need(method: String, path: String, body: Any? = null): JsonNode =
        call(method, path, body) ?: throw ControllerException("虚拟网络服务没有这个接口，请确认使用的是带控制器的镜像")

    /** 返回内容；对象不存在（404）时为 null。 */
    private fun call(method: String, path: String, body: Any? = null): JsonNode? {
        val payload = body?.let { HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(it)) } ?: HttpRequest.BodyPublishers.noBody()
        val request = HttpRequest.newBuilder(URI(url.trimEnd('/') + path)).timeout(Duration.ofSeconds(5)).header("X-ZT1-Auth", token()).method(method, payload).build()
        try {
            val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
            return when (response.statusCode()) {
                200 -> json.readTree(response.body())
                404 -> null
                401, 403 -> throw ControllerException("虚拟网络服务拒绝了后台的访问，请检查令牌和 ZT_ALLOW_MANAGEMENT_FROM")
                else -> throw ControllerException("虚拟网络服务返回错误状态 ${response.statusCode()}")
            }
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
            throw ControllerException("请求被中断", ex)
        } catch (ex: IOException) {
            log.debug("控制器请求失败：{} {}", method, path, ex)
            throw ControllerException("连不上虚拟网络服务，请确认 zerotier 容器在运行", ex)
        }
    }

    /** 每次都读文件：控制器可能比后端晚启动，重建后令牌也会变。 */
    private fun token(): String {
        val text = if (tokenFile.isBlank()) null else runCatching { Files.readString(Path.of(tokenFile)).trim() }.getOrNull()
        return text?.ifEmpty { null } ?: throw ControllerException("虚拟网络服务还没有启用。请在项目目录运行 docker compose -f compose.admin.yaml up -d --wait zerotier，然后重试")
    }

    private companion object {
        val log = LoggerFactory.getLogger(ZeroTierController::class.java)
    }
}
