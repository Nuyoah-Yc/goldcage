package com.scaffold.modules.alert

import com.scaffold.modules.alert.domain.AlertRecord
import com.scaffold.modules.alert.domain.AlertSetting
import com.scaffold.modules.alert.domain.Inspection
import com.scaffold.modules.alert.mapper.AlertMapper
import com.scaffold.modules.alert.service.AlertInspector
import com.scaffold.modules.alert.service.AlertNotifier
import com.scaffold.modules.alert.service.AlertWatcher
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.springframework.dao.DataAccessResourceFailureException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 数据库断开时记录写不进去，仍要用上一次读到的设置发出通知，恢复后补一条记录。 */
class DatabaseOutageTest {

    private var down = false
    private val inserted = mutableListOf<AlertRecord>()
    private val sent = mutableListOf<String>()

    private val mapper = Mockito.mock(AlertMapper::class.java) { call: InvocationOnMock ->
        if (down) throw DataAccessResourceFailureException("连不上")
        when (call.method.name) {
            "selectSetting" -> AlertSetting().apply { channel = "webhook"; url = "http://example.invalid/" }
            "selectOpen", "selectDueNotices" -> emptyList<AlertRecord>()
            "insert" -> 1.also { inserted += call.getArgument<AlertRecord>(0) }
            else -> 0
        }
    }
    private val inspector = Mockito.mock(AlertInspector::class.java) { Inspection(emptyList()) { false } }
    private val notifier = Mockito.mock(AlertNotifier::class.java) { call: InvocationOnMock ->
        if (call.method.name == "send") sent += call.getArgument<String>(1)
        null
    }
    private val watcher = AlertWatcher(inspector, mapper, notifier, Duration.ZERO, Duration.ofSeconds(90), Duration.ofSeconds(60), "Pacific/Chatham")
    private val start: Instant = Instant.now()

    private fun at(seconds: Long) = watcher.check(start.plusSeconds(seconds))

    @Test
    fun outageIsPushedOnceAndRecordedAfterwards() {
        at(0)
        down = true
        at(30)
        at(60)
        assertThat(sent).isEmpty()
        at(120)
        at(150)
        assertThat(sent).hasSize(1)
        assertThat(sent.single()).contains("数据库连不上")

        down = false
        at(180)
        assertThat(inserted.single().kind).isEqualTo("database")
        // 时间按数据库的时区写入，与运行程序的电脑在哪个时区无关；特意选一个不会与真实电脑相同的时区
        val chatham = ZoneId.of("Pacific/Chatham")
        assertThat(inserted.single().startedAt).isEqualTo(LocalDateTime.ofInstant(start.plusSeconds(30), chatham).truncatedTo(ChronoUnit.SECONDS))
        assertThat(inserted.single().resolvedAt).isEqualTo(LocalDateTime.ofInstant(start.plusSeconds(180), chatham).truncatedTo(ChronoUnit.SECONDS))
        at(210)
        assertThat(inserted).hasSize(1)
    }

    @Test
    fun shortOutageIsIgnored() {
        at(0)
        down = true
        at(30)
        down = false
        at(60)
        assertThat(sent).isEmpty()
        assertThat(inserted).isEmpty()
    }
}
