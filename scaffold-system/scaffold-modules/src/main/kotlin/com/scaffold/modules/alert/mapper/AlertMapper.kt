package com.scaffold.modules.alert.mapper

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.OrderBy
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.datascope.DataScopeSql
import com.scaffold.modules.alert.domain.AlertRecord
import com.scaffold.modules.alert.domain.AlertSetting
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update
import java.time.LocalDateTime

/** 与具体桌面无关的告警都能看到，关于桌面的只能看到数据权限范围内的，范围与桌面列表一致。 */
private const val VISIBLE = """
        FROM alert_record a
        LEFT JOIN desktop_instance t ON t.id = a.desktop_id
        LEFT JOIN sys_user cu ON lower(cu.username) = lower(t.create_by) AND cu.deleted = 0
        WHERE (a.desktop_id IS NULL OR (TRUE """ + DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END + "))"

private const val FILTERS = """
        <if test="open != null">AND a.resolved_at IS <if test="!open">NOT</if> NULL</if>
        <if test="kind != null and kind != ''">AND a.kind = #{kind}</if>
        <if test="keyword != null and keyword != ''">
        AND (a.target ILIKE CONCAT('%', #{keyword}, '%') OR a.detail ILIKE CONCAT('%', #{keyword}, '%'))
        </if>
        <if test="range.startDate != null">AND a.started_at &gt;= #{range.startDate}</if>
        <if test="range.dayAfterEnd != null">AND a.started_at &lt; #{range.dayAfterEnd}</if>
"""

@Mapper
interface AlertMapper {

    // ── 页面 ──

    @Select("<script>SELECT COUNT(*) $VISIBLE $FILTERS</script>")
    fun count(
        @Param("open") open: Boolean?, @Param("kind") kind: String?, @Param("keyword") keyword: String?,
        @Param("range") range: DateRange, @Param("scope") scope: DataScopeCriteria,
    ): Long

    @Select(
        """
        <script>
        SELECT a.id, a.kind, a.desktop_id AS "desktopId", a.target, a.detail,
               to_char(a.started_at, 'YYYY-MM-DD HH24:MI') AS "startedAt", to_char(a.resolved_at, 'YYYY-MM-DD HH24:MI') AS "resolvedAt",
               CAST(EXTRACT(EPOCH FROM COALESCE(a.resolved_at, LOCALTIMESTAMP) - a.started_at) AS BIGINT) AS "seconds",
               a.notice_state AS "noticeState", a.notice_error AS "noticeError"
        $VISIBLE $FILTERS
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun select(
        @Param("open") open: Boolean?, @Param("kind") kind: String?, @Param("keyword") keyword: String?,
        @Param("range") range: DateRange, @Param("scope") scope: DataScopeCriteria,
        @Param("orderBy") orderBy: OrderBy, @Param("offset") offset: Int, @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    // ── 巡检 ──

    @Select("SELECT * FROM alert_record WHERE resolved_at IS NULL ORDER BY id")
    fun selectOpen(): List<AlertRecord>

    @Insert(
        """
        INSERT INTO alert_record (alert_key, kind, desktop_id, target, detail, started_at, resolved_at, notice_at)
        VALUES (#{row.alertKey}, #{row.kind}, #{row.desktopId}, #{row.target}, #{row.detail}, #{row.startedAt}, #{row.resolvedAt}, #{now})
        ON CONFLICT DO NOTHING
        """
    )
    fun insert(@Param("row") row: AlertRecord, @Param("now") now: LocalDateTime): Int

    @Update("UPDATE alert_record SET detail = #{detail} WHERE alert_key = #{key} AND resolved_at IS NULL")
    fun updateDetail(@Param("key") key: String, @Param("detail") detail: String): Int

    /** 恢复后再通知一次；发生时没有设置推送的，恢复也不用通知。 */
    @Update(
        """
        UPDATE alert_record
        SET resolved_at = #{now}, notice_state = CASE WHEN notice_state = 'none' THEN 'none' ELSE 'pending' END,
            notice_attempts = 0, notice_at = #{now}, notice_error = NULL
        WHERE alert_key = #{key} AND resolved_at IS NULL
        """
    )
    fun resolve(@Param("key") key: String, @Param("now") now: LocalDateTime): Int

    @Select("SELECT * FROM alert_record WHERE notice_state = 'pending' AND notice_at <= #{now} ORDER BY id LIMIT 100")
    fun selectDueNotices(@Param("now") now: LocalDateTime): List<AlertRecord>

    /** 记录这次通知的结果；[retryAt] 不为空时到时间再试。 */
    @Update(
        """
        UPDATE alert_record
        SET notice_state = #{state}, notice_error = #{error}, notice_attempts = notice_attempts + #{failures},
            notice_at = COALESCE(#{retryAt,jdbcType=TIMESTAMP}, notice_at)
        WHERE id = #{id}
        """
    )
    fun updateNotice(
        @Param("id") id: Long, @Param("state") state: String, @Param("error") error: String?,
        @Param("failures") failures: Int, @Param("retryAt") retryAt: LocalDateTime?,
    ): Int

    @Delete("DELETE FROM alert_record WHERE resolved_at < #{before}")
    fun deleteResolvedBefore(@Param("before") before: LocalDateTime): Int

    // ── 设置 ──

    @Select("SELECT channel, url, secret, min_free_gb, check_network FROM alert_setting WHERE id = 1")
    fun selectSetting(): AlertSetting

    @Update(
        """
        UPDATE alert_setting
        SET channel = #{row.channel}, url = #{row.url}, secret = #{row.secret}, min_free_gb = #{row.minFreeGb},
            check_network = #{row.checkNetwork}, update_by = #{operator}, update_time = LOCALTIMESTAMP
        WHERE id = 1
        """
    )
    fun updateSetting(@Param("row") row: AlertSetting, @Param("operator") operator: String): Int
}
