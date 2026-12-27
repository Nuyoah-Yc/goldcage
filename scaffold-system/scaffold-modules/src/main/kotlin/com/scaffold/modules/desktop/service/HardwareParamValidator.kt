package com.scaffold.modules.desktop.service

import com.scaffold.common.exception.BusinessException
import com.scaffold.framework.param.ParamValidator
import com.scaffold.modules.desktop.mapper.DesktopMapper
import com.scaffold.modules.desktop.mapper.HARDWARE_PREFIX
import org.springframework.stereotype.Component

/** 参数更新会影响所有引用它的桌面，保存前校验，删除前检查引用。 */
@Component
class HardwareParamValidator(private val mapper: DesktopMapper) : ParamValidator {
    override fun validate(key: String, value: String?) {
        if (!key.startsWith(HARDWARE_PREFIX, ignoreCase = true)) return
        val id = key.substring(HARDWARE_PREFIX.length).lowercase()
        if (value != null) {
            DesktopRules.parseHardware(value, id)
        } else if (mapper.referencesHardware(id)) {
            throw BusinessException("还有桌面使用硬件配置 $id，请先修改或清空这些桌面的硬件配置标识")
        }
    }
}
