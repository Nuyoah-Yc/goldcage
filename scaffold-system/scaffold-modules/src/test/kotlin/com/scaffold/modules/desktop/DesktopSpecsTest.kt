package com.scaffold.modules.desktop

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.service.DesktopSpecs
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path

class DesktopSpecsTest {

    private val mapper = jacksonObjectMapper()
    private val specs = DesktopSpecs()

    @Test
    fun onlyLanDesktopsCanBeFoundByTheLanEntry() {
        val local = specs.gateway(sampleInstance(), "gateway:1")
        val lan = specs.gateway(sampleInstance().apply { lanAccess = true }, "gateway:1")

        assertThat(local.aliases).isEmpty()
        assertThat(local.labels).containsEntry("goldcage.desktop.scope", "local")
        assertThat(lan.aliases).containsExactly("goldcage-0123456789ab-lan")
        assertThat(lan.labels).containsEntry("goldcage.desktop.scope", "lan")
        assertThat(lan.networkMode).isEqualTo(local.networkMode).isEqualTo("goldcage-0123456789ab")
    }

    /** 入口的配置按名称查找桌面，两边的写法必须一致。 */
    @Test
    fun entryConfigurationMatchesTheContainerNames() {
        val project = Path.of("../../entry")
        assumeTrue(Files.exists(project), "单独检出后端时没有入口的配置")

        assertThat(Files.readString(project.resolve("desktop.inc"))).contains("proxy_pass http://goldcage-\$key-\$scope:3000;")
        assertThat(Files.readString(project.resolve("nginx.conf"))).contains("set \$scope lan;", "set \$scope gateway;")
        assertThat(specs.gateway(sampleInstance(), "gateway:1").name).isEqualTo("goldcage-0123456789ab-gateway")
    }

    @Test
    fun desktopContainerHasNoExtraPrivileges() {
        val spec = specs.desktop(sampleInstance().apply { cpuLimit = BigDecimal("1.5") }, "desktop:1", "gateway-id", maskDmi = true)

        assertThat(spec.networkMode).isEqualTo("container:gateway-id")
        assertThat(spec.capAdd).isEmpty()
        assertThat(spec.devices).isEmpty()
        assertThat(spec.securityOpts.single()).startsWith("seccomp={").doesNotContain("\n")
        assertThat(spec.memoryBytes).isEqualTo(6144L * 1024 * 1024)
        assertThat(spec.nanoCpus).isEqualTo(1_500_000_000)
        assertThat(spec.tmpfs).containsOnlyKeys("/sys/devices/virtual/dmi/id")
        assertThat(spec.mounts.map { it.target }).containsExactly("/config")
        assertThat(spec.env).containsEntry("CUSTOM_USER", "desktop").containsEntry("PASSWORD", "sample-password-0001").containsEntry("SELKIES_ENABLE_BASIC_AUTH", "true")
    }

    @Test
    fun desktopIsServedUnderItsOwnPathAndChecksTheOrigin() {
        fun env(change: DesktopInstance.() -> Unit) = specs.desktop(sampleInstance().apply(change), "desktop:1", "g", false).env

        assertThat(env { }).containsEntry("SUBFOLDER", "/0123456789ab/").containsEntry("SELKIES_ALLOWED_ORIGINS", "")
        assertThat(env { allowedOrigins = "https://desk.example.com" }).containsEntry("SELKIES_ALLOWED_ORIGINS", "https://desk.example.com")
    }

    @Test
    fun hostIsolationAddsGuardRulesAndRejectsPrivateAddresses() {
        val isolated = specs.gateway(sampleInstance(), "gateway:1")
        val open = specs.gateway(sampleInstance().apply { hostAccess = true }, "gateway:1")

        assertThat(isolated.files.map { it.path }).containsExactly("/etc/sing-box/config.json", "/etc/sing-box/guard.nft")
        assertThat(isolated.entrypoint!!.last()).contains("nft -f /etc/sing-box/guard.nft; exec sing-box")
        assertThat(config(sampleInstance()).at("/route/rules").toString()).contains("ip_is_private")
        assertThat(open.files.map { it.path }).containsExactly("/etc/sing-box/config.json")
        assertThat(open.entrypoint!!.last()).doesNotContain("nft")
        assertThat(config(sampleInstance().apply { hostAccess = true }).at("/route/rules").toString()).doesNotContain("ip_is_private")
    }

    @Test
    fun upstreamProxyIsWrittenFromTheDatabase() {
        val socks = config(sampleInstance().apply { proxyUsername = "u"; proxyPassword = "p\"quoted" }).at("/outbounds/0")
        assertThat(socks["type"].asText()).isEqualTo("socks")
        assertThat(socks["server"].asText()).isEqualTo("host.docker.internal")
        assertThat(socks["server_port"].asInt()).isEqualTo(7890)
        assertThat(socks["password"].asText()).isEqualTo("p\"quoted")

        val http = config(sampleInstance().apply { proxyType = ProxyType.HTTP }).at("/outbounds/0")
        assertThat(http["type"].asText()).isEqualTo("http")
        assertThat(http.has("version")).isFalse()

        val direct = config(sampleInstance().apply { proxyType = ProxyType.DIRECT })
        assertThat(direct.at("/outbounds/0/type").asText()).isEqualTo("direct")
        assertThat(direct.at("/dns/servers/0").has("detour")).isFalse()
    }

    @Test
    fun keyringPasswordIsPassedAsAFileInsteadOfTheEnvironment() {
        val spec = specs.desktop(sampleInstance().apply { keyringPassword = "keyring-secret" }, "desktop:1", "g", false)

        assertThat(spec.files.single().path).isEqualTo("/run/secrets/desktop_keyring")
        assertThat(spec.files.single().content).isEqualTo("keyring-secret")
        assertThat(spec.env.values).doesNotContain("keyring-secret")
        assertThat(specs.desktop(sampleInstance(), "desktop:1", "g", false).files).isEmpty()
    }

    @Test
    fun fingerprintChangesOnlyWhenContainersAreAffected() {
        val base = specs.fingerprint(sampleInstance(), "desktop:1", "gateway:1")

        assertThat(specs.fingerprint(sampleInstance().apply { remark = "改备注"; instanceName = "改名" }, "desktop:1", "gateway:1")).isEqualTo(base)
        val changes = listOf<DesktopInstance.() -> Unit>({ memoryMb = 8192 }, { lanAccess = true }, { proxyPort = 1080 }, { loginPassword = "another-password-01" }, { hostAccess = true })
        assertThat(changes.map { specs.fingerprint(sampleInstance().apply(it), "desktop:1", "gateway:1") } +
            specs.fingerprint(sampleInstance(), "desktop:1", "gateway:2") + specs.fingerprint(sampleInstance(), "desktop:2", "gateway:1"))
            .doesNotContain(base).doesNotHaveDuplicates()
    }

    /** 虚拟网络由单独的容器连接：桌面和网关的参数不变，加入和退出都不需要重启桌面。 */
    @Test
    fun virtualNetworkRunsInItsOwnContainer() {
        val joined = sampleInstance().apply { networkId = "8056c2e21c000001"; networkIp = "10.10.20.1"; networkIdentity = "a1b2c3d4e5:0:public:private" }
        val spec = specs.network(joined, "zerotier:1")

        assertThat(specs.fingerprint(joined, "desktop:1", "gateway:1")).isEqualTo(specs.fingerprint(sampleInstance(), "desktop:1", "gateway:1"))
        assertThat(spec.networkMode).isEqualTo("goldcage-0123456789ab")
        assertThat(spec.mounts).isEmpty()
        assertThat(spec.entrypoint!!.last()).isEqualTo(specs.gateway(joined, "gateway:1").name)
        assertThat(spec.entrypoint.toString() + spec.env + spec.labels).doesNotContain("private")
        val files = spec.files.associate { it.path.removePrefix("/var/lib/zerotier-one/") to it }
        assertThat(files.getValue("identity.secret").mode).isEqualTo(0b110_000_000)
        assertThat(files.getValue("identity.public").content).isEqualTo("a1b2c3d4e5:0:public")
        assertThat(files.getValue("networks.d/8056c2e21c000001.local.conf").content).contains("allowGlobal=0", "allowDefault=0", "allowDNS=0")

        // 换网络或换镜像后摘要不同，据此重建
        val hash = { instance: DesktopInstance, image: String -> specs.network(instance, image).labels["goldcage.desktop.hash"] }
        assertThat(hash(joined, "zerotier:1")).isEqualTo(spec.labels["goldcage.desktop.hash"])
        assertThat(setOf(hash(joined, "zerotier:1"), hash(joined, "zerotier:2"), hash(joined.apply { networkId = "8056c2e21c000002" }, "zerotier:1"))).hasSize(3)
    }

    /** 后端镜像只包含本目录，所以自带一份沙箱配置；与项目根目录的那份必须一致。 */
    @Test
    fun bundledSeccompProfileMatchesTheProjectFile() {
        val project = Path.of("../../security/chromium-seccomp.json")
        assumeTrue(Files.exists(project), "单独检出后端时没有项目根目录的配置")

        assertThat(mapper.readTree(javaClass.getResource("/desktop/chromium-seccomp.json"))).isEqualTo(mapper.readTree(project.toFile()))
    }

    private fun config(instance: DesktopInstance): JsonNode = mapper.readTree(specs.singBoxConfig(instance))
}
