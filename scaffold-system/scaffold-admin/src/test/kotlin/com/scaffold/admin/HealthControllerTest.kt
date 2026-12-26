package com.scaffold.admin

import com.scaffold.admin.controller.HealthController
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.CountDownLatch
import javax.sql.DataSource

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HealthControllerTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var redis: RedisConnectionFactory

    @Test
    fun healthEndpointReturnsUnifiedUpResponseWithoutAuthentication() {
        val response = restTemplate.exchange("/api/health", HttpMethod.GET, null, MAP_TYPE)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).containsEntry("code", 200)
        assertThat(response.body).containsEntry("message", "操作成功")
        assertThat(dataOf(response.body)).containsEntry("status", "UP")
    }

    @Test
    fun brokenDatabaseIsReportedAsDown() {
        val source = mock(DataSource::class.java)
        `when`(source.connection).thenThrow(SQLException("连不上"))
        val controller = HealthController(source, redis)

        repeat(3) {
            val response = controller.health()
            assertThat(response.statusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
            assertThat(response.body!!.code).isEqualTo(503)
            assertThat(response.body!!.data).containsEntry("status", "DOWN")
        }
        // 这个接口不需要登录，短时间内的请求共用一次检查
        verify(source, times(1)).connection
        controller.destroy()
    }

    /** 数据库没有响应时也要按时给出结果，并且不会越积越多。 */
    @Test
    fun hangingDatabaseDoesNotBlockTheAnswer() {
        val release = CountDownLatch(1)
        val source = mock(DataSource::class.java)
        `when`(source.connection).thenAnswer { release.await(); mock(Connection::class.java) }
        val controller = HealthController(source, redis)

        val started = System.nanoTime()
        assertThat(controller.health().statusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
        assertThat(controller.health().statusCode).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
        assertThat(System.nanoTime() - started).isLessThan(6_000_000_000)
        verify(source, times(1)).connection
        release.countDown()
        controller.destroy()
    }
}
