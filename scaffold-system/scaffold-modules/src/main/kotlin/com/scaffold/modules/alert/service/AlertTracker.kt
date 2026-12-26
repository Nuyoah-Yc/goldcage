package com.scaffold.modules.alert.service

import com.scaffold.modules.alert.domain.Finding
import com.scaffold.modules.alert.domain.Inspection
import java.time.Duration
import java.time.Instant

/** 问题首次出现的时间与它的内容。 */
class Raised(val finding: Finding, val since: Instant)

/** 一次巡检后要做的改动：[raised] 新告警，[resolved] 已恢复的问题标识。 */
class AlertChanges(val raised: List<Raised>, val resolved: List<String>)

/**
 * 根据连续几次巡检的结果判断问题是否真的发生、是否真的恢复：
 * 持续存在 [confirm] 才告警，持续消失 [recover] 才算恢复。重启、自动恢复期间的短暂异常不会打扰人，也不会来回通知。
 *
 * 不访问数据库；后端重启后，等待确认的问题重新计时，已经告警的以数据库记录为准。
 */
class AlertTracker(private val confirm: Duration, private val recover: Duration) {

    private val seen = HashMap<String, Instant>()
    private val gone = HashMap<String, Instant>()

    /** [open] 为已经告警、还没有恢复的问题标识。 */
    fun update(now: Instant, inspection: Inspection, open: Set<String>): AlertChanges {
        val found = inspection.findings.associateBy { it.key }
        val raised = found.values.mapNotNull { finding ->
            val since = seen.getOrPut(finding.key) { now }
            Raised(finding, since).takeIf { finding.key !in open && !now.isBefore(since.plus(finding.confirm ?: confirm)) }
        }
        seen.keys.removeIf { it !in found && !inspection.unknown(it) }

        val missing = open.filter { it !in found }
        // 没法确认时保留计时，但不因此判为恢复
        val resolved = missing.filter { !inspection.unknown(it) && !now.isBefore(gone.getOrPut(it) { now }.plus(recover)) }
        gone.keys.removeIf { it !in missing || it in resolved }
        return AlertChanges(raised, resolved)
    }
}
