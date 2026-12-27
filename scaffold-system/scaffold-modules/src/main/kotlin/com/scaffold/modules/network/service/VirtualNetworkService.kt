package com.scaffold.modules.network.service

import com.fasterxml.jackson.databind.JsonNode
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.modules.network.domain.DeviceView
import com.scaffold.modules.network.domain.DeviceWriteRequest
import com.scaffold.modules.network.domain.NetworkChoice
import com.scaffold.modules.network.domain.NetworkDesktop
import com.scaffold.modules.network.domain.NetworkOverview
import com.scaffold.modules.network.domain.NetworkServiceView
import com.scaffold.modules.network.domain.NetworkView
import com.scaffold.modules.network.domain.NetworkWriteRequest
import com.scaffold.modules.network.domain.Subnet
import com.scaffold.modules.network.domain.formatIp
import com.scaffold.modules.network.domain.parseIp
import com.scaffold.modules.network.mapper.VirtualNetworkMapper
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 虚拟网络和其中的设备。数据都在 ZeroTier 控制器里，每次直接读取，用别的工具改过也会如实显示。 */
@Service
class VirtualNetworkService(private val controller: ZeroTierController, private val mapper: VirtualNetworkMapper) {

    /** 挑选网段和地址时要先看哪些已被占用，同一时间只处理一个。 */
    private val allocation = ReentrantLock()

    // ── 网络 ──

    /** 控制器不可用时照常返回，由页面说明原因。 */
    fun overview(): NetworkOverview {
        val networks: List<NetworkView>
        val service = try {
            val status = controller.status()
            val desktops = mapper.selectDesktops().groupBy { it.networkId }
            networks = inOrder().map { viewOf(it, desktops[it.id].orEmpty()) }
            NetworkServiceView(true, null, status.path("version").asText(), status.path("online").asBoolean())
        } catch (ex: ControllerException) {
            return NetworkOverview(NetworkServiceView(false, ex.message), emptyList())
        }
        return NetworkOverview(service, networks)
    }

    private fun viewOf(network: JsonNode, desktops: List<NetworkDesktop>): NetworkView {
        val ids = desktops.map { it.member }.toSet()
        val (approved, pending) = controller.members(network.id).filter { it.id !in ids }.partition { it.approved }
        return NetworkView(
            network.id, network.name ?: network.id, subnetOf(network)?.toString(), network.path("private").asBoolean(true),
            timeOf(network), approved.size, pending.size, desktops.size,
        )
    }

    /** 全部网络，先创建的在前。 */
    private fun inOrder(): List<JsonNode> = controller.networks().sortedWith(compareBy({ it.path("creationTime").asLong() }, { it.id }))

    /** 可以加入的网络；控制器不可用时为 null。 */
    fun choices(): List<NetworkChoice>? = try {
        inOrder().map { NetworkChoice(it.id, it.name ?: it.id, subnetOf(it)?.toString()) }
    } catch (_: ControllerException) {
        null
    }

    fun create(request: NetworkWriteRequest): String = call {
        val name = nameOf(request.name)
        allocation.withLock {
            val used = controller.networks().mapNotNull(::subnetOf)
            val subnet = trimToNull(request.subnet)?.let { requireSubnet(it, used) } ?: freeSubnet(used)
            controller.createNetwork(
                mapOf(
                    "name" to name,
                    "private" to (request.approval ?: true),
                    "v4AssignMode" to mapOf("zt" to true),
                    "routes" to listOf(mapOf("target" to subnet.toString())),
                    "ipAssignmentPools" to listOf(mapOf("ipRangeStart" to formatIp(subnet.pool.first), "ipRangeEnd" to formatIp(subnet.pool.last))),
                )
            ).id
        }
    }

    fun update(id: String, request: NetworkWriteRequest): Unit = call {
        val network = requireNetwork(id)
        trimToNull(request.subnet)?.let {
            if (Subnet.parse(it) != subnetOf(network)) throw BusinessException("网段创建后不能修改，请新建一个网络")
        }
        val changes = buildMap {
            request.name?.let { put("name", nameOf(it)) }
            request.approval?.let { put("private", it) }
        }
        if (changes.isNotEmpty()) controller.updateNetwork(id, changes)
    }

    fun remove(id: String): Unit = call {
        requireNetwork(id)
        val desktops = mapper.selectDesktops().filter { it.networkId == id }
        if (desktops.isNotEmpty()) {
            throw BusinessException("还有桌面在使用这个网络：${desktops.take(3).joinToString("、") { it.name }}${if (desktops.size > 3) " 等 ${desktops.size} 台" else ""}。请先在桌面设置里退出")
        }
        controller.deleteNetwork(id)
    }

    // ── 设备 ──

    /** state：pending 等待批准，approved 已批准，不传为全部。等待批准的排在最前面，其次是桌面。 */
    fun devices(networkId: String, query: PageQuery, keyword: String?, state: String?): PageResult<DeviceView> = call {
        val approved = when (state) {
            null, "" -> null
            "approved" -> true
            "pending" -> false
            else -> throw BusinessException("不支持的状态：$state")
        }
        requireNetwork(networkId)
        val word = trimToNull(keyword)
        val matched = devicesOf(networkId)
            .filter { approved == null || it.approved == approved }
            .filter { word == null || listOf(it.id, it.name, it.ip, it.source).any { text -> text?.contains(word, ignoreCase = true) == true } }
            .sortedWith(compareBy({ it.approved }, { it.desktopId == null }, { it.ip?.let(::parseIp) }, { it.id }))
        PageResult.of(matched.drop(query.offset()).take(query.normalizedPageSize()), matched.size.toLong(), query)
    }

    private fun devicesOf(networkId: String): List<DeviceView> {
        val desktops = mapper.selectDesktops().filter { it.networkId == networkId }.associateBy { it.member }
        val peers = controller.peers().associateBy { it.path("address").asText() }
        return controller.members(networkId).map { member ->
            val desktop = desktops[member.id]
            val peer = peers[member.id]
            DeviceView(
                id = member.id,
                name = desktop?.name ?: member.name,
                desktopId = desktop?.id,
                approved = member.approved,
                ip = member.ips.firstOrNull(),
                online = peer != null,
                source = peer?.path("paths")?.firstOrNull { it.path("active").asBoolean() }?.path("address")?.asText()?.substringBeforeLast('/'),
                createdAt = timeOf(member),
            )
        }
    }

    fun saveDevice(networkId: String, id: String, request: DeviceWriteRequest): Unit = call {
        val network = requireNetwork(networkId)
        val member = requireDevice(networkId, id)
        val changes = buildMap {
            request.name?.let {
                if (it.trim().length > MAX_NAME) throw BusinessException("名称不能超过 $MAX_NAME 个字符")
                put("name", it.trim())
            }
            request.approved?.let { put("authorized", it) }
        }
        allocation.withLock {
            val address = request.ip?.let { mapOf("ipAssignments" to listOfNotNull(trimToNull(it)?.let { ip -> requireFreeIp(network, member, ip) })) }
            controller.saveMember(networkId, member, changes + address.orEmpty())
        }
    }

    /** 移除后设备立即失去访问；对方的客户端没有退出网络时，会重新出现在等待批准里。 */
    fun removeDevice(networkId: String, id: String): Unit = call {
        requireNetwork(networkId)
        controller.deleteMember(networkId, requireDevice(networkId, id))
    }

    /** 桌面的地址和密钥保存在桌面配置里，在这里改了两边就对不上。 */
    private fun requireDevice(networkId: String, id: String): String {
        val member = id.trim().lowercase()
        if (!DEVICE_ID.matches(member)) throw BusinessException("设备 ID 是 10 位数字和字母 a 到 f，在 ZeroTier 客户端里可以看到")
        mapper.selectDesktops().firstOrNull { it.networkId == networkId && it.member == member }?.let {
            throw BusinessException("「${it.name}」是桌面，请在桌面设置里修改")
        }
        return member
    }

    private fun requireFreeIp(network: JsonNode, member: String, text: String): String {
        val subnet = subnetOf(network) ?: throw BusinessException("这个网络没有设置网段，不能指定地址")
        val ip = parseIp(text)?.takeIf { it in subnet.hosts } ?: throw BusinessException("地址要在 $subnet 里，并且不能是第一个或最后一个")
        val owner = controller.members(network.id).firstOrNull { it.id != member && formatIp(ip) in it.ips }
        if (owner != null) throw BusinessException("${formatIp(ip)} 已被设备 ${owner.name ?: owner.id} 使用")
        return formatIp(ip)
    }

    // ── 供桌面使用 ──

    /** 把桌面登记为已批准的设备并分配固定地址，返回这个地址；已经登记过的沿用原来的。 */
    fun register(networkId: String, member: String, name: String): String = call {
        val network = requireNetwork(networkId)
        val subnet = subnetOf(network) ?: throw BusinessException("虚拟网络「${network.name ?: networkId}」没有设置网段，不能加入")
        allocation.withLock {
            val members = controller.members(networkId)
            val used = members.filter { it.id != member }.flatMap { it.ips }.mapNotNull(::parseIp).toSet()
            val kept = members.firstOrNull { it.id == member }?.ips?.mapNotNull(::parseIp)?.firstOrNull { it in subnet.hosts && it !in used }
            val ip = formatIp(kept ?: subnet.hosts.firstOrNull { it !in used } ?: throw BusinessException("网段 $subnet 的地址已经用完"))
            controller.saveMember(networkId, member, mapOf("name" to name, "authorized" to true, "ipAssignments" to listOf(ip)))
            ip
        }
    }

    /** 从网络里移除桌面；网络或设备已经不存在时不报错。 */
    fun unregister(networkId: String, member: String) = controller.deleteMember(networkId, member)

    // ── 校验与换算 ──

    private fun requireNetwork(id: String): JsonNode =
        (if (NETWORK_ID.matches(id)) controller.network(id) else null) ?: throw BusinessException("虚拟网络不存在，可能已被删除")

    private fun nameOf(value: String?): String {
        val name = requireText(value, "网络名称不能为空")
        if (name.length > MAX_NAME) throw BusinessException("网络名称不能超过 $MAX_NAME 个字符")
        return name
    }

    private fun requireSubnet(text: String, used: List<Subnet>): Subnet {
        val subnet = Subnet.parse(text) ?: throw BusinessException("网段格式不正确，应为 10.10.20.0/24 这样的写法")
        if (subnet.prefix !in 16..28) throw BusinessException("网段的掩码要在 /16 到 /28 之间")
        if (DOCKER.overlaps(subnet)) throw BusinessException("172.16.0.0 到 172.31.255.255 是 Docker 使用的地址，请换一个网段，如 10.10.20.0/24")
        if (PRIVATE.none { subnet.base in it }) throw BusinessException("网段要在 10.0.0.0/8 或 192.168.0.0/16 里，否则会影响访问公网")
        used.firstOrNull { it.overlaps(subnet) }?.let { throw BusinessException("网段与已有的 $it 重叠") }
        return subnet
    }

    /** 随机选择，尽量避开家庭和公司网络常用的网段。 */
    private fun freeSubnet(used: List<Subnet>): Subnet =
        generateSequence { Subnet(PRIVATE.first().base + (((64..250).random() * 256L + (1..250).random()) shl 8), 24) }
            .take(1000).firstOrNull { candidate -> used.none { it.overlaps(candidate) } } ?: throw BusinessException("没有空闲的网段，请手动填写")

    /** 后台创建的网络只有一条不经过网关的路由，就是它的网段。 */
    private fun subnetOf(network: JsonNode): Subnet? =
        network.path("routes").firstOrNull { it.path("via").let { via -> via.isNull || via.isMissingNode } && ':' !in it.path("target").asText() }
            ?.let { Subnet.parse(it.path("target").asText()) }

    private fun timeOf(item: JsonNode): String? =
        item.path("creationTime").asLong().takeIf { it > 0 }?.let { TIME.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }

    private val JsonNode.id: String get() = path("id").asText()
    private val JsonNode.name: String? get() = trimToNull(path("name").takeIf { it.isTextual }?.asText())
    private val JsonNode.approved: Boolean get() = path("authorized").asBoolean()
    private val JsonNode.ips: List<String> get() = path("ipAssignments").map { it.asText() }

    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (ex: ControllerException) {
        throw BusinessException(ex.message ?: "虚拟网络服务出错")
    }

    private companion object {
        const val MAX_NAME = 50
        val NETWORK_ID = Regex("[0-9a-f]{16}")
        val DEVICE_ID = Regex("[0-9a-f]{10}")
        val PRIVATE = listOfNotNull(Subnet.parse("10.0.0.0/8"), Subnet.parse("192.168.0.0/16"))
        val DOCKER = checkNotNull(Subnet.parse("172.16.0.0/12"))
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
