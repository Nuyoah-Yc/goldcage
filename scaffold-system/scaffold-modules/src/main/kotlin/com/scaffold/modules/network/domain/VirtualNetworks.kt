package com.scaffold.modules.network.domain

/**
 * 虚拟网络服务（ZeroTier 控制器）的状态。
 *
 * @property available 后端能否管理它；不能时 [message] 说明原因
 * @property online 它能否连上 ZeroTier 的公共服务器；连不上时，新设备找不到它，也就加入不了网络
 */
data class NetworkServiceView(val available: Boolean, val message: String? = null, val version: String? = null, val online: Boolean = false)

/**
 * 一个虚拟网络。
 *
 * @property id 16 位网络 ID，设备用它加入
 * @property subnet 网段；不是在后台创建、没有设置网段的为空
 * @property approval 新设备是否要批准后才能加入
 * @property devices 已批准的设备数，不含桌面
 * @property pending 等待批准的设备数
 * @property desktops 加入的桌面数
 */
data class NetworkView(
    val id: String,
    val name: String,
    val subnet: String?,
    val approval: Boolean,
    val createdAt: String?,
    val devices: Int,
    val pending: Int,
    val desktops: Int,
)

data class NetworkOverview(val service: NetworkServiceView, val networks: List<NetworkView>)

/** 新增桌面时可以选择的网络。 */
data class NetworkChoice(val id: String, val name: String, val subnet: String?)

/**
 * 网络里的一台设备。
 *
 * @property id 10 位设备 ID，由 ZeroTier 客户端生成
 * @property desktopId 是桌面时为桌面主键；桌面在桌面设置里加入和退出，这里不能修改
 * @property ip 虚拟网络里的地址；还没有分配时为空
 * @property online 最近几分钟内和虚拟网络服务通信过
 * @property source 设备连过来的公网或局域网地址，用来辨认是谁的设备；没有直接连到虚拟网络服务时为空
 */
data class DeviceView(
    val id: String,
    val name: String?,
    val desktopId: Long?,
    val approved: Boolean,
    val ip: String?,
    val online: Boolean,
    val source: String?,
    val createdAt: String?,
)

/**
 * 新增 / 修改网络，修改时未传的字段保持原值。
 *
 * @property subnet 网段，如 10.10.20.0/24；留空自动选择。创建后不能修改
 * @property approval 新设备是否要批准，默认要
 */
data class NetworkWriteRequest(val name: String? = null, val subnet: String? = null, val approval: Boolean? = null)

/**
 * 修改设备，未传的字段保持原值。设备还没有加入过时会提前登记，加入后直接可用。
 *
 * @property name 名称，空字符串表示清空
 * @property ip 固定地址，空字符串表示改回自动分配
 */
data class DeviceWriteRequest(val name: String? = null, val approved: Boolean? = null, val ip: String? = null)

/** 加入了虚拟网络的桌面。 */
class NetworkDesktop {
    var id: Long = 0
    var name: String = ""
    var networkId: String = ""
    var member: String = ""
}
