package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HealthControllerTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Test
    fun healthEndpointReturnsUnifiedUpResponseWithoutAuthentication() {
        val response = restTemplate.exchange("/api/health", HttpMethod.GET, null, MAP_TYPE)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).containsEntry("code", 200)
        assertThat(response.body).containsEntry("message", "操作成功")
        assertThat(dataOf(response.body)).containsEntry("status", "UP")
    }
}
