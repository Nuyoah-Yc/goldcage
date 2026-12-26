package com.scaffold.system.config

import com.zaxxer.hikari.HikariDataSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DatabaseTimeZoneTest {

    @Test
    fun keepsIanaZoneNames() {
        assertThat(DatabaseTimeZone.setTimeZoneSql("Asia/Shanghai")).isEqualTo("SET TIME ZONE 'Asia/Shanghai'")
        assertThat(DatabaseTimeZone.setTimeZoneSql(" Europe/Berlin ")).isEqualTo("SET TIME ZONE 'Europe/Berlin'")
    }

    @Test
    fun convertsUtcOffsetsToIsoIntervals() {
        for (value in listOf("+08:00", "+8", "UTC+8", "GMT+08:00", "Etc/GMT-8")) {
            assertThat(DatabaseTimeZone.setTimeZoneSql(value))
                .describedAs(value)
                .isEqualTo("SET TIME ZONE INTERVAL '+08:00' HOUR TO MINUTE")
        }
        assertThat(DatabaseTimeZone.setTimeZoneSql("-05:30")).isEqualTo("SET TIME ZONE INTERVAL '-05:30' HOUR TO MINUTE")
    }

    @Test
    fun normalizesUtc() {
        for (value in listOf("UTC", "Z", "+00:00", "Etc/UTC")) {
            assertThat(DatabaseTimeZone.setTimeZoneSql(value)).describedAs(value).isEqualTo("SET TIME ZONE 'UTC'")
        }
    }

    @Test
    fun rejectsInvalidZones() {
        for (value in listOf("", "Mars/Olympus", "'; DROP TABLE sys_user; --", "+08:00:30")) {
            assertThatThrownBy { DatabaseTimeZone.setTimeZoneSql(value) }
                .describedAs(value)
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("DB_TIMEZONE")
        }
    }

    @Test
    fun appliesInitSqlToHikariDataSourceOnly() {
        val processor = DatabaseSessionTimeZone("+08:00")
        val dataSource = HikariDataSource()

        processor.postProcessBeforeInitialization(dataSource, "dataSource")
        val other = processor.postProcessBeforeInitialization("not a data source", "other")

        assertThat(dataSource.connectionInitSql).isEqualTo("SET TIME ZONE INTERVAL '+08:00' HOUR TO MINUTE")
        assertThat(other).isEqualTo("not a data source")
    }
}
