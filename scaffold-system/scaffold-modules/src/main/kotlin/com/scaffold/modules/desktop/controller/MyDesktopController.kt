package com.scaffold.modules.desktop.controller

import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.modules.desktop.domain.MyDesktopSnapshot
import com.scaffold.modules.desktop.service.MyDesktopService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

private const val MODULE = "我的桌面"

/** 使用人的接口：登录即可访问，不需要权限码，由 [MyDesktopService] 核对桌面是否分配给当前账号。 */
@RestController
@RequestMapping("/api/my/desktops")
class MyDesktopController(private val service: MyDesktopService) {

    @GetMapping
    fun list(): R<MyDesktopSnapshot> = R.success(service.snapshot())

    @GetMapping("/stream")
    fun stream(): ResponseEntity<SseEmitter> = eventStream(service.stream())

    @PostMapping("/{id}/start")
    @OperLog(module = MODULE, action = "启动")
    fun start(@PathVariable id: Long): R<Unit> {
        service.start(id)
        return R.ok()
    }

    @PostMapping("/{id}/stop")
    @OperLog(module = MODULE, action = "停止")
    fun stop(@PathVariable id: Long): R<Unit> {
        service.stop(id)
        return R.ok()
    }

    @PostMapping("/{id}/restart")
    @OperLog(module = MODULE, action = "重启")
    fun restart(@PathVariable id: Long): R<Unit> {
        service.restart(id)
        return R.ok()
    }

    @PostMapping("/{id}/connection")
    @OperLog(module = MODULE, action = "打开")
    fun connection(@PathVariable id: Long): R<Map<String, Any?>> = R.success(service.connection(id))

    @GetMapping("/{id}/screen")
    fun screen(@PathVariable id: Long): ResponseEntity<ByteArray> = screenshot(service.screen(id))
}
