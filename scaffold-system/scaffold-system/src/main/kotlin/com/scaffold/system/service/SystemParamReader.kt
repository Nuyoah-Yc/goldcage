package com.scaffold.system.service

import com.scaffold.common.util.trimToNull
import com.scaffold.framework.param.ParamReader
import com.scaffold.system.mapper.SysConfigMapper
import org.springframework.stereotype.Service

@Service
class SystemParamReader(private val mapper: SysConfigMapper) : ParamReader {

    override fun text(key: String): String? = trimToNull(mapper.selectConfigValue(key))
}
