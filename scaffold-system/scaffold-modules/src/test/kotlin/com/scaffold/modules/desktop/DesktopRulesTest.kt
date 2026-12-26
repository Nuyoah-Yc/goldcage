package com.scaffold.modules.desktop

import com.scaffold.common.exception.BusinessException
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.service.DesktopRules
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class DesktopRulesTest {

    @Test
    fun acceptsAValidConfiguration() {
        assertThatCode { DesktopRules.validate(sampleInstance()) }.doesNotThrowAnyException()
    }

    @Test
    fun generatedValuesPassTheirOwnRules() {
        repeat(50) {
            val row = sampleInstance().apply {
                hostname = DesktopRules.randomHostname()
                loginPassword = DesktopRules.randomPassword()
            }
            assertThatCode { DesktopRules.validate(row) }.doesNotThrowAnyException()
            assertThat(DesktopRules.randomKey()).matches("[0-9a-f]{12}")
        }
    }

    @Test
    fun absentFieldsKeepTheirValuesAndBlankTextClearsOptionalOnes() {
        val row = sampleInstance().apply { remark = "原备注"; proxyUsername = "u"; proxyPassword = "p"; httpsPort = 3443; cpuLimit = BigDecimal(2) }

        DesktopRules.merge(row, DesktopWriteRequest(memoryMb = 4096))
        assertThat(row.memoryMb).isEqualTo(4096)
        assertThat(listOf(row.remark, row.proxyUsername, row.proxyPassword, row.httpsPort)).containsExactly("原备注", "u", "p", 3443)

        // 密码、主机名留空表示不变；备注、代理账号留空表示清空；端口和 CPU 用 0 清空
        DesktopRules.merge(row, DesktopWriteRequest(remark = " ", proxyUsername = "", proxyPassword = "", loginPassword = "", hostname = "", httpsPort = 0, cpuLimit = BigDecimal.ZERO))
        assertThat(listOf(row.remark, row.proxyUsername, row.proxyPassword, row.httpsPort, row.cpuLimit)).containsOnlyNulls()
        assertThat(row.loginPassword).isEqualTo("sample-password-0001")
        assertThat(row.hostname).isEqualTo("sample-pc")
    }

    @Test
    fun rejectsInvalidFields() {
        val cases = mapOf<String, DesktopInstance.() -> Unit>(
            "名称" to { instanceName = "" },
            "主机名" to { hostname = "-bad" },
            "时区" to { timezone = "Mars/Olympus" },
            "缩放" to { scale = 3 },
            "内存" to { memoryMb = 512 },
            "CPU" to { cpuLimit = BigDecimal("0.1") },
            "网页端口" to { httpPort = 80 },
            "HTTPS 端口" to { httpsPort = httpPort },
            "登录密码" to { loginPassword = "too-short" },
            "登录账号" to { loginUser = "a:b" },
            "代理地址" to { proxyHost = "bad host" },
            "代理端口" to { proxyPort = 0 },
            "代理类型" to { proxyType = "vmess" },
            "来源" to { allowedOrigins = "javascript:alert(1)" },
            "重复" to { codeSource = homeSource },
        )
        for ((label, change) in cases) {
            assertThatThrownBy { DesktopRules.validate(sampleInstance().apply(change)) }.describedAs(label).isInstanceOf(BusinessException::class.java)
        }
        assertThatCode { DesktopRules.validate(sampleInstance().apply { proxyType = ProxyType.DIRECT; proxyHost = null; proxyPort = null }) }.doesNotThrowAnyException()
    }

    @Test
    fun hostDirectoriesMustBeAbsoluteAndHarmless() {
        for (path in listOf("D:/desktop/data", "/srv/desktop", "desktop_config_1")) {
            assertThatCode { DesktopRules.validate(sampleInstance().apply { homeSource = path }) }.describedAs(path).doesNotThrowAnyException()
        }
        val bad = listOf(
            "D:/", "/", "./data", "data/sub", "/var/run/docker.sock", "/var/run", "/etc", "/etc/ssl", "C:/Users/me/.ssh", "/home/me/.SSH/keys",
            "D:/a/../../b", "/proc/1", "C:/a|b",
        )
        for (path in bad) {
            assertThatThrownBy { DesktopRules.validate(sampleInstance().apply { homeSource = path }) }.describedAs(path).isInstanceOf(BusinessException::class.java)
        }
    }

    @Test
    fun normalizesPathsAndLoopbackProxies() {
        assertThat(DesktopRules.normalizeSource("D:\\desktop\\data\\")).isEqualTo("D:/desktop/data")
        assertThat(DesktopRules.normalizeSource("/run/desktop/mnt/host/d/desktop/data")).isEqualTo("D:/desktop/data")
        assertThat(DesktopRules.normalizeSource("desktop_config")).isEqualTo("desktop_config")
        assertThat(DesktopRules.normalizeProxyHost(" 127.0.0.1 ")).isEqualTo("host.docker.internal")
        assertThat(DesktopRules.normalizeProxyHost("LOCALHOST")).isEqualTo("host.docker.internal")
        assertThat(DesktopRules.normalizeProxyHost("192.168.1.10")).isEqualTo("192.168.1.10")
    }
}

fun sampleInstance() = DesktopInstance().apply {
    id = 1
    instanceKey = "0123456789ab"
    instanceName = "示例桌面"
    image = "goldcage-desktop:3"
    hostname = "sample-pc"
    timezone = "America/New_York"
    memoryMb = 6144
    httpPort = 3100
    loginPassword = "sample-password-0001"
    proxyHost = "host.docker.internal"
    proxyPort = 7890
    homeSource = "desktop_config_x"
    skillsSource = "desktop_skills_x"
    desktopSource = "desktop_files_x"
    downloadsSource = "desktop_downloads_x"
    codeSource = "desktop_code_x"
}
