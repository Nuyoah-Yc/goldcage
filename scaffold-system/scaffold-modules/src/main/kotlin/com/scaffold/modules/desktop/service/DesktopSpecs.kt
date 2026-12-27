package com.scaffold.modules.desktop.service

import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.modules.desktop.domain.BLOCKED_NODE
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.MountTarget
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.engine.ContainerFile
import com.scaffold.modules.desktop.engine.ContainerSpec
import com.scaffold.modules.desktop.engine.HealthSpec
import com.scaffold.modules.desktop.engine.MountSpec
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

const val LABEL_KEY = "goldcage.desktop.key"
const val LABEL_ROLE = "goldcage.desktop.role"
const val LABEL_SCOPE = "goldcage.desktop.scope"
const val ROLE_GATEWAY = "gateway"
const val ROLE_DESKTOP = "desktop"
const val ROLE_PROXY = "proxy"

/** 网关的上游是同一网络里的订阅代理。以容器为准，配置改了但还没有重启时，数据库里的上网方式说明不了这一点。 */
const val LABEL_SUBSCRIBED = "goldcage.desktop.subscribed"

/** 试读订阅的临时容器；后端中途退出时会留下，下次启动按这个标签清理。 */
const val LABEL_PROBE = "goldcage.subscription.probe"
const val SCOPE_LAN = "lan"
const val SCOPE_LOCAL = "local"
const val DMI_DIRECTORY = "/sys/devices/virtual/dmi/id"

private const val CONFIG_PATH = "/etc/sing-box/config.json"
private const val GUARD_PATH = "/etc/sing-box/guard.nft"
private const val KEYRING_PATH = "/run/secrets/desktop_keyring"
private const val MIHOMO_CONFIG_PATH = "/root/.config/mihomo/config.yaml"

/** 订阅代理监听的端口。mihomo 的接口只监听容器自己的 127.0.0.1，见 [DesktopSubscriptions]。 */
private const val PROXY_PORT = 7890
const val PROXY_API_PORT = 9090

/** mihomo 配置里的名称：[NODE_GROUP] 为用户选定的节点，可以是 [AUTO_GROUP]，即延迟最低的。 */
const val SUBSCRIPTION = "subscription"
const val NODE_GROUP = "GOLDCAGE"
const val AUTO_GROUP = "AUTO"
private const val DELAY_URL = "https://www.gstatic.com/generate_204"

/** 网关自身出站连接的标记。桌面容器没有 NET_ADMIN 能力，无法伪造。 */
private const val GATEWAY_MARK = 8228

/**
 * 把数据库中的桌面配置换算成容器的创建参数：
 * 网关容器用 sing-box 的 TUN 接管全部流量并转发到上游代理；桌面容器共用网关的网络，自身没有任何额外能力。
 * 通过订阅上网时另有一个代理容器，用 mihomo 连接订阅里的节点，充当网关的上游代理。
 * 与根目录 `compose.yaml` 的做法一致，区别是配置来自数据库，且不挂载宿主机上的配置文件。
 */
@Component
class DesktopSpecs {

    /** 单独使用一个默认配置的实例：全局 JSON 设置变化时，配置摘要不应跟着变。 */
    private val objectMapper = ObjectMapper()

    private val seccomp: String by lazy {
        // 引擎接口要求传入配置内容而不是路径；去掉空白以缩短容器元数据
        val source = ClassPathResource("desktop/chromium-seccomp.json").inputStream.use { it.readBytes() }
        objectMapper.writeValueAsString(objectMapper.readTree(source))
    }

    fun networkName(instance: DesktopInstance): String = "goldcage-${instance.instanceKey}"

    fun labels(instance: DesktopInstance, role: String): Map<String, String> =
        mapOf(LABEL_KEY to instance.instanceKey, LABEL_ROLE to role)

    /** 桌面网页在统一入口下的路径。 */
    fun path(instance: DesktopInstance): String = "/${instance.instanceKey}/"

    fun scope(instance: DesktopInstance): String = if (instance.lanAccess) SCOPE_LAN else SCOPE_LOCAL

    /** 不映射宿主机端口，网页由统一入口转发，见 [DesktopEntry]。 */
    fun gateway(instance: DesktopInstance, gatewayImage: String): ContainerSpec {
        val files = buildList {
            add(ContainerFile(CONFIG_PATH, singBoxConfig(instance), 0b110_000_000))
            if (!instance.hostAccess) add(ContainerFile(GUARD_PATH, GUARD_RULES, 0b110_000_000))
        }
        // 桌面与网关共用 /etc/resolv.conf。指向公网 DNS 后查询会进入 TUN，由 sing-box 走加密 DNS，不经过宿主机。
        val script = buildString {
            append("printf 'nameserver 1.1.1.1\\nnameserver 8.8.8.8\\n' > /etc/resolv.conf; ")
            if (!instance.hostAccess) append("nft -f $GUARD_PATH; ")
            append("exec sing-box run -c $CONFIG_PATH")
        }
        return ContainerSpec(
            name = "goldcage-${instance.instanceKey}-gateway",
            image = gatewayImage,
            hostname = instance.hostname,
            entrypoint = listOf("/bin/sh", "-ec", script),
            labels = labels(instance, ROLE_GATEWAY) + (LABEL_SCOPE to scope(instance)) + if (instance.subscribed) mapOf(LABEL_SUBSCRIBED to "true") else emptyMap(),
            networkMode = networkName(instance),
            // 局域网入口只认这个别名，见 entry/nginx.conf；「仅本机」的桌面没有它，从其他设备就打不开
            aliases = if (instance.lanAccess) listOf("goldcage-${instance.instanceKey}-lan") else emptyList(),
            capAdd = listOf("NET_ADMIN"),
            devices = listOf("/dev/net/tun"),
            extraHosts = listOf("host.docker.internal:host-gateway"),
            health = HealthSpec(listOf("CMD", "test", "-d", "/sys/class/net/tun0"), Duration.ofSeconds(3), Duration.ofSeconds(2), 20),
            files = files,
        )
    }

    /** 订阅代理。只在桌面自己的网络里提供服务，没有任何额外能力；选定的节点不在配置里，换节点不用重建。 */
    fun proxy(instance: DesktopInstance, proxyImage: String): ContainerSpec = ContainerSpec(
        name = proxyName(instance),
        image = proxyImage,
        labels = labels(instance, ROLE_PROXY),
        networkMode = networkName(instance),
        health = HealthSpec(listOf("CMD", "nc", "-z", "127.0.0.1", "$PROXY_PORT"), Duration.ofSeconds(3), Duration.ofSeconds(2), 20),
        files = listOf(ContainerFile(MIHOMO_CONFIG_PATH, mihomoConfig(instance.subscriptionUrl.orEmpty(), PROXY_PORT), 0b110_000_000)),
    )

    private fun proxyName(instance: DesktopInstance) = "goldcage-${instance.instanceKey}-proxy"

    /** 保存之前试读订阅的临时容器：不提供代理，读完就删除。 */
    fun probe(url: String, proxyImage: String): ContainerSpec = ContainerSpec(
        name = "goldcage-subscription-${DesktopRules.randomKey()}",
        image = proxyImage,
        labels = mapOf(LABEL_PROBE to "true"),
        networkMode = "bridge",
        files = listOf(ContainerFile(MIHOMO_CONFIG_PATH, mihomoConfig(url, null), 0b110_000_000)),
    )

    /** [maskDmi] 为 true 时用内存盘盖住宿主机的硬件信息目录，由桌面镜像写入随机生成的机型。 */
    fun desktop(instance: DesktopInstance, desktopImage: String, gatewayId: String, maskDmi: Boolean): ContainerSpec = ContainerSpec(
        name = "goldcage-${instance.instanceKey}-desktop",
        image = desktopImage,
        env = desktopEnv(instance),
        labels = labels(instance, ROLE_DESKTOP),
        networkMode = "container:$gatewayId",
        mounts = listOf(MountSpec(instance.dataVolume, MountTarget.HOME)),
        tmpfs = if (maskDmi) mapOf(DMI_DIRECTORY to "size=1m,mode=0755") else emptyMap(),
        shmBytes = 2L shl 30,
        memoryBytes = instance.memoryMb.toLong() shl 20,
        nanoCpus = instance.cpuLimit?.multiply(BigDecimal(1_000_000_000))?.toLong(),
        securityOpts = listOf("seccomp=$seccomp"),
        health = HealthSpec(
            listOf("CMD", "pgrep", "-x", "plasmashell|xfce4-session"),
            Duration.ofSeconds(5), Duration.ofSeconds(3), 5, Duration.ofSeconds(180),
        ),
        files = listOfNotNull(instance.keyringPassword?.takeIf { it.isNotEmpty() }?.let { ContainerFile(KEYRING_PATH, it, 0b100_100_100) }),
    )

    private fun desktopEnv(instance: DesktopInstance): Map<String, String> = linkedMapOf(
        "CUSTOM_USER" to instance.loginUser,
        "PASSWORD" to instance.loginPassword,
        "SELKIES_ENABLE_BASIC_AUTH" to "true",
        "SUBFOLDER" to path(instance),
        // 空值表示只接受同一地址打开的网页
        "SELKIES_ALLOWED_ORIGINS" to instance.allowedOrigins.orEmpty(),
        "SELKIES_COMMAND_ENABLED" to "false",
        "PUID" to "1000",
        "PGID" to "1000",
        "TZ" to instance.timezone,
        "LANG" to "en_US.UTF-8",
        "LC_ALL" to "en_US.UTF-8",
        "LANGUAGE" to "en_US:en",
        "SELKIES_USE_CSS_SCALING" to "false",
        "SELKIES_SCALING_DPI" to "96",
        "GDK_SCALE" to instance.scale.toString(),
        "QT_SCALE_FACTOR" to instance.scale.toString(),
        "SELKIES_USE_BROWSER_CURSORS" to "true",
        "SELKIES_ENCODER" to "h264enc,jpeg",
        "SELKIES_VIDEO_CRF" to "20,5-50",
        "SELKIES_VIDEO_PAINTOVER_CRF" to "12,5-50",
        "SELKIES_VIDEO_FULLCOLOR" to "true",
        "SELKIES_JPEG_QUALITY" to "92,1-100",
        "SELKIES_PAINT_OVER_JPEG_QUALITY" to "100,1-100",
        "SELKIES_CPU_ENCODE_THREADING" to "true",
        "SELKIES_FRAMERATE" to "60,8-120",
        "SELKIES_MAC_CMD_AS_CTRL" to "true",
        "SELKIES_MICROPHONE_ON_START" to if (instance.microphone) "demand" else "false",
        "SELKIES_WEBCAM_ON_START" to if (instance.webcam) "demand" else "false",
        "TITLE" to instance.pageTitle,
    )

    /** sing-box 配置，结构与 `proxy/sing-box.json.example` 相同，出站换成数据库中的上游代理。 */
    fun singBoxConfig(instance: DesktopInstance): String {
        val direct = instance.proxyType == ProxyType.DIRECT
        // 用其他方式上网时，配置要和原来逐字相同，否则升级后所有桌面都会提示需要重启
        val subscribed = instance.subscribed
        val outbound = if (direct) {
            linkedMapOf<String, Any?>("type" to "direct", "tag" to UPSTREAM)
        } else if (subscribed) {
            linkedMapOf<String, Any?>(
                "type" to "socks",
                "tag" to UPSTREAM,
                "server" to proxyName(instance),
                "server_port" to PROXY_PORT,
                "version" to "5",
                // 代理容器重启后可能换 IP，每次都重新查询
                "domain_resolver" to mapOf("server" to DOCKER_DNS, "disable_cache" to true),
            )
        } else {
            linkedMapOf<String, Any?>(
                "type" to if (instance.proxyType == ProxyType.HTTP) "http" else "socks",
                "tag" to UPSTREAM,
                "server" to instance.proxyHost,
                "server_port" to instance.proxyPort,
            ).apply {
                if (instance.proxyType == ProxyType.SOCKS5) put("version", "5")
                instance.proxyUsername?.takeIf { it.isNotEmpty() }?.let { put("username", it) }
                instance.proxyPassword?.takeIf { it.isNotEmpty() }?.let { put("password", it) }
            }
        }
        val remoteDns = linkedMapOf<String, Any?>("tag" to "remote", "type" to "https", "server" to "1.1.1.1")
        // 直连出站没有任何选项时，sing-box 不允许 DNS 指定它
        if (!direct) remoteDns["detour"] = UPSTREAM
        val config = linkedMapOf(
            "log" to mapOf("level" to "warn", "timestamp" to true),
            "dns" to linkedMapOf(
                "servers" to listOfNotNull(
                    remoteDns, mapOf("tag" to "local", "type" to "local"),
                    // 只有 Docker 自带的 DNS 认识容器名
                    linkedMapOf("tag" to DOCKER_DNS, "type" to "udp", "server" to "127.0.0.11", "bind_interface" to "lo").takeIf { subscribed },
                ),
                "rules" to listOf(mapOf("domain" to listOf("host.docker.internal"), "server" to "local")),
                "final" to "remote",
                "strategy" to "ipv4_only",
                "optimistic" to mapOf("enabled" to true, "timeout" to "1h"),
            ),
            "inbounds" to listOf(
                linkedMapOf(
                    "type" to "tun",
                    "tag" to "tun-in",
                    "interface_name" to "tun0",
                    "address" to listOf("10.213.0.1/30"),
                    "auto_route" to true,
                    "strict_route" to true,
                    "stack" to "gvisor",
                    "route_exclude_address" to listOf("127.0.0.0/8", "172.16.0.0/12", "192.168.65.0/24"),
                )
            ),
            "outbounds" to listOfNotNull(outbound, mapOf("type" to "direct", "tag" to LAN).takeIf { subscribed && instance.hostAccess }),
            "route" to linkedMapOf(
                "auto_detect_interface" to true,
                "default_mark" to GATEWAY_MARK,
                "default_domain_resolver" to "local",
                "rules" to buildList {
                    add(mapOf("action" to "sniff"))
                    add(mapOf("protocol" to "dns", "action" to "hijack-dns"))
                    // 局域网地址会经上游代理绕回宿主机所在网络，与 nft 规则配合一起拦截
                    if (!instance.hostAccess) add(mapOf("ip_is_private" to true, "action" to "reject"))
                    // 订阅的节点在公网上，到不了局域网，由网关直接连接
                    else if (subscribed) add(mapOf("ip_is_private" to true, "outbound" to LAN))
                },
                "final" to UPSTREAM,
            ),
        )
        return objectMapper.writeValueAsString(config)
    }

    /**
     * mihomo 配置。只采用订阅里的节点，不采用它的规则和端口；没有节点可用时一律拒绝，不会改走直连。
     * 选定的节点从订阅里消失后，mihomo 改用组里的第一个，所以把 [BLOCKED_NODE] 放在最前：宁可断网，也不悄悄换成别的节点。
     * [port] 为代理端口，为空表示不提供代理。日志关闭：下载失败时它会写出完整的订阅链接。
     */
    fun mihomoConfig(url: String, port: Int?): String {
        // 直接用 IP 访问的加密 DNS，避开宿主机代理软件的虚拟地址（fake-ip）；同时查询，取最先返回的结果
        val dns = listOf("https://223.5.5.5/dns-query", "https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query")
        val config = linkedMapOf(
            "mode" to "rule",
            "log-level" to "silent",
            "ipv6" to false,
            "mixed-port" to (port ?: 0),
            "allow-lan" to (port != null),
            "external-controller" to "127.0.0.1:$PROXY_API_PORT",
            "profile" to mapOf("store-selected" to true),
            "dns" to linkedMapOf(
                "enable" to true, "ipv6" to false, "enhanced-mode" to "redir-host", "nameserver" to dns, "proxy-server-nameserver" to dns,
            ),
            "proxy-providers" to mapOf(
                SUBSCRIPTION to linkedMapOf(
                    "type" to "http",
                    "url" to url,
                    "path" to "./subscription.yaml",
                    "proxy" to "DIRECT",
                    "interval" to Duration.ofHours(12).toSeconds(),
                    "size-limit" to (16 shl 20),
                    "exclude-type" to "direct|compatible|pass|pass-rule|reject|reject-drop|dns|rematch",
                    "exclude-filter" to "^($NODE_GROUP|$AUTO_GROUP|$BLOCKED_NODE)$",
                    "health-check" to linkedMapOf(
                        "enable" to true, "url" to DELAY_URL, "expected-status" to 204, "timeout" to 5000, "interval" to 600, "lazy" to false,
                    ),
                )
            ),
            "proxy-groups" to listOf(
                linkedMapOf(
                    "name" to NODE_GROUP, "type" to "select", "proxies" to listOf(BLOCKED_NODE, AUTO_GROUP), "use" to listOf(SUBSCRIPTION), "empty-fallback" to BLOCKED_NODE,
                ),
                linkedMapOf(
                    "name" to AUTO_GROUP, "type" to "url-test", "use" to listOf(SUBSCRIPTION), "url" to DELAY_URL, "expected-status" to 204,
                    "interval" to 600, "tolerance" to 75, "empty-fallback" to BLOCKED_NODE,
                ),
            ),
            "rules" to listOf("MATCH,$NODE_GROUP"),
        )
        return objectMapper.writeValueAsString(config)
    }

    /** 影响容器的全部配置的摘要：与容器创建时记录的不同，说明需要重建容器才能生效。 */
    fun fingerprint(instance: DesktopInstance, desktopImage: String, gatewayImage: String, proxyImage: String): String {
        val specs = listOfNotNull(
            gateway(instance, gatewayImage), desktop(instance, desktopImage, "gateway", maskDmi = false),
            if (instance.subscribed) proxy(instance, proxyImage) else null,
        )
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(specs.toString().toByteArray()))
    }

    companion object {
        private const val UPSTREAM = "upstream-proxy"
        private const val LAN = "lan"
        private const val DOCKER_DNS = "docker"

        /** 除 sing-box 自己（带标记）和网页访问的回包外，桌面不能绕过 TUN 直接访问宿主机或相邻网络。 */
        private val GUARD_RULES = """
            table inet guard {
              chain output {
                type filter hook output priority 0; policy accept;
                ct state established,related accept
                oifname { "lo", "tun0" } accept
                meta mark $GATEWAY_MARK accept
                drop
              }
            }
        """.trimIndent() + "\n"
    }
}
