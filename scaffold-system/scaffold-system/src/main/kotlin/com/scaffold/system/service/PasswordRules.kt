package com.scaffold.system.service

import com.scaffold.common.exception.BusinessException

private const val BCRYPT_MAX_BYTES = 72

/** bcrypt 最多处理 72 字节，一个汉字占 3 字节；提前检查，避免抛出英文的底层错误。 */
internal fun requireEncodable(password: String) {
    if (password.toByteArray().size > BCRYPT_MAX_BYTES) throw BusinessException("密码过长：最多 72 个英文字符，或 24 个汉字")
}
