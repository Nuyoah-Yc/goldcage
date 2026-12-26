package com.scaffold.modules.desktop.domain

import java.time.Instant

/** 桌面的一位使用人；[active] 为 false 表示账号已停用。 */
data class DesktopUser(val desktopId: Long, val userId: Long, val nickname: String?, val username: String, val active: Boolean)

/** 分配给某人的一台桌面。 */
data class AssignedDesktop(val id: Long, val name: String)

/**
 * 使用人看到的桌面。只有打开和启停需要的内容：代理、镜像、容器名和原始错误属于管理信息，不下发。
 *
 * @property step 正在执行的步骤；没有操作时为空
 * @property problem 需要使用人知道的问题，已经换成对方能照做的说法
 * @property pendingRestart 重启后会应用管理员改过的设置
 */
data class MyDesktop(
    val id: Long,
    val name: String,
    val status: DesktopStatus,
    val step: String? = null,
    val problem: String? = null,
    val startedAt: Instant? = null,
    val pendingRestart: Boolean = false,
    val endpoint: DesktopEndpoint? = null,
    val network: DesktopNetworkView? = null,
    val usage: MyUsage? = null,
)

data class MyUsage(val cpuPercent: Double, val memoryBytes: Long, val memoryLimitBytes: Long)

/** 推送给使用人的完整内容；[available] 为 false 表示后台暂时连不上 Docker，状态不可用。 */
data class MyDesktopSnapshot(val available: Boolean, val desktops: List<MyDesktop>, val at: Instant)

private val BUSY = OperationKind.entries.map { it.status }.toSet()

/** 从管理端的实时状态 [view] 换成使用人看到的内容。 */
fun myDesktop(desktop: AssignedDesktop, view: RuntimeView?): MyDesktop {
    if (view == null) return MyDesktop(desktop.id, desktop.name, DesktopStatus.UNKNOWN)
    val busy = view.status in BUSY
    return MyDesktop(
        id = desktop.id,
        name = desktop.name,
        // 「未创建」只对管理员有意义，对使用人来说就是还没启动
        status = if (view.status == DesktopStatus.NOT_CREATED) DesktopStatus.STOPPED else view.status,
        // 初始化进度可能带有容器日志的原文，冒号之后的不下发
        step = view.step?.takeIf { busy }?.substringBefore('：'),
        problem = when {
            busy -> null
            view.status == DesktopStatus.ERROR -> "桌面出了问题，请重启试试；仍然不行时联系管理员"
            view.error != null -> "上一次操作没有成功，请重试；仍然不行时联系管理员"
            view.warning != null -> "桌面的网络可能有问题，如果打不开桌面或网页，请联系管理员"
            else -> null
        },
        startedAt = view.startedAt,
        pendingRestart = view.status == DesktopStatus.RUNNING && (view.pendingRestart || view.imageOutdated),
        endpoint = view.endpoint,
        network = view.network,
        usage = view.usage?.let { MyUsage(it.cpuPercent, it.memoryBytes, it.memoryLimitBytes) },
    )
}
