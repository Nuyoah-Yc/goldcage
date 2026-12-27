package com.scaffold.modules.desktop.service

import com.scaffold.framework.param.ParamReader
import com.scaffold.modules.desktop.domain.DesktopContainers
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.network.service.ControllerException
import com.scaffold.modules.network.service.VirtualNetworkService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration

const val PARAM_NETWORK_IMAGE = "desktop.image.network"

/** 与 `compose.admin.yaml` 里 zerotier 服务的镜像一致，启用过虚拟网络服务的电脑上不用再下载。 */
const val DEFAULT_NETWORK_IMAGE = "zyclonite/zerotier:router-1.16.2"

/**
 * 桌面加入虚拟网络。每台加入的桌面多一个容器，由它连接虚拟网络，再把收到的连接转给桌面，见 [DesktopSpecs.network]。
 * 桌面和网关不知道它的存在，所以加入、退出和更换网络都不用重启桌面。
 */
@Component
class DesktopNetwork(
    private val engine: ContainerEngine,
    private val specs: DesktopSpecs,
    private val params: ParamReader,
    private val networks: VirtualNetworkService,
) {

    private fun image(): String = params.text(PARAM_NETWORK_IMAGE)?.trim() ?: DEFAULT_NETWORK_IMAGE

    /** 登记到网络 [networkId] 并写入 [instance]，由调用方保存。第一次加入时生成设备 ID，之后一直不变。 */
    fun join(instance: DesktopInstance, networkId: String) {
        val identity = instance.networkIdentity ?: newIdentity()
        val member = identity.substringBefore(':')
        instance.networkIp = networks.register(networkId, member, instance.instanceName)
        instance.networkId = networkId
        instance.networkMember = member
        instance.networkIdentity = identity
    }

    /** 从网络里移除桌面。虚拟网络服务不可用时只记录日志，不能因此删不掉桌面；留下的设备可以在「虚拟网络」里移除。 */
    fun leave(networkId: String?, member: String?) {
        if (networkId == null || member == null) return
        try {
            networks.unregister(networkId, member)
        } catch (ex: ControllerException) {
            log.warn("设备 {} 没有从虚拟网络 {} 移除：{}", member, networkId, ex.message)
        }
    }

    private fun newIdentity(): String {
        val image = image()
        pullIfMissing(image)
        val id = engine.createHelper(image, listOf("zerotier-idtool", "generate", IDENTITY_FILE))
        try {
            val exit = engine.runHelper(id, Duration.ofSeconds(60))
            val identity = engine.readFile(id, IDENTITY_FILE)?.toString(Charsets.US_ASCII)?.trim().orEmpty()
            if (exit != 0 || !IDENTITY.matches(identity)) throw EngineException("没有生成虚拟网络的设备 ID，请检查参数 $PARAM_NETWORK_IMAGE")
            return identity
        } finally {
            engine.remove(id)
        }
    }

    private fun pullIfMissing(image: String) {
        if (engine.imageId(image) == null) engine.pull(image) {}
    }

    /** 实际的容器和配置是否不一致。只看正在运行的桌面，停止的等启动时再处理。 */
    fun outdated(instance: DesktopInstance, containers: DesktopContainers): Boolean {
        if (containers.desktop?.running != true || !managed(containers)) return false
        val current = containers.network
        if (instance.networkId == null) return current != null
        return current == null || !current.running || current.labels[LABEL_HASH] != specs.network(instance, image()).labels[LABEL_HASH]
    }

    /** 让容器与配置一致：该有的创建并启动，不该有的删除。 */
    fun sync(instance: DesktopInstance, containers: DesktopContainers) {
        val current = containers.network
        // 接入后还没重建过的桌面不在自己的网络里，等重启后再加入
        if (instance.networkId == null || !managed(containers)) {
            current?.let { engine.remove(it.id) }
            return
        }
        val image = image()
        val spec = specs.network(instance, image)
        if (current != null && current.labels[LABEL_HASH] == spec.labels[LABEL_HASH]) {
            if (!current.running) engine.start(current.id)
            return
        }
        pullIfMissing(image)
        current?.let { engine.remove(it.id) }
        engine.start(engine.create(spec))
    }

    private fun managed(containers: DesktopContainers) = containers.gateway?.labels?.get(LABEL_ROLE) == ROLE_GATEWAY

    private companion object {
        val log = LoggerFactory.getLogger(DesktopNetwork::class.java)
        const val IDENTITY_FILE = "/tmp/identity.secret"

        /** 设备 ID、类型、公钥、私钥。 */
        val IDENTITY = Regex("[0-9a-f]{10}:0:[0-9a-f]{128}:[0-9a-f]{128}")
    }
}
