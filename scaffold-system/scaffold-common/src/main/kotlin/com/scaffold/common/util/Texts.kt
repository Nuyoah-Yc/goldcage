package com.scaffold.common.util

import com.scaffold.common.exception.BusinessException

/** 只去除首尾 ASCII 控制字符与空格（保留全角空格等 Unicode 空白），空串视为未填写。 */
fun trimToNull(value: String?): String? = value?.trim { it <= ' ' }?.ifEmpty { null }

/** 未填写时取默认值。 */
fun defaultString(value: String?, defaultValue: String): String = trimToNull(value) ?: defaultValue

/** 必填文本：返回去除首尾空白后的值，未填写时以 message 抛出业务异常。 */
fun requireText(value: String?, message: String): String = trimToNull(value) ?: throw BusinessException(message)
