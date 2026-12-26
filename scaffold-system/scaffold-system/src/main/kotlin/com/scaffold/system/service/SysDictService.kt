package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.booleanRows
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.DictDataWriteRequest
import com.scaffold.system.domain.dto.DictTypeWriteRequest
import com.scaffold.system.mapper.SysDictMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 字典类型与字典数据管理，以及业务下拉选项。 */
@Service
class SysDictService(private val mapper: SysDictMapper) {

    fun dictOptions(dictType: String): List<Map<String, Any?>> = mapper.selectDictOptions(dictType)

    fun dictTypes(query: PageQuery, keyword: String?, status: Int?): PageResult<Map<String, Any?>> {
        val total = mapper.countDictTypes(keyword, status)
        return PageResult.of(mapper.selectDictTypes(keyword, status, query.orderBy(DICT_TYPE_ORDER, DICT_TYPE_SORTS), query.offset(), query.normalizedPageSize()), total, query)
    }

    fun exportDictTypes(query: PageQuery, keyword: String?, status: Int?): ByteArray = excelOf(
        "字典类型",
        listOf("字典名称", "字典类型", "状态", "创建时间", "备注"),
        mapper.selectDictTypes(keyword, status, query.orderBy(DICT_TYPE_ORDER, DICT_TYPE_SORTS), 0, EXPORT_LIMIT).map { row ->
            listOf(row["dictName"], row["dictType"], statusText(row["status"]), row["createTime"], row["remark"])
        },
    )

    fun dictData(dictType: String): List<Map<String, Any?>> = booleanRows(mapper.selectDictData(dictType), "def")

    @Transactional
    fun createDictType(request: DictTypeWriteRequest): IdResponse {
        val dictName = requireText(request.dictName, "字典名称不能为空")
        val dictType = requireText(request.dictType, "字典类型不能为空")
        if (mapper.countDictType(dictType, null) > 0) {
            throw BusinessException("字典类型已存在")
        }
        val row = linkedMapOf<String, Any?>(
            "dictName" to dictName,
            "dictType" to dictType,
            "status" to (request.status ?: 1),
            "remark" to request.remark,
        )
        mapper.insertDictType(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    @Transactional
    fun updateDictType(id: Long, request: DictTypeWriteRequest) {
        val row = mapOf(
            "dictName" to trimToNull(request.dictName),
            "status" to request.status,
            "remark" to request.remark,
        )
        if (mapper.updateDictType(id, row, currentUsername()) == 0) {
            throw BusinessException("字典类型不存在")
        }
    }

    @Transactional
    fun deleteDictType(id: Long) {
        val dictType = mapper.selectDictTypeCode(id) ?: throw BusinessException("字典类型不存在")
        if (mapper.countDictDataByType(dictType) > 0) {
            throw BusinessException("字典类型存在字典数据，不能删除")
        }
        mapper.deleteDictType(id)
    }

    @Transactional
    fun createDictData(request: DictDataWriteRequest): IdResponse {
        val dictType = requireText(request.dictType, "字典类型不能为空")
        val label = requireText(request.label, "字典标签不能为空")
        val value = requireText(request.value, "字典值不能为空")
        val row = linkedMapOf<String, Any?>(
            "dictType" to dictType,
            "label" to label,
            "value" to value,
            "sort" to (request.sort ?: 0),
            "status" to (request.status ?: 1),
            "tone" to request.tone,
            "def" to boolAsInt(request.def),
            "remark" to request.remark,
        )
        mapper.insertDictData(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    @Transactional
    fun updateDictData(id: Long, request: DictDataWriteRequest) {
        val row = mapOf(
            "dictType" to trimToNull(request.dictType),
            "label" to trimToNull(request.label),
            "value" to trimToNull(request.value),
            "sort" to request.sort,
            "status" to request.status,
            "tone" to request.tone,
            "def" to request.def?.let(::boolAsInt),
            "remark" to request.remark,
        )
        if (mapper.updateDictData(id, row, currentUsername()) == 0) {
            throw BusinessException("字典数据不存在")
        }
    }

    @Transactional
    fun deleteDictData(id: Long) {
        if (mapper.deleteDictData(id) == 0) {
            throw BusinessException("字典数据不存在")
        }
    }

    companion object {
        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        private const val DICT_TYPE_ORDER = "t.id"
        private val DICT_TYPE_SORTS = mapOf(
            "dictName" to "t.dict_name", "dictType" to "t.dict_type", "status" to "t.status", "createTime" to "t.create_time",
        )
    }
}
