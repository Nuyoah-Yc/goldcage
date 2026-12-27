package com.scaffold.modules.network.controller

import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.modules.network.domain.DeviceView
import com.scaffold.modules.network.domain.DeviceWriteRequest
import com.scaffold.modules.network.domain.NetworkOverview
import com.scaffold.modules.network.domain.NetworkWriteRequest
import com.scaffold.modules.network.service.VirtualNetworkService
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

private const val MODULE = "虚拟网络"

@RestController
@RequestMapping("/api/networks")
class VirtualNetworkController(private val service: VirtualNetworkService) {

    /** 虚拟网络服务的状态和全部网络。 */
    @GetMapping
    @RequiresPermission("network:virtual:list")
    fun overview(): R<NetworkOverview> = R.success(service.overview())

    /** 返回新网络的 ID。 */
    @PostMapping
    @RequiresPermission("network:virtual:add")
    @OperLog(module = MODULE, action = "新增")
    @NoRepeatSubmit
    fun create(@RequestBody request: NetworkWriteRequest): R<Map<String, String>> = R.success(mapOf("id" to service.create(request)))

    @PutMapping("/{id}")
    @RequiresPermission("network:virtual:edit")
    @OperLog(module = MODULE, action = "修改")
    fun update(@PathVariable id: String, @RequestBody request: NetworkWriteRequest): R<Unit> {
        service.update(id, request)
        return R.ok()
    }

    @DeleteMapping("/{id}")
    @RequiresPermission("network:virtual:remove")
    @OperLog(module = MODULE, action = "删除")
    fun remove(@PathVariable id: String): R<Unit> {
        service.remove(id)
        return R.ok()
    }

    /** 网络里的设备，包括桌面和等待批准的。 */
    @GetMapping("/{id}/devices")
    @RequiresPermission("network:virtual:list")
    fun devices(
        @PathVariable id: String,
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) state: String?,
    ): R<PageResult<DeviceView>> = R.success(service.devices(id, query, keyword, state))

    /** 批准、改名和指定地址；也用来提前登记还没有加入的设备。 */
    @PutMapping("/{id}/devices/{deviceId}")
    @RequiresPermission("network:virtual:device")
    @OperLog(module = MODULE, action = "修改设备")
    fun saveDevice(@PathVariable id: String, @PathVariable deviceId: String, @RequestBody request: DeviceWriteRequest): R<Unit> {
        service.saveDevice(id, deviceId, request)
        return R.ok()
    }

    @DeleteMapping("/{id}/devices/{deviceId}")
    @RequiresPermission("network:virtual:device")
    @OperLog(module = MODULE, action = "移除设备")
    fun removeDevice(@PathVariable id: String, @PathVariable deviceId: String): R<Unit> {
        service.removeDevice(id, deviceId)
        return R.ok()
    }
}
