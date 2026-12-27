package com.scaffold.admin

import com.fasterxml.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** 模拟订阅代理：机场只有一个，各个代理容器各自保存下载到的节点和选定的节点。回复的格式取自真实的 mihomo。 */
class FakeMihomo {

    /** 机场提供的节点：名称 → 延迟，为空表示连不上。 */
    @Volatile
    var nodes: Map<String, Int?> = NODES

    /** 不为空时，下载订阅以此原因失败。 */
    @Volatile
    var downloadFailure: String? = null

    /** 重新测速时一直没有结果的节点。 */
    @Volatile
    var stuck: Set<String> = emptySet()

    private class State(var nodes: List<String> = emptyList(), var selected: String = "REJECT", val testedAt: MutableMap<String, Instant> = ConcurrentHashMap())

    private val json = ObjectMapper()
    private val clock = AtomicLong()
    private val states = ConcurrentHashMap<String, State>()

    fun reset() {
        nodes = NODES
        downloadFailure = null
        stuck = emptySet()
        states.clear()
    }

    /** mihomo 自己定时重新下载订阅，后端没有参与。 */
    fun downloadAgain() = states.values.forEach(::download)

    fun start(container: String) {
        val state = states.computeIfAbsent(container) { State() }
        if (downloadFailure == null) download(state)
    }

    /** [command] 为后端在容器内执行的命令，后面依次是方法、路径、长度、正文和等待时间。 */
    fun exec(container: String, command: List<String>): String {
        val state = states[container] ?: return ""
        val (method, path) = command.drop(4)
        return when {
            path == "/version" -> reply(200, mapOf("version" to "test"))
            method == "PUT" && path == PROVIDER -> downloadFailure?.let { reply(503, mapOf("message" to it)) } ?: reply(204).also { download(state) }
            path == PROVIDER -> reply(200, provider(state))
            path == "$PROVIDER/healthcheck" -> "".also { test(state, state.nodes - stuck) }
            method == "PUT" -> {
                val name = json.readTree(command[7])["name"].asText()
                if (name !in BUILT_IN && name !in state.nodes) reply(400, mapOf("message" to "Selector update error: not found")) else reply(204).also { state.selected = name }
            }
            // 选定的节点消失后用组里的第一个，也就是 REJECT；仍记得选的是哪个，节点回来后自动恢复
            path == "/proxies/GOLDCAGE" -> reply(200, mapOf("now" to state.selected.takeIf { it in BUILT_IN || it in state.nodes }.let { it ?: "REJECT" }))
            path == "/proxies/AUTO" -> reply(200, mapOf("now" to (state.nodes.filter { nodes[it] != null }.minByOrNull { nodes[it]!! } ?: state.nodes.firstOrNull() ?: "REJECT")))
            else -> reply(404, mapOf("message" to "Resource not found"))
        }
    }

    private fun download(state: State) {
        state.nodes = nodes.keys.toList()
        test(state, state.nodes)
    }

    private fun test(state: State, names: List<String>) {
        val time = now()
        names.forEach { state.testedAt[it] = time }
    }

    private fun provider(state: State) = mapOf(
        "updatedAt" to if (state.nodes.isEmpty()) "0001-01-01T00:00:00Z" else "2026-12-26T00:00:00Z",
        "subscriptionInfo" to mapOf("Upload" to 1, "Download" to 2, "Total" to 100, "Expire" to 4102444800),
        "proxies" to state.nodes.map { mapOf("name" to it, "type" to "Vless", "history" to listOf(mapOf("time" to "${state.testedAt[it]}", "delay" to (nodes[it] ?: 0)))) },
    )

    /** 每次都不同，后端据此判断哪些节点有了新的结果。 */
    private fun now() = Instant.ofEpochSecond(clock.incrementAndGet())

    private fun reply(status: Int, body: Any? = null) =
        "HTTP/1.0 $status X\r\nContent-Type: application/json\r\n\r\n${body?.let(json::writeValueAsString).orEmpty()}"

    private companion object {
        const val PROVIDER = "/providers/proxies/subscription"
        val BUILT_IN = setOf("REJECT", "AUTO")
        val NODES = mapOf("🇭🇰 香港 01" to 80, "日本 02" to 120, "断开" to null)
    }
}
