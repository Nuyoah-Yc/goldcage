package com.scaffold.admin

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus

@SpringBootTest(classes = [ScaffoldAdminApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiDocsTest {

    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Test
    fun docsAreAvailableWithoutLoginInDevelopment() {
        assertThat(restTemplate.getForEntity("/doc.html", String::class.java).statusCode).isEqualTo(HttpStatus.OK)

        val docs = restTemplate.exchange("/v3/api-docs", HttpMethod.GET, null, MAP_TYPE)
        assertThat(docs.statusCode).isEqualTo(HttpStatus.OK)
        assertThat((docs.body!!["paths"] as Map<*, *>).keys).contains("/api/auth/login", "/api/system/users", "/api/files")
    }

    /** 正式环境的默认配置：文档接口不存在，页面也不能匿名访问。 */
    @Nested
    @SpringBootTest(
        classes = [ScaffoldAdminApplication::class],
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = ["springdoc.api-docs.enabled=false"],
    )
    inner class Disabled {

        @Autowired
        private lateinit var restTemplate: TestRestTemplate

        @Test
        fun docsAreClosed() {
            for (path in listOf("/doc.html", "/v3/api-docs", "/swagger-ui/index.html")) {
                assertThat(restTemplate.exchange(path, HttpMethod.GET, null, MAP_TYPE).statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
            }
        }
    }
}
