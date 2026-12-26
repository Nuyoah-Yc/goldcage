package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus

@SpringBootTest(
    classes = [ScaffoldAdminApplication::class, TestSecurityConfig::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
)
class FrameworkHttpBehaviorTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Test
    fun responseContainsTraceIdInHeaderAndBody() {
        val response = restTemplate.exchange("/api/health", HttpMethod.GET, null, MAP_TYPE)

        val headerTraceId = response.headers.getFirst("X-Trace-Id")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(headerTraceId).isNotBlank()
        assertThat(response.body).containsEntry("traceId", headerTraceId)
    }

    @Test
    fun businessExceptionReturnsUnifiedErrorResponse() {
        val response = restTemplate.exchange("/api/test/business-error", HttpMethod.GET, null, MAP_TYPE)

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body).containsEntry("code", 400)
        assertThat(response.body).containsEntry("message", "业务规则不允许该操作")
        assertThat(response.body!!["traceId"]).isNotNull()
    }
}
