package com.scaffold.modules.desktop.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.security.currentUsername
import com.scaffold.modules.desktop.domain.DesktopAdoptRequest
import com.scaffold.modules.desktop.domain.DesktopContainers
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.MountTarget
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.domain.resolveStatus
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.ContainerSnapshot
import com.scaffold.modules.desktop.engine.isVolumeName
import com.scaffold.modules.desktop.mapper.DesktopMapper
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 接入已有桌面：把由启动脚本（Compose + `.env`）创建的桌面登记到数据库。
 * 配置从正在使用的容器中读取，只读不写，桌面不会中断；之后修改配置并重启时，才按数据库的配置重建容器，改用统一入口，数据卷沿用原来的。
 */
@Service
class DesktopAdoption(
    private val engine: ContainerEngine,
    private val mapper: DesktopMapper,
    private val monitor: DesktopMonitor,
    private val service: DesktopService,
    private val objectMapper: ObjectMapper,
) {

    fun candidates(): List<Map<String, Any?>> = found().map { (project, containers) ->
        val gateway = containers.gateway!!
        mapOf(
            "project" to project,
            "hostname" to gateway.hostname,
            "image" to containers.desktop!!.image,
            "status" to resolveStatus(containers).status,
            "httpPort" to gateway.ports.getValue(DESKTOP_HTTP).hostPort,
            "lanAccess" to lanAccess(gateway),
            "directory" to gateway.labels["com.docker.compose.project.working_dir"],
        )
    }

    /** 尚未接入的桌面：Compose 项目中同时有网关和桌面，且桌面共用网关的网络。 */
    private fun found(): Map<String, DesktopContainers> = DesktopService.engineCall {
        val adopted = mapper.selectAll().mapNotNull { it.composeProject }.toSet()
        // 只查这两种服务：本机其他项目的容器可能很多，逐个读取详情很慢
        listOf("net", "desktop").flatMap { engine.list(mapOf(DesktopMonitor.COMPOSE_SERVICE to it)) }
            .groupBy { it.labels[DesktopMonitor.COMPOSE_PROJECT].orEmpty() }
            .filterKeys { it.isNotEmpty() && it !in adopted }
            .mapValues { (_, items) -> DesktopMonitor.composeContainers(items) }
            .filterValues { it.complete && it.gateway!!.ports.containsKey(DESKTOP_HTTP) && it.desktop!!.networkMode.startsWith("container:") && isDesktop(it.desktop) }
    }

    private fun lanAccess(gateway: ContainerSnapshot): Boolean = gateway.ports.getValue(DESKTOP_HTTP).hostIp !in DesktopEntry.LOOPBACK

    private fun isDesktop(container: ContainerSnapshot): Boolean =
        container.labels["org.opencontainers.image.title"] == "GoldCage" && container.env.containsKey("CUSTOM_USER") && container.env.containsKey("PASSWORD")

    /** 返回新记录的主键和需要用户留意的事项。 */
    fun adopt(request: DesktopAdoptRequest): Map<String, Any?> {
        val project = requireText(request.project, "请选择要接入的桌面")
        val containers = found()[project] ?: throw BusinessException("没有找到可接入的桌面 $project，可能已经接入或被删除")
        val gateway = containers.gateway!!
        val desktop = containers.desktop!!
        val notes = mutableListOf<String>()

        val row = DesktopInstance().apply {
            instanceKey = DesktopRules.randomKey()
            instanceName = trimToNull(request.name) ?: project
            composeProject = project
            desiredRunning = desktop.running
            hostname = gateway.hostname.lowercase()
            timezone = desktop.env["TZ"] ?: "America/Los_Angeles"
            pageTitle = trimToNull(desktop.env["TITLE"]) ?: "Desktop"
            scale = desktop.env["GDK_SCALE"]?.toDoubleOrNull()?.toInt()?.coerceIn(1, 2) ?: 1
            memoryMb = (desktop.memoryBytes shr 20).toInt().takeIf { it > 0 } ?: 8192
            cpuLimit = desktop.nanoCpus.takeIf { it > 0 }?.let { BigDecimal(it).divide(BigDecimal(1_000_000_000), 2, RoundingMode.HALF_UP) }
            lanAccess = lanAccess(gateway)
            // 启动脚本写入的本机地址带着原来的端口，改用统一入口后不再适用
            allowedOrigins = desktop.env["SELKIES_ALLOWED_ORIGINS"].orEmpty().split(",").map { it.trim() }
                .filterNot { it.isEmpty() || LOCAL_ORIGIN.matches(it) }.joinToString(",").ifEmpty { null }
            loginUser = desktop.env.getValue("CUSTOM_USER")
            loginPassword = desktop.env.getValue("PASSWORD")
            // 口令丢失后已保存的登录状态无法解锁，必须一并接入
            keyringPassword = DesktopService.engineCall { engine.readFile(desktop.id, "/run/secrets/desktop_keyring") }
                ?.toString(Charsets.UTF_8)?.takeIf { it.isNotEmpty() }
            microphone = desktop.env["SELKIES_MICROPHONE_ON_START"] == "demand"
            webcam = desktop.env["SELKIES_WEBCAM_ON_START"] == "demand"
            // 原来的桌面可以访问宿主机（如 hostrun），保持不变
            hostAccess = true
        }
        readSources(desktop, row)
        readProxy(gateway, row, notes)
        DesktopRules.validate(row)
        service.requireUnique(row)
        row.appliedHash = monitor.fingerprint(row)
        mapper.insert(row, currentUsername())
        monitor.touch()
        return mapOf("id" to row.id, "notes" to notes)
    }

    /** 现在的挂载保持不变；以后重建容器时，其余目录合并进用户数据所在的数据卷。用户数据在宿主机目录时，合并进新的数据卷。 */
    private fun readSources(container: ContainerSnapshot, row: DesktopInstance) {
        val home = container.mounts[MountTarget.HOME]?.let(DesktopRules::normalizeSource)
            ?: throw BusinessException("这台桌面没有挂载 ${MountTarget.HOME}，无法接入")
        val imports = MountTarget.OTHERS.mapNotNull { target -> container.mounts[target]?.let { target to DesktopRules.normalizeSource(it) } }
        if (isVolumeName(home)) row.dataVolume = home else row.dataVolume = DesktopRules.volumeName(row.instanceKey)
        row.importSources = ((if (isVolumeName(home)) emptyList() else listOf(MountTarget.HOME to home)) + imports)
            .joinToString("\n") { (target, source) -> "$target=$source" }.ifEmpty { null }
    }

    private fun readProxy(gateway: ContainerSnapshot, row: DesktopInstance, notes: MutableList<String>) {
        val outbound: JsonNode? = DesktopService.engineCall { engine.readFile(gateway.id, "/etc/sing-box/config.json") }
            ?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
            ?.path("outbounds")?.firstOrNull()
        val type = outbound?.path("type")?.asText()
        val host = outbound?.path("server")?.asText()?.takeIf { it.isNotEmpty() }
        val port = outbound?.path("server_port")?.asInt()?.takeIf { it > 0 }
        if (type !in setOf("socks", "http") || host == null || port == null) {
            row.proxyType = ProxyType.SOCKS5
            row.proxyHost = "host.docker.internal"
            row.proxyPort = 7890
            notes += "没能识别原来的网关配置，上游代理暂记为 host.docker.internal:7890，请核对后再重启桌面"
            return
        }
        row.proxyType = if (type == "http") ProxyType.HTTP else ProxyType.SOCKS5
        row.proxyHost = host
        row.proxyPort = port
        row.proxyUsername = trimToNull(outbound.path("username").asText(""))
        row.proxyPassword = outbound.path("password").asText("").takeIf { it.isNotEmpty() }
        if ('.' !in host) notes += "原来的上游代理 $host 只在 Compose 项目内可用，修改配置并重启桌面前，请先改成宿主机或局域网上的代理地址"
    }

    companion object {
        private val LOCAL_ORIGIN = Regex("https?://(127\\.0\\.0\\.1|localhost)(:\\d+)?")
    }
}
