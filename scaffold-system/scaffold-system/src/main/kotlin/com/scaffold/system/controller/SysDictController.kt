package com.scaffold.system.controller

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.domain.R
import com.scaffold.framework.audit.OperLog
import com.scaffold.framework.repeat.NoRepeatSubmit
import com.scaffold.framework.security.RequiresPermission
import com.scaffold.framework.web.excelAttachment
import com.scaffold.system.domain.dto.DictDataWriteRequest
import com.scaffold.system.domain.dto.DictTypeWriteRequest
import com.scaffold.system.service.SysDictService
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

@RestController
@RequestMapping("/api/system")
class SysDictController(private val service: SysDictService) {

    @GetMapping("/dict/types/export")
    @RequiresPermission("system:dict:list")
    fun exportDictTypes(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): ResponseEntity<ByteArray> = excelAttachment("dict-types.xlsx", service.exportDictTypes(query, keyword, status))

    @GetMapping("/dict/types")
    @RequiresPermission("system:dict:list")
    fun dictTypes(
        query: PageQuery,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) status: Int?,
    ): R<PageResult<Map<String, Any?>>> = R.success(service.dictTypes(query, keyword, status))

    /** 业务下拉选项：登录即可访问，只返回启用字典的启用项 */
    @GetMapping("/dict/options/{dictType}")
    fun dictOptions(@PathVariable dictType: String): R<List<Map<String, Any?>>> =
        R.success(service.dictOptions(dictType))

    @GetMapping("/dict/data/{dictType}")
    @RequiresPermission("system:dict:list")
    fun dictData(@PathVariable dictType: String): R<List<Map<String, Any?>>> = R.success(service.dictData(dictType))

    @PostMapping("/dict/types")
    @RequiresPermission("system:dict:add")
    @OperLog(module = "字典管理", action = "新增字典类型")
    @NoRepeatSubmit
    fun createDictType(@RequestBody request: DictTypeWriteRequest): R<IdResponse> =
        R.success(service.createDictType(request))

    @PutMapping("/dict/types/{id}")
    @RequiresPermission("system:dict:edit")
    @OperLog(module = "字典管理", action = "修改字典类型")
    fun updateDictType(@PathVariable id: Long, @RequestBody request: DictTypeWriteRequest): R<Unit> {
        service.updateDictType(id, request)
        return R.ok()
    }

    @DeleteMapping("/dict/types/{id}")
    @RequiresPermission("system:dict:remove")
    @OperLog(module = "字典管理", action = "删除字典类型")
    fun deleteDictType(@PathVariable id: Long): R<Unit> {
        service.deleteDictType(id)
        return R.ok()
    }

    @PostMapping("/dict/data")
    @RequiresPermission("system:dict:add")
    @OperLog(module = "字典管理", action = "新增字典数据")
    @NoRepeatSubmit
    fun createDictData(@RequestBody request: DictDataWriteRequest): R<IdResponse> =
        R.success(service.createDictData(request))

    @PutMapping("/dict/data/{id}")
    @RequiresPermission("system:dict:edit")
    @OperLog(module = "字典管理", action = "修改字典数据")
    fun updateDictData(@PathVariable id: Long, @RequestBody request: DictDataWriteRequest): R<Unit> {
        service.updateDictData(id, request)
        return R.ok()
    }

    @DeleteMapping("/dict/data/{id}")
    @RequiresPermission("system:dict:remove")
    @OperLog(module = "字典管理", action = "删除字典数据")
    fun deleteDictData(@PathVariable id: Long): R<Unit> {
        service.deleteDictData(id)
        return R.ok()
    }
}
