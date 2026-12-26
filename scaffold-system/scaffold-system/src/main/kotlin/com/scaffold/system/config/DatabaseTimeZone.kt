package com.scaffold.system.config

import com.zaxxer.hikari.HikariDataSource
import org.springframework.beans.factory.annotation.Value
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.stereotype.Component
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * PostgreSQL 会话时区：把 DB_TIMEZONE 转成 SET TIME ZONE 语句。
 *
 * - IANA 时区名（如 Asia/Shanghai）原样使用；
 * - UTC 偏移（+08:00、UTC+8、GMT+08:00 等）改用 INTERVAL 形式。PostgreSQL 会把字符串 '+08:00'
 *   按 POSIX 规则解析为 UTC-8，而 INTERVAL '+08:00' HOUR TO MINUTE 按 ISO 规则解析为东八区。
 */
object DatabaseTimeZone {

    @JvmStatic
    fun setTimeZoneSql(value: String): String {
        val zone = try {
            ZoneId.of(value.trim()).normalized()
        } catch (ex: DateTimeException) {
            throw IllegalArgumentException("DB_TIMEZONE 不是有效的时区：$value（示例：Asia/Shanghai 或 +08:00）", ex)
        }
        return when {
            zone !is ZoneOffset -> "SET TIME ZONE '${zone.id}'"
            zone.totalSeconds == 0 -> "SET TIME ZONE 'UTC'"
            else -> {
                require(zone.totalSeconds % 60 == 0) { "DB_TIMEZONE 偏移只支持精确到分钟：$value" }
                "SET TIME ZONE INTERVAL '${zone.id}' HOUR TO MINUTE"
            }
        }
    }
}

/**
 * 为 Hikari 连接池设置连接初始化语句，每个新连接都固定会话时区；
 * LOCALTIMESTAMP、CURRENT_DATE 与 TIMESTAMP(0) 列的读写都按该时区计算。
 */
@Component
class DatabaseSessionTimeZone(
    @Value("\${scaffold.db.timezone:Asia/Shanghai}") timeZone: String,
) : BeanPostProcessor {

    private val initSql = DatabaseTimeZone.setTimeZoneSql(timeZone)

    override fun postProcessBeforeInitialization(bean: Any, beanName: String): Any {
        if (bean is HikariDataSource) {
            bean.connectionInitSql = initSql
        }
        return bean
    }
}
