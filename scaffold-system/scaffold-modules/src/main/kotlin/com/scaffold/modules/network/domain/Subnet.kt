package com.scaffold.modules.network.domain

/** 一段 IPv4 地址，如 10.10.20.0/24；[base] 是网络地址，地址都用无符号整数表示。 */
data class Subnet(val base: Long, val prefix: Int) {

    private val end: Long get() = base + (1L shl (32 - prefix)) - 1

    /** 可以分配给设备的地址，不含网络地址和广播地址。 */
    val hosts: LongRange get() = base + 1..<end

    /** 自动分配给新设备的地址：后一半。桌面从前面开始取固定地址，两边不会抢同一个。 */
    val pool: LongRange get() = base + (1L shl (31 - prefix))..<end

    operator fun contains(ip: Long): Boolean = ip in base..end

    fun overlaps(other: Subnet): Boolean = base <= other.end && other.base <= end

    override fun toString(): String = "${formatIp(base)}/$prefix"

    companion object {
        /** 主机位不为零时取所在网段，如 10.1.2.3/24 得到 10.1.2.0/24；格式不对时为 null。 */
        fun parse(text: String): Subnet? {
            val prefix = text.substringAfter('/', "").takeIf { it.length in 1..2 }?.toIntOrNull()?.takeIf { it in 0..32 } ?: return null
            val ip = parseIp(text.substringBefore('/')) ?: return null
            return Subnet(ip shr (32 - prefix) shl (32 - prefix), prefix)
        }
    }
}

fun parseIp(text: String): Long? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    return parts.fold(0L) { sum, part ->
        val value = part.takeIf { it.length in 1..3 && it.all(Char::isAsciiDigit) }?.toInt()?.takeIf { it <= 255 } ?: return null
        sum * 256 + value
    }
}

private fun Char.isAsciiDigit() = this in '0'..'9'

fun formatIp(ip: Long): String = listOf(24, 16, 8, 0).joinToString(".") { (ip shr it and 255).toString() }
