package com.scaffold.modules.desktop

import com.scaffold.modules.desktop.engine.DockerContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/** 拉取镜像时，Docker 先返回成功状态再逐行报告进度，下载中的错误只出现在进度里。用本机的模拟接口验证。 */
class DockerPullTest {

    private var progress = ""
    private var delay = 0L
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { body ->
                body.write("{\"status\":\"Pulling from library/redis\",\"id\":\"7-alpine\"}\n".toByteArray())
                body.flush()
                Thread.sleep(delay)
                body.write(progress.toByteArray())
            }
        }
        start()
    }
    private val engine = DockerContainerEngine("tcp://127.0.0.1:${server.address.port}")

    @AfterEach
    fun close() {
        engine.destroy()
        server.stop(0)
    }

    @Test
    fun errorsReportedDuringTheDownloadAreNotIgnored() {
        progress = """{"errorDetail":{"message":"toomanyrequests: You have reached your unauthenticated pull rate limit."},"error":"toomanyrequests"}"""
        assertThatThrownBy { engine.pull("redis:7-alpine") {} }.isInstanceOf(EngineException::class.java)
            .hasMessageContaining("redis:7-alpine").hasMessageContaining("限制了匿名下载次数")

        progress = """{"errorDetail":{"message":"unexpected EOF"},"error":"unexpected EOF"}"""
        assertThatThrownBy { engine.pull("redis:7-alpine") {} }.hasMessageContaining("unexpected EOF")
    }

    @Test
    fun slowDownloadsAreWaitedForInsteadOfBeingCutOff() {
        delay = 2500
        progress = """{"status":"Status: Downloaded newer image for redis:7-alpine"}"""
        val reports = AtomicInteger()
        val started = System.nanoTime()
        engine.pull("redis:7-alpine") { reports.incrementAndGet() }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThan(Duration.ofMillis(delay))
        assertThat(reports.get()).isGreaterThanOrEqualTo(2)

        // 调用方在回报进度时抛出异常可以中止下载
        assertThatThrownBy { engine.pull("redis:7-alpine") { error("取消") } }.hasMessageContaining("取消")
    }
}
