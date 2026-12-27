package com.scaffold.modules.desktop.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.datascope.DataScope
import com.scaffold.framework.datascope.DataScopeContext
import com.scaffold.framework.param.ParamReader
import com.scaffold.framework.security.PermissionResolver
import com.scaffold.framework.security.currentUsername
import com.scaffold.modules.desktop.domain.BackupManifest
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.DesktopUser
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.NetworkCheck
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.domain.RemoveScope
import com.scaffold.modules.desktop.domain.RuntimeSnapshot
import com.scaffold.modules.desktop.domain.RuntimeView
import com.scaffold.modules.desktop.domain.SubscriptionPreviewRequest
import com.scaffold.modules.desktop.domain.SubscriptionView
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.decodeXwd
import com.scaffold.modules.desktop.engine.isVolumeName
import com.scaffold.modules.desktop.engine.thumbnail
import com.scaffold.modules.desktop.mapper.DesktopMapper
import com.scaffold.modules.desktop.mapper.HARDWARE_PREFIX
import com.scaffold.modules.network.service.VirtualNetworkService
import org.slf4j.LoggerFactory
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.ByteArrayInputStream
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import kotlin.concurrent.withLock

private const val DEFAULT_ORDER = "t.id DESC"
private val SORTABLE = mapOf(
    "name" to "t.instance_name", "memoryMb" to "t.memory_mb", "createTime" to "t.create_time",
)

/** 远程桌面管理：配置的增删改查，以及对单台桌面的操作入口。容器的实际动作由 [DesktopOperator] 执行。 */
@Service
class DesktopService(
    private val mapper: DesktopMapper,
    private val engine: ContainerEngine,
    private val monitor: DesktopMonitor,
    private val entry: DesktopEntry,
    private val operator: DesktopOperator,
    private val network: DesktopNetwork,
    private val networks: VirtualNetworkService,
    private val backups: DesktopBackups,
    private val subscriptions: DesktopSubscriptions,
    private val params: ParamReader,
    private val passwordEncoder: PasswordEncoder,
    private val permissions: PermissionResolver,
) {

    // ── 查询 ──

    @DataScope
    fun list(query: PageQuery, keyword: String?, status: String?): PageResult<Map<String, Any?>> {
        val runtime = monitor.snapshot().instances.associateBy { it.id }
        val ids = idsWithStatus(runtime, status) ?: return PageResult.of(emptyList(), 0, query)
        val scope = DataScopeContext.current()
        val filter = ids.takeIf { !status.isNullOrBlank() }
        val total = mapper.count(keyword, filter, scope)
        val rows = mapper.select(keyword, filter, scope, query.orderBy(DEFAULT_ORDER, SORTABLE), query.offset(), query.normalizedPageSize())
        val users = usersOf(rows)
        return PageResult.of(
            rows.map { row -> numberAsLong(row["id"]).let { row + mapOf("runtime" to runtime[it], "users" to users[it].orEmpty()) } }, total, query,
        )
    }

    private fun usersOf(rows: List<Map<String, Any?>>): Map<Long, List<DesktopUser>> =
        if (rows.isEmpty()) emptyMap() else mapper.selectUsers(rows.map { numberAsLong(it["id"]) }).groupBy { it.desktopId }

    /** 状态不在数据库里，先按实时状态取出 ID；没有符合的桌面时返回 null。 */
    private fun idsWithStatus(runtime: Map<Long, RuntimeView>, status: String?): Set<Long>? {
        if (status.isNullOrBlank()) return emptySet()
        val wanted = DesktopStatus.of(status) ?: throw BusinessException("不支持的状态：$status")
        return runtime.values.filter { it.status == wanted }.map { it.id }.toSet().ifEmpty { null }
    }

    @DataScope
    fun export(query: PageQuery, keyword: String?, status: String?): ByteArray {
        val runtime = monitor.snapshot().instances.associateBy { it.id }
        val ids = idsWithStatus(runtime, status)
        val rows = if (ids == null) emptyList() else {
            mapper.select(keyword, ids.takeIf { !status.isNullOrBlank() }, DataScopeContext.current(), query.orderBy(DEFAULT_ORDER, SORTABLE), 0, EXPORT_LIMIT)
        }
        val users = usersOf(rows)
        return excelOf(
            "远程桌面",
            listOf("桌面名称", "状态", "使用人", "主机名", "访问范围", "时区", "内存上限（MB）", "上网方式", "数据卷", "创建人", "创建时间", "备注"),
            rows.map { row ->
                listOf(
                    row["name"], (runtime[numberAsLong(row["id"])]?.status ?: DesktopStatus.UNKNOWN).text,
                    users[numberAsLong(row["id"])].orEmpty().joinToString("、") { it.nickname ?: it.username }, row["hostname"],
                    if (row["lanAccess"] == true) "局域网" else "仅本机", row["timezone"], row["memoryMb"],
                    when (row["proxyType"]) {
                        ProxyType.DIRECT -> "直连"
                        ProxyType.SUBSCRIPTION -> "订阅 ${row["subscriptionHost"]} · ${row["proxyNode"] ?: "自动选择"}"
                        else -> "${row["proxyType"]}://${row["proxyHost"]}:${row["proxyPort"]}"
                    },
                    row["dataVolume"], row["createBy"], row["createTime"], row["remark"],
                )
            },
        )
    }

    @DataScope
    fun snapshot(): RuntimeSnapshot = monitor.visible(monitor.snapshot(), DataScopeContext.current())

    @DataScope
    fun stream(): SseEmitter = monitor.stream(DataScopeContext.current())

    /** 新增表单的默认值、所用镜像和可以继续使用的旧数据；代理沿用最近一台可见的桌面，没有时取参数配置。 */
    @DataScope
    fun options(): Map<String, Any?> {
        val visible = mapper.selectVisibleIds(DataScopeContext.current()).toSet()
        val latest = mapper.selectAll().lastOrNull { it.id in visible }
        val image = monitor.desktopImage()
        // 知道网络 ID 就能申请加入，所以只告诉能新增或编辑桌面的人
        val choices = if (mayConfigure()) networks.choices() else null
        return mapOf(
            "image" to mapOf("name" to image, "available" to engineCall { monitor.isDesktopImage(engine.image(image)) }),
            // 没有分配权限时不下发账号名单
            "users" to if (mayAssign()) mapper.selectAssignable(DataScopeContext.current()) else null,
            "hardware" to mapper.selectHardware(),
            "retained" to retained().map { mapOf("id" to it.id, "name" to it.instanceName, "volume" to it.dataVolume) },
            // 为空表示虚拟网络服务不可用，或者没有权限选择
            "networks" to choices,
            "defaults" to mapOf(
                "hostname" to DesktopRules.randomHostname(),
                "timezone" to (latest?.timezone ?: "America/Los_Angeles"),
                "scale" to (latest?.scale ?: 1),
                "memoryMb" to params.int("desktop.memory.default", 6144),
                "proxyType" to (latest?.proxyType ?: ProxyType.SOCKS5),
                "proxyHost" to (latest?.proxyHost ?: params.text("desktop.proxy.host") ?: "host.docker.internal"),
                "proxyPort" to (latest?.proxyPort ?: params.int("desktop.proxy.port", 7890)),
                // 有网络就默认加入：沿用最近一台桌面的，没有时用第一个
                "networkId" to (choices?.firstOrNull { it.id == latest?.networkId } ?: choices?.firstOrNull())?.id,
            ),
        )
    }

    /** 上一次核对过的密码摘要和结果。 */
    @Volatile
    private var checkedPassword: Pair<String, Boolean>? = null

    /**
     * 是否仍在使用内置的默认管理员密码。能控制 Docker 等同于能控制宿主机，页面据此提醒修改。
     * 每次打开页面都会查询，而比对密码故意设计得很慢，所以密码没变时沿用上次的结果。
     */
    fun usesDefaultPassword(): Boolean {
        val hash = mapper.selectAdminPasswordHash() ?: return false
        checkedPassword?.takeIf { it.first == hash }?.let { return it.second }
        return passwordEncoder.matches("admin123", hash).also { checkedPassword = hash to it }
    }

    // ── 配置 ──

    private fun applyConfig(row: DesktopInstance, request: DesktopWriteRequest) {
        DesktopRules.merge(row, request)
        DesktopRules.validate(row)
        if (request.hardwareKey != null) {
            row.hardwareJson = row.hardwareKey?.let { params.text(HARDWARE_PREFIX + it) }
            // 镜像不支持时，保存后既不能重启也不能备份，所以现在就提示重新构建
            if (row.hardwareKey != null) engineCall { monitor.requireDesktopImage(row) }
        }
        DesktopRules.hardwareConfig(row)
    }

    @DataScope
    fun create(request: DesktopWriteRequest): IdResponse {
        val row = DesktopInstance().apply {
            instanceKey = DesktopRules.randomKey()
            hostname = DesktopRules.randomHostname()
            timezone = "America/Los_Angeles"
            memoryMb = params.int("desktop.memory.default", 6144)
            loginPassword = DesktopRules.randomPassword()
            proxyHost = params.text("desktop.proxy.host")
            proxyPort = params.int("desktop.proxy.port", 7890)
            dataVolume = DesktopRules.volumeName(instanceKey)
        }
        request.retained?.let { id ->
            val old = retained().firstOrNull { it.id == id } ?: throw BusinessException("保留的数据不存在，或已被其他桌面使用")
            row.dataVolume = old.dataVolume
            row.importSources = old.importSources
            // 没有原来的钥匙环口令，保存的登录状态无法解锁
            row.keyringPassword = old.keyringPassword
        }
        applyConfig(row, request)
        val image = monitor.desktopImage()
        if (!engineCall { monitor.isDesktopImage(engine.image(image)) }) throw BusinessException("本机没有桌面镜像 $image，请先在项目目录执行 docker build -t $image desktop")
        requireUnique(row)
        val users = request.userIds.orEmpty().toSet()
        requireAssignable(emptySet(), users)
        trimToNull(request.networkId)?.let { id -> engineCall { network.join(row, id) } }
        try {
            mapper.insert(row, currentUsername())
        } catch (ex: RuntimeException) {
            network.leave(row.networkId, row.networkMember)
            throw ex
        }
        users.forEach { mapper.insertUser(row.id, it, currentUsername()) }
        monitor.touch()
        if (request.start == true) operator.start(row)
        return IdResponse(row.id)
    }

    /** 返回是否需要重启才能生效：只改名称、备注时不需要，调用方不应为此打断正在使用的桌面。 */
    @DataScope
    fun update(id: Long, request: DesktopWriteRequest): Boolean {
        val row = requireVisible(id)
        val (url, node) = row.subscriptionUrl to row.proxyNode
        val before = mapper.selectUserIds(id).toSet()
        val users = request.userIds?.toSet() ?: before
        requireAssignable(before, users)
        // 被移除的人可能记下了桌面网页的密码，换掉才能真正收回；重启后生效
        if ((before - users).isNotEmpty()) row.loginPassword = DesktopRules.randomPassword()
        applyConfig(row, request)
        requireUnique(row)
        val networkBefore = row.networkId
        switchNetwork(row, request.networkId)
        mapper.updateConfig(row, currentUsername())
        if (row.networkId != networkBefore) {
            network.leave(networkBefore, row.networkMember)
            operator.refreshVirtualNetwork(id)
        }
        (before - users).forEach { mapper.deleteUser(id, it) }
        (users - before).forEach { mapper.insertUser(id, it, currentUsername()) }
        monitor.touch()
        val restartRequired = row.appliedHash != monitor.fingerprint(row)
        // 换了订阅要重启才生效，在那之前不去动正在使用的节点
        if (row.subscribed && row.subscriptionUrl == url && row.proxyNode != node) switchNode(row, restartRequired)
        return restartRequired
    }

    /** 换节点立即生效，不用重启桌面。桌面没有在运行时什么也不做，启动时会按配置选定。 */
    private fun switchNode(row: DesktopInstance, restartRequired: Boolean) {
        val problem = try {
            val proxy = monitor.containersOf(row).proxy?.takeIf { it.running } ?: return
            if (restartRequired) {
                // 之前换过订阅但还没有重启时，代理用的仍是原来的订阅，里面没有新节点是正常的，不打断正在使用的节点
                if (subscriptions.select(proxy.id, row.proxyNode)) operator.recheckNetwork(row)
                return
            }
            val applied = operator.applyNode(row.id, proxy.id)
            operator.recheckNetwork(row)
            if (applied) return
            "节点「${row.proxyNode}」不在订阅里，桌面已断网，请更新订阅后重新选择"
        } catch (ex: EngineException) {
            ex.message
        }
        throw BusinessException("配置已保存，但没能切换节点：$problem")
    }

    private fun switchNetwork(row: DesktopInstance, networkId: String?) {
        if (networkId == null) return
        val wanted = trimToNull(networkId)
        if (wanted == row.networkId) return
        if (wanted != null) return engineCall { network.join(row, wanted) }
        row.networkId = null
        row.networkIp = null
    }

    private fun mayAssign(): Boolean = permissions.hasPermission(currentUsername(), PERMISSION_ASSIGN)

    private fun mayConfigure(): Boolean = currentUsername().let { permissions.hasPermission(it, PERMISSION_ADD) || permissions.hasPermission(it, PERMISSION_EDIT) }

    /** 使用人有变化时才校验：只改其他配置不需要分配权限；原有的使用人不在自己的管理范围内也可以保留。 */
    private fun requireAssignable(before: Set<Long>, after: Set<Long>) {
        if (before == after) return
        if (!mayAssign()) throw BusinessException("没有分配使用人的权限")
        val allowed = mapper.selectAssignable(DataScopeContext.current()).map { numberAsLong(it["id"]) }.toSet()
        if (!allowed.containsAll(after - before)) throw BusinessException("选择的使用人不存在、已停用，或不在你的管理范围内")
    }

    // ── 操作 ──

    @DataScope
    fun start(id: Long) = operator.start(requireVisible(id))

    @DataScope
    fun stop(id: Long) = operator.stop(requireVisible(id))

    @DataScope
    fun restart(id: Long) = operator.restart(requireVisible(id))

    @DataScope
    fun remove(id: Long, scope: RemoveScope) {
        val instance = requireVisible(id)
        if (scope == RemoveScope.RECORD && instance.composeProject == null) {
            throw BusinessException("只有接入后还没重建过的桌面可以只移出管理")
        }
        operator.remove(instance, scope, currentUsername())
    }

    // ── 订阅 ──

    /** 新增或修改桌面时，保存之前先读取节点。没有填写新链接时使用已保存的，页面拿不到原来的链接。 */
    @DataScope
    fun previewSubscription(request: SubscriptionPreviewRequest): SubscriptionView {
        val permission = if (request.id == null) PERMISSION_ADD else PERMISSION_EDIT
        if (!permissions.hasPermission(currentUsername(), permission)) throw AccessDeniedException("没有访问权限")
        val saved = request.id?.let { requireVisible(it).subscriptionUrl }
        val url = DesktopRules.requireSubscriptionUrl(trimToNull(request.url) ?: saved)
        return engineCall { subscriptions.preview(url) }
    }

    /** 正在使用的订阅和各节点的延迟；桌面没有在运行，或没有使用订阅时为空。 */
    @DataScope
    fun subscription(id: Long): SubscriptionView? {
        val instance = requireVisible(id)
        return engineCall { runningProxy(instance)?.let { subscriptions.read(it, instance.proxyNode) } }
    }

    @DataScope
    fun testNodes(id: Long): SubscriptionView = withProxy(id) { proxy, instance -> subscriptions.test(proxy, instance.proxyNode) }

    @DataScope
    fun refreshSubscription(id: Long): SubscriptionView = withProxy(id) { proxy, instance ->
        subscriptions.refresh(proxy, instance.proxyNode) {
            // 换过订阅但还没有重启时，不动正在使用的节点
            if (monitor.applied(instance)) operator.applyNode(id, proxy)
        }.also { operator.recheckNetwork(instance) }
    }

    private fun withProxy(id: Long, action: (String, DesktopInstance) -> SubscriptionView): SubscriptionView {
        val instance = requireVisible(id)
        return engineCall { action(runningProxy(instance) ?: throw EngineException("桌面没有在运行，或没有使用订阅"), instance) }
    }

    private fun runningProxy(instance: DesktopInstance): String? = monitor.containersOf(instance).proxy?.takeIf { it.healthy }?.id

    // ── 备份与恢复 ──

    /** 数据权限范围内的备份，包括已删除的桌面留下的；不含钥匙环口令。 */
    @DataScope
    fun backups(): List<Map<String, Any?>> = visibleBackups().map { backup ->
        mapOf(
            "key" to backup.key, "desktopKey" to backup.desktopKey, "desktopName" to backup.desktopName, "createdAt" to backup.createdAt,
            "operator" to backup.operator, "remark" to backup.remark,
            "sizeBytes" to backup.files.sumOf { it.sizeBytes }, "targets" to backup.files.map { DesktopBackups.label(it.target) },
        )
    }

    @DataScope
    fun backup(id: Long, remark: String?) {
        val instance = requireVisible(id)
        val note = trimToNull(remark)
        if ((note?.length ?: 0) > 200) throw BusinessException("备注不能超过 200 个字符")
        if (instance.imports().values.any { !isVolumeName(it) }) throw BusinessException("这台桌面还有宿主机目录没有合并进数据卷，请先重启桌面再备份")
        val containers = engineCall { monitor.containersOf(instance) }
        if (containers.all.isEmpty() && instance.appliedHash == null) throw BusinessException("桌面还没有启动过，没有可以备份的数据")
        operator.backup(instance, note, currentUsername())
    }

    @DataScope
    fun restore(id: Long, key: String?) {
        val instance = requireVisible(id)
        operator.restore(instance, requireBackup(key))
    }

    @DataScope
    fun removeBackup(key: String) {
        if (!engineCall { backups.delete(requireBackup(key)) }) throw BusinessException("正在用这份备份恢复桌面，不能删除")
    }

    private fun visibleBackups(): List<BackupManifest> {
        val scope = DataScopeContext.current()
        if (scope.isAllScope) return backups.list()
        val owners = mapper.selectVisibleOwners(scope).toSet()
        return backups.list().filter { it.owner.lowercase() in owners }
    }

    private fun requireBackup(key: String?): BackupManifest {
        val backup = key?.let(backups::find)
        val scope = DataScopeContext.current()
        if (backup == null || !scope.isAllScope && backup.owner.lowercase() !in mapper.selectVisibleOwners(scope)) throw BusinessException("备份不存在或已删除")
        return backup
    }

    // ── 查看 ──

    /** 登录信息只在用户主动打开或查看时返回，不随列表下发。 */
    @DataScope
    fun connection(id: Long): Map<String, Any?> = connectionOf(requireVisible(id))

    /** 改过密码但还没有重启时，正在运行的桌面仍用原来的，所以以容器为准。 */
    internal fun connectionOf(instance: DesktopInstance): Map<String, Any?> {
        val containers = engineCall { monitor.containersOf(instance) }
        val applied = containers.desktop?.env.orEmpty()
        return mapOf(
            "loginUser" to (applied["CUSTOM_USER"] ?: instance.loginUser),
            "loginPassword" to (applied["PASSWORD"] ?: instance.loginPassword),
            "endpoint" to engineCall { entry.endpoint(instance, containers.gateway) },
        )
    }

    @DataScope
    fun logs(id: Long, target: String, tail: Int): String {
        val containers = engineCall { monitor.containersOf(requireVisible(id)) }
        val container = when (target) {
            ROLE_DESKTOP -> containers.desktop
            ROLE_GATEWAY -> containers.gateway
            ROLE_NETWORK -> containers.network
            else -> throw BusinessException("不支持的日志来源：$target")
        } ?: return ""
        return engineCall { engine.logs(container.id, tail.coerceIn(1, 2000)) }
    }

    @DataScope
    fun checkNetwork(id: Long): NetworkCheck = engineCall { operator.checkNetwork(monitor.containersOf(requireVisible(id))) }

    // ── 画面预览 ──

    private class Screen(val at: Instant, val image: ByteArray)

    private val screens = ConcurrentHashMap<Long, Screen>()
    private val screenLocks = ConcurrentHashMap<Long, ReentrantLock>()

    /** 当前画面的缩略图（JPEG）；几秒内重复请求直接用上一张，多人同时查看也只截一次。 */
    @DataScope
    fun screen(id: Long): ByteArray = screenOf(requireVisible(id))

    internal fun screenOf(instance: DesktopInstance): ByteArray {
        val id = instance.id
        return screenLocks.computeIfAbsent(id) { ReentrantLock() }.withLock {
            screens[id]?.takeIf { it.at.isAfter(Instant.now().minus(SCREEN_TTL)) }?.let { return@withLock it.image }
            val image = engineCall {
                val desktop = monitor.containersOf(instance).desktop?.takeIf { it.running } ?: throw EngineException("桌面没有在运行")
                val result = engine.exec(desktop.id, listOf("sh", "-c", SCREEN_SCRIPT), user = "abc")
                if (result.exitCode != 0 || result.output.isEmpty()) throw EngineException("桌面画面还没有就绪")
                val raw = GZIPInputStream(ByteArrayInputStream(result.output)).use { it.readAllBytes() }
                if (raw.isEmpty()) throw EngineException("桌面画面还没有就绪")
                thumbnail(decodeXwd(raw), SCREEN_WIDTH)
            }
            // 顺便清掉没人再看的旧画面，删除的桌面不会一直占着内存
            screens.values.removeIf { it.at.isBefore(Instant.now().minus(SCREEN_KEEP)) }
            screens[id] = Screen(Instant.now(), image)
            image
        }
    }

    // ── 校验 ──

    /** 写操作和敏感信息都要校验数据权限；调用方法必须标注 [DataScope]。 */
    private fun requireVisible(id: Long): DesktopInstance {
        if (mapper.countVisible(id, DataScopeContext.current()) == 0L) throw BusinessException("桌面不存在或已删除")
        return mapper.selectById(id) ?: throw BusinessException("桌面不存在或已删除")
    }

    internal fun requireUnique(row: DesktopInstance) {
        for (other in mapper.selectAll().filter { it.id != row.id }) {
            if (other.instanceName.equals(row.instanceName, ignoreCase = true)) throw BusinessException("桌面名称已存在")
            if (other.dataVolume == row.dataVolume) throw BusinessException("数据卷 ${row.dataVolume} 已被「${other.instanceName}」使用，两台桌面不能共用")
        }
    }

    /** 删除桌面时选择保留、现在还在的数据。 */
    private fun retained(): List<DesktopInstance> {
        val deleted = mapper.selectDeleted(DataScopeContext.current())
        if (deleted.isEmpty()) return emptyList()
        val volumes = engineCall { engine.volumes() }
        // 同一个数据卷可能先后用于多台桌面，只取最近的一台；只移出管理的桌面，容器还在使用它的数据
        return deleted.filter { it.dataVolume in volumes }.distinctBy { it.dataVolume }.filter { engineCall { monitor.containersOf(it) }.all.isEmpty() }
    }

    companion object {
        private val log = LoggerFactory.getLogger(DesktopService::class.java)
        private const val PERMISSION_ADD = "desktop:instance:add"
        private const val PERMISSION_EDIT = "desktop:instance:edit"
        private const val PERMISSION_ASSIGN = "desktop:instance:assign"
        private const val SCREEN_WIDTH = 720
        private val SCREEN_TTL: Duration = Duration.ofSeconds(3)
        private val SCREEN_KEEP: Duration = Duration.ofMinutes(1)

        /** 截图需要 X 服务器的授权文件，从桌面进程的环境变量取得。 */
        private val SCREEN_SCRIPT = """
            p=${'$'}(pgrep -x 'plasmashell|xfce4-session' | head -n 1); [ -n "${'$'}p" ] || exit 3
            env=${'$'}(tr '\0' '\n' < "/proc/${'$'}p/environ")
            XAUTHORITY=${'$'}(printf '%s\n' "${'$'}env" | sed -n 's/^XAUTHORITY=//p'); export XAUTHORITY
            DISPLAY=${'$'}(printf '%s\n' "${'$'}env" | sed -n 's/^DISPLAY=//p'); export DISPLAY
            xwd -root -silent | gzip -1
        """.trimIndent()

        internal fun <T> engineCall(block: () -> T): T = try {
            block()
        } catch (ex: EngineException) {
            log.info("容器引擎操作失败：{}", ex.message, ex.cause)
            throw BusinessException(ex.message ?: "容器引擎不可用")
        }
    }
}
