package com.scaffold.admin.controller

import com.scaffold.common.domain.R
import org.springframework.beans.factory.DisposableBean
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.sql.DataSource

/** 健康检查，不需要登录；容器的健康状态、登录页和外部监控都用它。 */
@RestController
@RequestMapping("/api")
class HealthController(private val dataSource: DataSource, private val redis: RedisConnectionFactory) : DisposableBean {

    private val threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("health-", 0).factory())
    private var probe: CompletableFuture<Unit>? = null
    private var startedAt = 0L

    /** status 为 UP 时返回 200；数据库或 Redis 连不上时为 DOWN，返回 503。time 为服务端当前时间 */
    @GetMapping("/health")
    fun health(): ResponseEntity<R<Map<String, Any>>> {
        val up = try {
            latestProbe().get(2, TimeUnit.SECONDS)
            true
        } catch (_: ExecutionException) {
            false
        } catch (_: TimeoutException) {
            false
        }
        val body = mapOf("status" to if (up) "UP" else "DOWN", "time" to OffsetDateTime.now().toString())
        return if (up) ResponseEntity.ok(R.success(body))
        else ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(R.success<Map<String, Any>>(body).copy(code = 503, message = "数据库或 Redis 连不上"))
    }

    /** 这个接口谁都能访问：两秒内的请求共用一次检查，上一次还没结束也不再新开，不会被用来占满数据库连接。 */
    @Synchronized
    private fun latestProbe(): CompletableFuture<Unit> {
        val current = probe
        if (current != null && (!current.isDone || System.nanoTime() - startedAt < TimeUnit.SECONDS.toNanos(2))) return current
        startedAt = System.nanoTime()
        return CompletableFuture.supplyAsync({
            dataSource.connection.use { check(it.isValid(2)) { "数据库连接无效" } }
            redis.connection.use { it.ping() }
            Unit
        }, threads).also { probe = it }
    }

    override fun destroy() {
        threads.shutdownNow()
    }
}
