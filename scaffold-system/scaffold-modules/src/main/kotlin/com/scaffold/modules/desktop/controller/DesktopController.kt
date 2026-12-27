package com.scaffold.modules.desktop.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.modules.desktop.domain.BackupRequest
import com.scaffold.modules.desktop.domain.DesktopAdoptRequest
import com.scaffold.modules.desktop.domain.DesktopWriteRequest
import com.scaffold.modules.desktop.domain.NetworkCheck
import com.scaffold.modules.desktop.domain.RemoveScope
import com.scaffold.modules.desktop.domain.RestoreRequest
import com.scaffold.modules.desktop.domain.RuntimeSnapshot
import com.scaffold.modules.desktop.domain.SubscriptionPreviewRequest
import com.scaffold.modules.desktop.domain.SubscriptionView
import com.scaffold.modules.desktop.service.DesktopAdoption
import com.scaffold.modules.desktop.service.DesktopService
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

private const val MODULE = "远程桌面管理"

internal fun screenshot(image: ByteArray): ResponseEntity<ByteArray> =
    ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(image)

internal fun eventStream(emitter: SseEmitter): ResponseEntity<SseEmitter> = ResponseEntity.ok()
    .contentType(MediaType.TEXT_EVENT_STREAM)
    .cacheControl(CacheControl.noStore())
    // nginx 默认会攒够一块再转发，推送需要逐条到达
    .header("X-Accel-Buffering", "no")
    .body(emitter)

@RestController
@RequestMapping("/api/desktop")
class DesktopController(private val service: DesktopService, private val adoption: DesktopAdoption) {

    @GetMapping("/instances")
    @RequiresPermission("desktop:instance:list")
    fun list(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: String?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.list(query, keyword, status))

    @GetMapping("/instances/export")
    @RequiresPermission("desktop:instance:list")
    fun export(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: String?,
    ): ResponseEntity<ByteArray> = excelAttachment("desktops.xlsx", service.export(query, keyword, status))

    @GetMapping("/instances/options")
    @RequiresPermission("desktop:instance:list")
    fun options(): R<Map<String, Any?>> = R.success(service.options())

    @PostMapping("/instances")
    @RequiresPermission("desktop:instance:add")
    @OperLog(module = MODULE, action = "新增", maskFields = ["subscriptionUrl"])
    @NoRepeatSubmit
    fun create(@RequestBody request: DesktopWriteRequest): R<IdResponse> = R.success(service.create(request))

    /** `restartRequired` 说明新配置是否要重启桌面才生效。 */
    @PutMapping("/instances/{id}")
    @RequiresPermission("desktop:instance:edit")
    @OperLog(module = MODULE, action = "修改", maskFields = ["subscriptionUrl"])
    fun update(@PathVariable id: Long, @RequestBody request: DesktopWriteRequest): R<Map<String, Boolean>> =
        R.success(mapOf("restartRequired" to service.update(id, request)))

    /** 在后台删除，完成后该桌面从实时状态中消失；失败原因记录在桌面的 error 中。 */
    @DeleteMapping("/instances/{id}")
    @RequiresPermission("desktop:instance:remove")
    @OperLog(module = MODULE, action = "删除")
    fun remove(@PathVariable id: Long, @RequestParam(defaultValue = "CONTAINER") scope: RemoveScope): R<Unit> {
        service.remove(id, scope)
        return R.ok()
    }

    @PostMapping("/instances/{id}/start")
    @RequiresPermission("desktop:instance:operate")
    @OperLog(module = MODULE, action = "启动")
    fun start(@PathVariable id: Long): R<Unit> {
        service.start(id)
        return R.ok()
    }

    @PostMapping("/instances/{id}/stop")
    @RequiresPermission("desktop:instance:operate")
    @OperLog(module = MODULE, action = "停止")
    fun stop(@PathVariable id: Long): R<Unit> {
        service.stop(id)
        return R.ok()
    }

    @PostMapping("/instances/{id}/restart")
    @RequiresPermission("desktop:instance:operate")
    @OperLog(module = MODULE, action = "重启")
    fun restart(@PathVariable id: Long): R<Unit> {
        service.restart(id)
        return R.ok()
    }

    /** 备份、恢复都在后台执行，期间桌面会关闭；进度看实时状态。 */
    @PostMapping("/instances/{id}/backup")
    @RequiresPermission("desktop:instance:backup")
    @OperLog(module = MODULE, action = "备份")
    fun backup(@PathVariable id: Long, @RequestBody request: BackupRequest): R<Unit> {
        service.backup(id, request.remark)
        return R.ok()
    }

    @PostMapping("/instances/{id}/restore")
    @RequiresPermission("desktop:instance:backup")
    @OperLog(module = MODULE, action = "恢复备份")
    fun restore(@PathVariable id: Long, @RequestBody request: RestoreRequest): R<Unit> {
        service.restore(id, request.backup)
        return R.ok()
    }

    @GetMapping("/backups")
    @RequiresPermission("desktop:instance:backup")
    fun backups(): R<List<Map<String, Any?>>> = R.success(service.backups())

    @DeleteMapping("/backups/{key}")
    @RequiresPermission("desktop:instance:backup")
    @OperLog(module = MODULE, action = "删除备份")
    fun removeBackup(@PathVariable key: String): R<Unit> {
        service.removeBackup(key)
        return R.ok()
    }

    /** 打开桌面所需的登录信息；含密码，单独授权并记录日志。 */
    @PostMapping("/instances/{id}/connection")
    @RequiresPermission("desktop:instance:connect")
    @OperLog(module = MODULE, action = "获取登录信息")
    fun connection(@PathVariable id: Long): R<Map<String, Any?>> = R.success(service.connection(id))

    @PostMapping("/instances/{id}/network-check")
    @RequiresPermission("desktop:instance:operate")
    fun checkNetwork(@PathVariable id: Long): R<NetworkCheck> = R.success(service.checkNetwork(id))

    /** 保存之前读取订阅里的节点并测速，要等十几秒；需要新增或编辑权限，由服务层按有没有 `id` 判断。 */
    @PostMapping("/subscription/preview")
    @RequiresPermission("desktop:instance:list")
    fun previewSubscription(@RequestBody request: SubscriptionPreviewRequest): R<SubscriptionView> = R.success(service.previewSubscription(request))

    /** 正在使用的节点、各节点的延迟和剩余流量；桌面没有在运行，或没有使用订阅时为空。换节点用修改接口的 `proxyNode`。 */
    @GetMapping("/instances/{id}/subscription")
    @RequiresPermission("desktop:instance:list")
    fun subscription(@PathVariable id: Long): R<SubscriptionView?> = R.success(service.subscription(id))

    @PostMapping("/instances/{id}/subscription/test")
    @RequiresPermission("desktop:instance:operate")
    fun testNodes(@PathVariable id: Long): R<SubscriptionView> = R.success(service.testNodes(id))

    @PostMapping("/instances/{id}/subscription/refresh")
    @RequiresPermission("desktop:instance:operate")
    @OperLog(module = MODULE, action = "更新订阅")
    fun refreshSubscription(@PathVariable id: Long): R<SubscriptionView> = R.success(service.refreshSubscription(id))

    @GetMapping("/instances/{id}/logs")
    @RequiresPermission("desktop:instance:log")
    fun logs(
        @PathVariable id: Long,
        @RequestParam(defaultValue = "desktop") target: String,
        @RequestParam(defaultValue = "200") tail: Int,
    ): R<String> = R.success(service.logs(id, target, tail))

    @GetMapping("/instances/{id}/screen")
    @RequiresPermission("desktop:instance:screen")
    fun screen(@PathVariable id: Long): ResponseEntity<ByteArray> = screenshot(service.screen(id))

    @GetMapping("/runtime")
    @RequiresPermission("desktop:instance:list")
    fun runtime(): R<RuntimeSnapshot> = R.success(service.snapshot())

    /** 实时状态推送（SSE）：容器状态一有变化立即推送，平时约每两秒一次。 */
    @GetMapping("/runtime/stream")
    @RequiresPermission("desktop:instance:list")
    fun stream(): ResponseEntity<SseEmitter> = eventStream(service.stream())

    @GetMapping("/notice")
    @RequiresPermission("desktop:instance:list")
    fun notice(): R<Map<String, Boolean>> = R.success(mapOf("defaultPassword" to service.usesDefaultPassword()))

    @GetMapping("/adoption")
    @RequiresPermission("desktop:instance:adopt")
    fun candidates(): R<List<Map<String, Any?>>> = R.success(adoption.candidates())

    @PostMapping("/adoption")
    @RequiresPermission("desktop:instance:adopt")
    @OperLog(module = MODULE, action = "接入")
    @NoRepeatSubmit
    fun adopt(@RequestBody request: DesktopAdoptRequest): R<Map<String, Any?>> = R.success(adoption.adopt(request))
}
