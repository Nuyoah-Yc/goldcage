package com.scaffold.modules.alert

import com.scaffold.modules.alert.domain.AlertKind
import com.scaffold.modules.alert.domain.Finding
import com.scaffold.modules.alert.domain.Inspection
import com.scaffold.modules.alert.service.AlertTracker
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** 什么时候算发生、什么时候算恢复。时间由测试给定，不需要等待。 */
class AlertTrackerTest {

    private val tracker = AlertTracker(confirm = Duration.ofSeconds(90), recover = Duration.ofSeconds(60))
    private val start: Instant = Instant.parse("2026-12-26T00:00:00Z")
    private val problem = Finding(AlertKind.DESKTOP, "桌面", "已退出", "1", 1)
    private val open = HashSet<String>()

    /** 返回这次新告警和恢复的问题，并像数据库那样记住哪些还没有恢复。 */
    private fun at(seconds: Long, vararg findings: Finding, unknown: Boolean = false): Pair<List<String>, List<String>> {
        val changes = tracker.update(start.plusSeconds(seconds), Inspection(findings.toList()) { unknown }, open.toSet())
        val raised = changes.raised.map { it.finding.key }
        open += raised
        open -= changes.resolved.toSet()
        return raised to changes.resolved
    }

    private val nothing = emptyList<String>() to emptyList<String>()

    @Test
    fun onlyLastingProblemsAreRaisedOnceAndResolvedOnce() {
        assertThat(at(0, problem)).isEqualTo(nothing)
        assertThat(at(60, problem)).isEqualTo(nothing)
        assertThat(at(90, problem)).isEqualTo(listOf("desktop:1") to emptyList<String>())
        assertThat(at(120, problem)).isEqualTo(nothing)

        assertThat(at(150)).isEqualTo(nothing)
        // 刚消失又出现，不算恢复，重新计时
        assertThat(at(180, problem)).isEqualTo(nothing)
        assertThat(at(210)).isEqualTo(nothing)
        assertThat(at(240)).isEqualTo(nothing)
        assertThat(at(270)).isEqualTo(emptyList<String>() to listOf("desktop:1"))
        assertThat(at(300)).isEqualTo(nothing)
    }

    @Test
    fun shortInterruptionsAreIgnored() {
        at(0, problem)
        at(30, problem)
        at(60)
        assertThat(at(90, problem)).isEqualTo(nothing)
        assertThat(at(150, problem)).isEqualTo(nothing)
        assertThat(at(180, problem).first).containsExactly("desktop:1")
    }

    @Test
    fun startTimeIsWhenTheProblemWasFirstSeen() {
        tracker.update(start, Inspection(listOf(problem)) { false }, emptySet())
        val raised = tracker.update(start.plusSeconds(100), Inspection(listOf(problem)) { false }, emptySet()).raised.single()
        assertThat(raised.since).isEqualTo(start)
    }

    /** Docker 断开或桌面正在重启时看不出问题还在不在。 */
    @Test
    fun uncertainResultsNeitherResolveNorRestartTheCount() {
        at(0, problem)
        assertThat(at(60, unknown = true)).isEqualTo(nothing)
        assertThat(at(90, problem).first).containsExactly("desktop:1")
        repeat(10) { assertThat(at(120L + it * 30, unknown = true)).isEqualTo(nothing) }
        assertThat(open).containsExactly("desktop:1")
    }

    @Test
    fun aProblemCanAskForMorePatience() {
        val slow = problem.copy(confirm = Duration.ofMinutes(10))
        at(0, slow)
        assertThat(at(300, slow)).isEqualTo(nothing)
        assertThat(at(600, slow).first).containsExactly("desktop:1")
    }
}
