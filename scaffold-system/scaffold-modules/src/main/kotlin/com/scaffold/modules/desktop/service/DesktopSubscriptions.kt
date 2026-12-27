package com.scaffold.modules.desktop.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.common.exception.BusinessException
import com.scaffold.modules.desktop.domain.BLOCKED_NODE
import com.scaffold.modules.desktop.domain.SubscriptionView
import com.scaffold.modules.desktop.domain.nodeHosts
import com.scaffold.modules.desktop.domain.subscriptionFailure
import com.scaffold.modules.desktop.domain.subscriptionOf
import com.scaffold.modules.desktop.domain.subscriptionProblem
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.ContainerFile
import com.scaffold.modules.desktop.engine.EngineException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 桌面的订阅：下载、解析、测速和连接节点都由代理容器里的 mihomo 完成，这里只负责查看状态和下达操作。
 * mihomo 的接口只监听容器自己的 127.0.0.1，后端也不在桌面的网络里，所以用在容器内执行命令的方式访问。
 */
@Component
class DesktopSubscriptions(
    private val engine: ContainerEngine,
    private val specs: DesktopSpecs,
    private val monitor: DesktopMonitor,
    @Value("\${scaffold.desktop.node-test-timeout:12s}") private val testTimeout: Duration,
) : DisposableBean {

    private val json = ObjectMapper()
    private val threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("desktop-subscription-", 0).factory())

    /** 每次试读都要启动一个容器，限制同时进行的数量。 */
    private val previews = Semaphore(MAX_PREVIEWS)

    /** 一个代理容器最近核对过的订阅内容，没有变化时不必重新解析。 */
    private class HostCheck {
        val lock = ReentrantLock()
        var digest: Int? = null
    }

    private val hostChecks = ConcurrentHashMap<String, HostCheck>()

    // ── 正在运行的桌面 ──

    /** [wanted] 为用户选定的节点，为空表示自动选择。 */
    fun read(container: String, wanted: String?): SubscriptionView {
        val selected = selected(container)
        val current = if (selected == AUTO_GROUP) get(container, "/proxies/$AUTO_GROUP").path("now").asText() else selected
        val view = subscriptionOf(provider(container), current.takeUnless { it.isEmpty() || it == BLOCKED_NODE })
        return view.copy(problem = subscriptionProblem(view, wanted, selected.takeUnless { it == AUTO_GROUP }, Instant.now()))
    }

    /** 重新测试全部节点的延迟。一个新结果也没有等到时报错，不把上次的延迟当成这次的。 */
    fun test(container: String, wanted: String?): SubscriptionView {
        val before = testedAt(container)
        // 有连不上的节点时要很久才返回，只管触发，再看哪些节点有了新的结果
        call(container, "GET", "$PROVIDER_PATH/healthcheck", wait = Duration.ofSeconds(1))
        val untested = awaitTests(container, before)
        val view = read(container, wanted)
        if (untested > 0 && untested >= view.nodes.size) throw EngineException("测速没有完成，请稍后再试")
        return view.copy(untested = untested)
    }

    /** 重新下载订阅；下载失败时继续使用原来的节点。[onDownloaded] 在下载成功后、测速之前执行，用来重新选定节点。 */
    fun refresh(container: String, wanted: String?, onDownloaded: () -> Unit): SubscriptionView {
        download(container)
        syncHosts(container)
        onDownloaded()
        awaitTests(container, emptyMap())
        return read(container, wanted)
    }

    /**
     * 有些机场的节点地址只是代号，要按订阅自带的 hosts 换成真正的服务器，而 mihomo 读取订阅时只取节点。
     * 把节点用得到的几条写进代理的配置并重新加载，选定的节点不变；返回是否有改动。
     * 订阅会自动更新，所以除了下载之后，定期检查时也要核对。
     */
    fun syncHosts(container: String): Boolean {
        val check = hostChecks.computeIfAbsent(container) { HostCheck() }
        check.lock.withLock {
            val subscription = engine.readFile(container, SUBSCRIPTION_PATH) ?: return false
            val digest = subscription.contentHashCode()
            if (check.digest == digest) return false
            val config = engine.readFile(container, MIHOMO_CONFIG_PATH)?.toString(Charsets.UTF_8) ?: return false
            val next = specs.withHosts(config, nodeHosts(subscription.toString(Charsets.UTF_8)))
            val changed = next != config && reload(container, next)
            check.digest = digest
            return changed
        }
    }

    /** 代理容器删除后不再需要的记录。 */
    fun forget(container: String) {
        hostChecks.remove(container)
    }

    /** 配置里有订阅链接，所以写成文件，不放在命令的参数里。mihomo 接受之后才替换原来的配置，写坏了也不影响它下次启动。 */
    private fun reload(container: String, config: String): Boolean {
        engine.writeFiles(container, listOf(ContainerFile(NEXT_CONFIG_PATH, config, 0b110_000_000)))
        val reply = call(container, "PUT", "/configs", json.writeValueAsString(mapOf("path" to NEXT_CONFIG_PATH)), wait = RELOAD_TIMEOUT) ?: throw EngineException(NO_RESPONSE)
        val accepted = reply.status == 204
        engine.exec(container, if (accepted) listOf("mv", "-f", NEXT_CONFIG_PATH, MIHOMO_CONFIG_PATH) else listOf("rm", "-f", NEXT_CONFIG_PATH))
        if (!accepted) log.warn("mihomo 没有接受订阅自带的地址对照表，继续使用原来的配置")
        return accepted
    }

    /** 代理现在用的是不是 [node]，为空表示自动选择。 */
    fun uses(container: String, node: String?): Boolean = selected(container) == (node ?: AUTO_GROUP)

    /** 让代理使用 [node]，为空表示自动选择。节点不在订阅里时断网并返回 false：用户选定了节点，就不能悄悄用别的。 */
    fun use(container: String, node: String?): Boolean {
        if (select(container, node)) return true
        if (selected(container) != BLOCKED_NODE) select(container, BLOCKED_NODE)
        return false
    }

    /** 切换节点，立即生效，[node] 为空表示自动选择；节点不在订阅里时返回 false，仍使用原来的节点。 */
    fun select(container: String, node: String?): Boolean {
        val reply = call(container, "PUT", "/proxies/$NODE_GROUP", json.writeValueAsString(mapOf("name" to (node ?: AUTO_GROUP))))
        return when (reply?.status) {
            204 -> true
            400 -> false
            else -> throw EngineException(NO_RESPONSE)
        }
    }

    /** 代理启动后等待读到节点；下载不了订阅时到时间就返回 false，之后 mihomo 会自己重试。[onWait] 在等待期间反复调用，可以抛出异常中止。 */
    fun awaitNodes(container: String, timeout: Duration, onWait: () -> Unit = {}): Boolean = poll(timeout, onWait) { hasNodes(container) }

    fun hasNodes(container: String): Boolean = !provider(container).path("proxies").isEmpty

    // ── 保存之前 ──

    /** 用临时容器读取 [url] 里的节点并测速。整个过程要赶在网页请求超时（一分钟）之前结束。 */
    fun preview(url: String): SubscriptionView {
        if (!previews.tryAcquire()) throw BusinessException("同时读取订阅的人太多，请稍后再试")
        try {
            val id = engine.create(specs.probe(url, localImage()))
            try {
                engine.start(id)
                if (!poll(START_TIMEOUT) { call(id, "GET", "/version")?.status == 200 }) throw EngineException("订阅代理没有响应，请稍后再试")
                // mihomo 启动时会自己下载一次，但失败时不说明原因，只能再主动下载一次
                if (!awaitNodes(id, FIRST_DOWNLOAD)) download(id)
                syncHosts(id)
                awaitTests(id, emptyMap())
                val view = subscriptionOf(provider(id))
                return view.copy(problem = subscriptionProblem(view, null, null, Instant.now()))
            } finally {
                forget(id)
                engine.remove(id)
            }
        } finally {
            previews.release()
        }
    }

    private class Pull(val image: String) {
        @Volatile
        var percent = 0
        lateinit var task: Future<*>
    }

    private var pull: Pull? = null

    /** 第一次使用时要先下载镜像。多人同时读取只下载一次；没能很快完成时先返回，下载在后台继续。 */
    private fun localImage(): String {
        val image = monitor.proxyImage()
        if (engine.imageId(image) != null) return image
        val current = synchronized(this) {
            pull?.takeIf { it.image == image && !it.task.isDone } ?: Pull(image).also { next ->
                next.task = threads.submit(Callable { engine.pull(image) { next.percent = it } })
                pull = next
            }
        }
        try {
            current.task.get(PULL_WAIT.toMillis(), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            throw BusinessException("第一次使用订阅，正在下载所需的镜像（${current.percent}%），请过一会儿再试")
        } catch (ex: ExecutionException) {
            throw ex.cause ?: ex
        }
        return image
    }

    /** 后端在试读途中退出时，临时容器会一直留着。 */
    @EventListener(ApplicationReadyEvent::class)
    fun removeLeftovers() {
        threads.execute {
            try {
                engine.list(mapOf(LABEL_PROBE to null)).forEach { engine.remove(it.id) }
            } catch (ex: EngineException) {
                log.debug("跳过清理试读订阅的容器：{}", ex.message)
            }
        }
    }

    // ── mihomo 接口 ──

    private class Reply(val status: Int, val body: String)

    private fun selected(container: String): String = get(container, "/proxies/$NODE_GROUP").path("now").asText()

    private fun provider(container: String): JsonNode = get(container, PROVIDER_PATH)

    private fun download(container: String) {
        val reply = call(container, "PUT", PROVIDER_PATH, wait = DOWNLOAD_TIMEOUT)
        if (reply?.status == 204) return
        val message = reply?.let { runCatching { json.readTree(it.body).path("message").asText() }.getOrNull() }
        throw EngineException(subscriptionFailure(message))
    }

    /** 每个节点最近一次测速的时间；还没有测过的为空。 */
    private fun testedAt(container: String): Map<String, String?> =
        provider(container).path("proxies").associate { node -> node.path("name").asText() to node.path("history").lastOrNull()?.path("time")?.asText() }

    /** 等到每个节点都有比 [before] 更新的结果；节点很多又有不少连不上时，到时间就先返回。返回还没有新结果的节点数。 */
    private fun awaitTests(container: String, before: Map<String, String?>): Int {
        var untested = 0
        poll(testTimeout) {
            untested = testedAt(container).count { (name, time) -> time == null || time == before[name] }
            untested == 0
        }
        return untested
    }

    private fun poll(timeout: Duration, onWait: () -> Unit = {}, done: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            onWait()
            if (done()) return true
            if (System.nanoTime() > deadline) return false
            Thread.sleep(POLL_INTERVAL)
        }
    }

    private fun get(container: String, path: String): JsonNode {
        val reply = call(container, "GET", path)
        if (reply?.status != 200) throw EngineException(NO_RESPONSE)
        return json.readTree(reply.body)
    }

    /** 镜像里只有 busybox，它的 wget 不能发送 PUT，所以直接用 nc。没有响应或超过 [wait] 时返回 null。 */
    private fun call(container: String, method: String, path: String, body: String = "", wait: Duration = Duration.ofSeconds(5)): Reply? {
        val command = listOf("sh", "-c", REQUEST, "sh", method, path, body.toByteArray().size.toString(), body, wait.toSeconds().toString())
        val text = engine.exec(container, command, timeout = wait.plusSeconds(5)).text
        val status = text.substringBefore('\r').split(' ').getOrNull(1)?.toIntOrNull() ?: return null
        return Reply(status, text.substringAfter("\r\n\r\n", ""))
    }

    override fun destroy() {
        threads.shutdownNow()
    }

    private companion object {
        val log = LoggerFactory.getLogger(DesktopSubscriptions::class.java)
        const val PROVIDER_PATH = "/providers/proxies/$SUBSCRIPTION"
        const val NO_RESPONSE = "订阅代理没有响应，请重启桌面"

        /** 等待 mihomo 接受的新配置；要和正式的配置在同一个目录，mihomo 不读取别处的文件。 */
        const val NEXT_CONFIG_PATH = "$MIHOMO_CONFIG_PATH.next"
        const val MAX_PREVIEWS = 3
        val POLL_INTERVAL: Duration = Duration.ofMillis(300)
        val PULL_WAIT: Duration = Duration.ofSeconds(15)
        val START_TIMEOUT: Duration = Duration.ofSeconds(8)
        val FIRST_DOWNLOAD: Duration = Duration.ofSeconds(3)
        val DOWNLOAD_TIMEOUT: Duration = Duration.ofSeconds(15)
        val RELOAD_TIMEOUT: Duration = Duration.ofSeconds(10)

        /** 用 HTTP/1.0，响应结束后对方会断开连接，正文也不分块。nc 自带的 -w 只限制建立连接的时间，所以另用 timeout。 */
        const val REQUEST = "printf '%s %s HTTP/1.0\\r\\nHost: localhost\\r\\nContent-Type: application/json\\r\\nContent-Length: %s\\r\\n\\r\\n%s' " +
            "\"\$1\" \"\$2\" \"\$3\" \"\$4\" | timeout \"\$5\" nc 127.0.0.1 $PROXY_API_PORT"
    }
}
