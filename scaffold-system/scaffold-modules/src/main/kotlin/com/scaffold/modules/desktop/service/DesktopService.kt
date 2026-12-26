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
import com.scaffold.framework.security.currentUsername
import com.scaffold.modules.desktop.domain.BackupManifest
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopStatus
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.NetworkCheck
import com.scaffold.modules.desktop.domain.ProxyType
import com.scaffold.modules.desktop.domain.RemoveScope
import com.scaffold.modules.desktop.domain.RuntimeSnapshot
import com.scaffold.modules.desktop.domain.RuntimeView
import com.scaffold.modules.desktop.engine.ContainerEngine
import com.scaffold.modules.desktop.engine.EngineException
import com.scaffold.modules.desktop.engine.decodeXwd
import com.scaffold.modules.desktop.engine.isVolumeName
import com.scaffold.modules.desktop.engine.thumbnail
import com.scaffold.modules.desktop.mapper.DesktopMapper
import org.slf4j.LoggerFactory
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

/** 桌面镜像都带有这个标签，见 `desktop/Dockerfile`。 */
private const val IMAGE_LABEL = "org.opencontainers.image.title"
private const val IMAGE_TITLE = "GoldCage"

private const val DEFAULT_ORDER = "t.id DESC"
private val SORTABLE = mapOf(
    "name" to "t.instance_name", "httpPort" to "t.http_port", "memoryMb" to "t.memory_mb", "createTime" to "t.create_time",
)

/** 远程桌面管理：配置的增删改查，以及对单台桌面的操作入口。容器的实际动作由 [DesktopOperator] 执行。 */
@Service
class DesktopService(
    private val mapper: DesktopMapper,
    private val engine: ContainerEngine,
    private val monitor: DesktopMonitor,
    private val operator: DesktopOperator,
    private val backups: DesktopBackups,
    private val specs: DesktopSpecs,
    private val params: ParamReader,
    private val passwordEncoder: PasswordEncoder,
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
        return PageResult.of(rows.map { it + ("runtime" to runtime[numberAsLong(it["id"])]) }, total, query)
    }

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
        return excelOf(
            "远程桌面",
            listOf("桌面名称", "状态", "主机名", "访问范围", "网页端口", "HTTPS 端口", "时区", "内存上限（MB）", "上游代理", "镜像", "创建人", "创建时间", "备注"),
            rows.map { row ->
                listOf(
                    row["name"], (runtime[numberAsLong(row["id"])]?.status ?: DesktopStatus.UNKNOWN).text, row["hostname"],
                    if (row["lanAccess"] == true) "局域网" else "仅本机", row["httpPort"], row["httpsPort"], row["timezone"], row["memoryMb"],
                    if (row["proxyType"] == ProxyType.DIRECT) "直连" else "${row["proxyType"]}://${row["proxyHost"]}:${row["proxyPort"]}",
                    row["image"], row["createBy"], row["createTime"], row["remark"],
                )
            },
        )
    }

    @DataScope
    fun snapshot(): RuntimeSnapshot = monitor.visible(monitor.snapshot(), DataScopeContext.current())

    @DataScope
    fun stream(): SseEmitter = monitor.stream(DataScopeContext.current())

    /** 新增表单的可选镜像与默认值；代理沿用最近一台可见的桌面，没有时取参数配置。 */
    @DataScope
    fun options(): Map<String, Any?> {
        val visible = mapper.selectVisibleIds(DataScopeContext.current()).toSet()
        val latest = mapper.selectAll().lastOrNull { it.id in visible }
        val images = desktopImages()
        val preferred = params.text("desktop.image.default")
        return mapOf(
            "images" to images,
            "defaults" to mapOf(
                "image" to (images.firstOrNull { it["name"] == preferred } ?: images.firstOrNull())?.get("name"),
                "hostname" to DesktopRules.randomHostname(),
                "timezone" to (latest?.timezone ?: "America/Los_Angeles"),
                "scale" to (latest?.scale ?: 1),
                "memoryMb" to params.int("desktop.memory.default", 6144),
                "httpPort" to freePort(emptySet()),
                "proxyType" to (latest?.proxyType ?: ProxyType.SOCKS5),
                "proxyHost" to (latest?.proxyHost ?: params.text("desktop.proxy.host") ?: "host.docker.internal"),
                "proxyPort" to (latest?.proxyPort ?: params.int("desktop.proxy.port", 7890)),
            ),
        )
    }

    /** 是否仍在使用内置的默认管理员密码。能控制 Docker 等同于能控制宿主机，页面据此提醒修改。 */
    fun usesDefaultPassword(): Boolean =
        mapper.selectAdminPasswordHash()?.let { passwordEncoder.matches("admin123", it) } ?: false

    // ── 配置 ──

    fun create(request: DesktopWriteRequest): IdResponse {
        val row = DesktopInstance().apply {
            instanceKey = DesktopRules.randomKey()
            hostname = DesktopRules.randomHostname()
            timezone = "America/Los_Angeles"
            memoryMb = params.int("desktop.memory.default", 6144)
            loginPassword = DesktopRules.randomPassword()
            image = params.text("desktop.image.default").orEmpty()
            proxyHost = params.text("desktop.proxy.host")
            proxyPort = params.int("desktop.proxy.port", 7890)
            // 卷名在桌面内的挂载信息里可见，所以用通用名字
            homeSource = "desktop_config_$instanceKey"
            skillsSource = "desktop_skills_$instanceKey"
            desktopSource = "desktop_files_$instanceKey"
            downloadsSource = "desktop_downloads_$instanceKey"
            codeSource = "desktop_code_$instanceKey"
        }
        DesktopRules.merge(row, request)
        if (request.httpPort == null) row.httpPort = freePort(setOfNotNull(row.httpsPort))
        DesktopRules.validate(row)
        requireDesktopImage(row.image)
        requireUnique(row)
        mapper.insert(row, currentUsername())
        monitor.touch()
        if (request.start == true) operator.start(row)
        return IdResponse(row.id)
    }

    /** 返回是否需要重启才能生效：只改名称、备注时不需要，调用方不应为此打断正在使用的桌面。 */
    @DataScope
    fun update(id: Long, request: DesktopWriteRequest): Boolean {
        val row = requireVisible(id)
        val image = row.image
        DesktopRules.merge(row, request)
        DesktopRules.validate(row)
        if (row.image != image) requireDesktopImage(row.image)
        requireUnique(row)
        mapper.updateConfig(row, currentUsername())
        monitor.touch()
        return row.appliedHash != specs.fingerprint(row, monitor.gatewayImage())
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
        if (DesktopBackups.volumesOf(instance).isEmpty()) throw BusinessException("这台桌面的数据都在宿主机目录里，请直接备份这些目录")
        val containers = engineCall { monitor.containersOf(instance) }
        if (containers.all.isEmpty() && instance.appliedHash == null) throw BusinessException("桌面还没有启动过，没有可以备份的数据")
        operator.backup(instance, note, currentUsername())
    }

    @DataScope
    fun restore(id: Long, key: String?) {
        val instance = requireVisible(id)
        val backup = requireBackup(key)
        val targets = backup.files.map { it.target }.toSet()
        val volumes = instance.sources().filter { (target, source) -> target in targets && isVolumeName(source) }.values
        if (volumes.isEmpty()) throw BusinessException("备份里的目录在这台桌面上都是宿主机目录，没有可以恢复的数据卷")
        // 恢复会清空数据卷，不能连带清掉别的桌面正在用的文件
        for (other in mapper.selectAll().filter { it.id != id }) {
            volumes.firstOrNull { it in other.sources().values }?.let {
                throw BusinessException("数据卷 $it 同时被「${other.instanceName}」使用，恢复会覆盖它的文件，请先在编辑中改用单独的数据卷")
            }
        }
        operator.restore(instance, backup)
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
    fun connection(id: Long): Map<String, Any?> {
        val instance = requireVisible(id)
        return mapOf(
            "loginUser" to instance.loginUser,
            "loginPassword" to instance.loginPassword,
            "httpPort" to instance.httpPort,
            "httpsPort" to instance.httpsPort,
            "lanAccess" to instance.lanAccess,
        )
    }

    @DataScope
    fun logs(id: Long, target: String, tail: Int): String {
        val containers = engineCall { monitor.containersOf(requireVisible(id)) }
        val container = when (target) {
            ROLE_DESKTOP -> containers.desktop
            ROLE_GATEWAY -> containers.gateway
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
    fun screen(id: Long): ByteArray {
        val instance = requireVisible(id)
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
            val taken = setOfNotNull(other.httpPort, other.httpsPort)
            setOfNotNull(row.httpPort, row.httpsPort).firstOrNull { it in taken }?.let {
                throw BusinessException("端口 $it 已分配给「${other.instanceName}」")
            }
            if (other.homeSource.equals(row.homeSource, ignoreCase = true)) {
                throw BusinessException("用户数据的存放位置已被「${other.instanceName}」使用，两台桌面不能共用")
            }
        }
    }

    private fun desktopImages(): List<Map<String, Any?>> = engineCall { engine.images() }
        .filter { it.labels[IMAGE_LABEL] == IMAGE_TITLE }
        .sortedByDescending { it.createdAt }
        .flatMap { image -> image.tags.map { mapOf("name" to it, "sizeBytes" to image.sizeBytes, "createdAt" to image.createdAt) } }

    /** 只允许本项目构建的镜像：其他镜像没有登录保护和隔离设置。 */
    private fun requireDesktopImage(image: String) {
        if (desktopImages().none { it["name"] == image }) {
            throw BusinessException("本机没有桌面镜像 $image，请先在项目目录执行 docker build -t $image desktop")
        }
    }

    private fun freePort(reserved: Set<Int>): Int {
        val taken = mapper.selectAll().flatMap { listOfNotNull(it.httpPort, it.httpsPort) }.toSet() + engineCall { engine.publishedPorts() } + reserved
        val start = params.int("desktop.port.start", 3100).coerceIn(1024, 65_000)
        return (start..65_535).firstOrNull { it !in taken } ?: throw BusinessException("没有可用端口，请调整参数 desktop.port.start")
    }

    companion object {
        private val log = LoggerFactory.getLogger(DesktopService::class.java)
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
