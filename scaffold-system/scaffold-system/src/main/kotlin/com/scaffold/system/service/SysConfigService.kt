package com.scaffold.system.service

import com.scaffold.common.domain.IdResponse
import com.scaffold.common.domain.PageQuery
import com.scaffold.common.domain.PageResult
import com.scaffold.common.exception.BusinessException
import com.scaffold.common.util.EXPORT_LIMIT
import com.scaffold.common.util.booleanRows
import com.scaffold.common.util.defaultString
import com.scaffold.common.util.excelOf
import com.scaffold.common.util.numberAsLong
import com.scaffold.common.util.requireText
import com.scaffold.common.util.trimToNull
import com.scaffold.framework.param.ParamReader
import com.scaffold.framework.param.ParamValidator
import com.scaffold.framework.security.currentUsername
import com.scaffold.system.domain.dto.ConfigWriteRequest
import com.scaffold.system.mapper.SysConfigMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 参数配置管理；读取单个参数用 ParamReader。 */
@Service
class SysConfigService(private val mapper: SysConfigMapper, private val validators: List<ParamValidator>) {

    fun configs(query: PageQuery, keyword: String?): PageResult<Map<String, Any?>> {
        val total = mapper.countConfigs(keyword)
        return PageResult.of(booleanRows(mapper.selectConfigs(keyword, query.orderBy(CONFIG_ORDER, CONFIG_SORTS), query.offset(), query.normalizedPageSize()), "builtin"), total, query)
    }

    fun exportConfigs(query: PageQuery, keyword: String?): ByteArray = excelOf(
        "参数配置",
        listOf("参数名称", "参数键名", "参数键值", "系统内置", "创建时间", "备注"),
        mapper.selectConfigs(keyword, query.orderBy(CONFIG_ORDER, CONFIG_SORTS), 0, EXPORT_LIMIT).map { row ->
            // 导出文件会离开系统，密钥类参数不写原文
            val value = ConfigValueMask.display(row["key"].toString(), row["value"].toString())
            listOf(row["name"], row["key"], value, row["type"], row["createTime"], row["remark"])
        },
    )

    @Transactional
    fun createConfig(request: ConfigWriteRequest): IdResponse {
        val name = requireText(request.name, "参数名称不能为空")
        val key = requireText(request.key, "参数键名不能为空")
        val value = requireText(request.value, "参数键值不能为空")
        if (mapper.countConfigKey(key, null) > 0) {
            throw BusinessException("参数键名已存在")
        }
        validators.forEach { it.validate(key, value) }
        val row = linkedMapOf<String, Any?>(
            "name" to name,
            "key" to key,
            "value" to value,
            "type" to defaultString(request.type, "N"),
            "builtin" to boolAsInt(request.builtin),
            "remark" to request.remark,
        )
        mapper.insertConfig(row, currentUsername())
        return IdResponse(numberAsLong(row["id"]))
    }

    @Transactional
    fun updateConfig(id: Long, request: ConfigWriteRequest) {
        val value = trimToNull(request.value)
        if (value != null) {
            val key = mapper.selectConfigKey(id) ?: throw BusinessException("参数配置不存在")
            validators.forEach { it.validate(key, value) }
        }
        val row = mapOf(
            "name" to trimToNull(request.name),
            "value" to value,
            "type" to trimToNull(request.type),
            "builtin" to request.builtin?.let(::boolAsInt),
            "remark" to request.remark,
        )
        if (mapper.updateConfig(id, row, currentUsername()) == 0) {
            throw BusinessException("参数配置不存在")
        }
    }

    @Transactional
    fun deleteConfig(id: Long) {
        mapper.selectConfigKey(id)?.let { key -> validators.forEach { it.validate(key, null) } }
        if (mapper.deleteConfig(id) == 0) {
            throw BusinessException("参数配置不存在或为内置参数")
        }
    }

    companion object {
        // 列表的默认顺序，以及允许前端指定的排序字段（接口字段名到 SQL 列）
        private const val CONFIG_ORDER = "c.id"
        private val CONFIG_SORTS = mapOf("name" to "c.config_name", "key" to "c.config_key", "createTime" to "c.create_time")
    }
}
