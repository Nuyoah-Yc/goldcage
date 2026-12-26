package com.scaffold.framework.audit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class ClientInfoTest {

    @Test
    fun ipIgnoresForwardedForAndPrefersRealIpFromProxy() {
        assertThat(ClientInfo.ipOf(request("X-Forwarded-For" to "9.9.9.9"))).isEqualTo("10.0.0.8")
        assertThat(ClientInfo.ipOf(request("X-Forwarded-For" to "9.9.9.9", "X-Real-IP" to "1.2.3.4"))).isEqualTo("1.2.3.4")
    }

    @Test
    fun ipIsTruncatedToColumnLength() {
        assertThat(ClientInfo.ipOf(request("X-Real-IP" to "9".repeat(80)))).hasSize(64)
    }

    @Test
    fun userAgentIsParsedIntoBrowserAndSystem() {
        val cases = mapOf(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.2903.70" to
                ("Edge 131" to "Windows"),
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15" to
                ("Safari 18" to "macOS"),
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1" to
                ("Chrome 131" to "iOS"),
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36" to
                ("Chrome 131" to "Android"),
            "curl/8.7.1" to (null to null),
        )
        for ((userAgent, expected) in cases) {
            val client = ClientInfo.of(request("User-Agent" to userAgent))
            assertThat(client.browser to client.os).describedAs(userAgent).isEqualTo(expected)
        }
    }

    private fun request(vararg headers: Pair<String, String>) = MockHttpServletRequest().apply {
        remoteAddr = "10.0.0.8"
        headers.forEach { (name, value) -> addHeader(name, value) }
    }
}
