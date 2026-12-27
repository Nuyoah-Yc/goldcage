package com.scaffold.modules.desktop

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.common.exception.BusinessException
import com.scaffold.modules.desktop.domain.DesktopHardware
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
    fun hardwareAcceptsOnlyBoundedSingleLineFieldsAndCanBeRemoved() {
        val row = sampleInstance()
        val json = jacksonObjectMapper()
        val hw = DesktopHardware("Lab CPU", 6, 2, "  Lab SSD  ", 512, "", "Lab", "Board A", logicalProcessors = 10,
            memoryMb = 16384, networkAdapters = listOf("Ethernet"), monitors = listOf("Monitor"), gpuModels = listOf("GPU"))
        DesktopRules.merge(row, DesktopWriteRequest(hardwareKey = " Lab "))
        assertThat(row.hardwareKey).isEqualTo("lab")
        assertThatThrownBy { DesktopRules.hardwareConfig(row) }.isInstanceOf(BusinessException::class.java)
        row.hardwareJson = json.writeValueAsString(hw)
        assertThat(json.readValue(DesktopRules.hardwareConfig(row), DesktopHardware::class.java)).isEqualTo(hw.copy(diskModel = "Lab SSD", diskSerial = null))
        for (invalid in listOf(
            hw.copy(cpuModel = "x\ny"), hw.copy(cpuCores = 257), hw.copy(threadsPerCore = 3),
            hw.copy(diskSizeGb = 0), hw.copy(diskModel = ""), hw.copy(diskSerial = "\u0000"),
            hw.copy(boardVendor = " "), hw.copy(boardName = "x".repeat(129)), hw.copy(boardSerial = "a\rb"),
            hw.copy(logicalProcessors = 13), hw.copy(memoryMb = 0), hw.copy(gpuModels = listOf(null)),
            hw.copy(networkAdapters = List(17) { "NIC" }), hw.copy(monitors = listOf("a\tb")),
        )) {
            row.hardwareJson = json.writeValueAsString(invalid)
            assertThatThrownBy { DesktopRules.hardwareConfig(row) }.isInstanceOf(BusinessException::class.java)
        }
        DesktopRules.merge(row, DesktopWriteRequest(hardwareKey = ""))
        assertThat(DesktopRules.hardwareConfig(row)).isNull()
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
        val row = sampleInstance().apply { remark = "原备注"; proxyUsername = "u"; proxyPassword = "p"; cpuLimit = BigDecimal(2) }

        DesktopRules.merge(row, DesktopWriteRequest(memoryMb = 4096))
        assertThat(row.memoryMb).isEqualTo(4096)
        assertThat(listOf(row.remark, row.proxyUsername, row.proxyPassword)).containsExactly("原备注", "u", "p")

        // 密码、主机名留空表示不变；备注、代理账号留空表示清空；CPU 用 0 清空
        DesktopRules.merge(row, DesktopWriteRequest(remark = " ", proxyUsername = "", proxyPassword = "", loginPassword = "", hostname = "", cpuLimit = BigDecimal.ZERO))
        assertThat(listOf(row.remark, row.proxyUsername, row.proxyPassword, row.cpuLimit)).containsOnlyNulls()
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
            "登录密码" to { loginPassword = "too-short" },
            "登录账号" to { loginUser = "a:b" },
            "代理地址" to { proxyHost = "bad host" },
            "代理端口" to { proxyPort = 0 },
            "代理类型" to { proxyType = "vmess" },
            "没有订阅链接" to { proxyType = ProxyType.SUBSCRIPTION },
            "节点名称" to { proxyType = ProxyType.SUBSCRIPTION; subscriptionUrl = "https://sub.example.com/a"; proxyNode = "换\n行" },
            "来源" to { allowedOrigins = "javascript:alert(1)" },
            "数据卷" to { dataVolume = "D:/desktop/data" },
        )
        for ((label, change) in cases) {
            assertThatThrownBy { DesktopRules.validate(sampleInstance().apply(change)) }.describedAs(label).isInstanceOf(BusinessException::class.java)
        }
        assertThatCode { DesktopRules.validate(sampleInstance().apply { proxyType = ProxyType.DIRECT; proxyHost = null; proxyPort = null }) }.doesNotThrowAnyException()
    }

    @Test
    fun subscriptionLinksMustBeHttpsAndAreNeverRepeatedInMessages() {
        for (url in listOf("https://sub.example.com/link?token=abc&flag=clash", "https://1.2.3.4:8443/s/token", "https://sub.example.com", "https://sub.example.com/订阅#备注")) {
            assertThat(DesktopRules.requireSubscriptionUrl(url)).isEqualTo(url)
        }
        for (url in listOf(null, "", "http://sub.example.com/secret", "https://user:secret@sub.example.com/", "https://sub.example.com/a secret", "vless://secret", "https://a.com/secret" + "x".repeat(2048))) {
            assertThatThrownBy { DesktopRules.requireSubscriptionUrl(url) }.describedAs(url).isInstanceOf(BusinessException::class.java)
                .extracting { it.message.orEmpty() }.asString().doesNotContain("secret")
        }
    }

    @Test
    fun changingTheSubscriptionResetsTheNode() {
        val row = sampleInstance().apply { proxyType = ProxyType.SUBSCRIPTION; subscriptionUrl = "https://a.example.com/1"; proxyNode = "香港 01" }

        // 页面拿不到原来的链接，留空表示不变
        DesktopRules.merge(row, DesktopWriteRequest(subscriptionUrl = " "))
        DesktopRules.merge(row, DesktopWriteRequest(subscriptionUrl = "https://a.example.com/1"))
        assertThat(row.subscriptionUrl to row.proxyNode).isEqualTo("https://a.example.com/1" to "香港 01")

        DesktopRules.merge(row, DesktopWriteRequest(subscriptionUrl = " https://b.example.com/2 "))
        assertThat(row.subscriptionUrl to row.proxyNode).isEqualTo("https://b.example.com/2" to null)

        DesktopRules.merge(row, DesktopWriteRequest(subscriptionUrl = "https://c.example.com/3", proxyNode = "日本 02"))
        assertThat(row.proxyNode).isEqualTo("日本 02")
        DesktopRules.merge(row, DesktopWriteRequest(proxyNode = ""))
        assertThat(row.proxyNode).isNull()
    }

    @Test
    fun oldDirectoriesAreReadLineByLineAndUnknownPathsIgnored() {
        val row = sampleInstance().apply { importSources = "/skills=old_skills\n/workspace/code=D:/a=b/code\n/etc=evil\n" }

        assertThat(row.imports()).isEqualTo(mapOf("/skills" to "old_skills", "/workspace/code" to "D:/a=b/code"))
        assertThat(row.volumes()).isEqualTo(mapOf("/config" to "desktop_data_x", "/skills" to "old_skills"))
        assertThat(sampleInstance().volumes()).isEqualTo(mapOf("/config" to "desktop_data_x"))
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
    hostname = "sample-pc"
    timezone = "America/New_York"
    memoryMb = 6144
    loginPassword = "sample-password-0001"
    proxyHost = "host.docker.internal"
    proxyPort = 7890
    dataVolume = "desktop_data_x"
}
