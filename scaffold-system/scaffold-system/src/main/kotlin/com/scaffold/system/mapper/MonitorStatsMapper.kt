package com.scaffold.system.mapper

import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

/**
 * 监控日志只读聚合：概览读数、按时间桶趋势、当日泳道原始点（PostgreSQL）。
 * 时间边界统一由数据库时钟给出（字符串 yyyy-MM-dd HH:mm:ss），SQL 中以 CAST(... AS TIMESTAMP) 比较，
 * 避免 JVM 与会话时区不一致；驼峰别名加双引号保持大小写。
 */
@Mapper
interface MonitorStatsMapper {

    @Select("SELECT to_char(LOCALTIMESTAMP, 'YYYY-MM-DD HH24:MI:SS')")
    fun selectDbNow(): String

    /* ── 操作日志 ─────────────────────────────────────────── */

    @Select(
        """
        SELECT COUNT(*) AS total,
               COUNT(*) FILTER (WHERE result = 0) AS failed,
               COALESCE(ROUND(AVG(cost)), 0) AS "avgCost",
               COUNT(cost) AS "costCount",
               COUNT(DISTINCT oper_name) AS "activeUsers"
        FROM sys_oper_log
        WHERE oper_time >= CAST(#{since} AS TIMESTAMP)
        """
    )
    fun selectOperOverview(@Param("since") since: String): Map<String, Any?>

    @Select(
        """
        SELECT cost
        FROM sys_oper_log
        WHERE oper_time >= CAST(#{since} AS TIMESTAMP) AND cost IS NOT NULL
        ORDER BY cost
        LIMIT 1 OFFSET #{offset}
        """
    )
    fun selectOperCostAt(@Param("since") since: String, @Param("offset") offset: Long): Long?

    /** ago：距 now 的整小时数（向零截断，与按小时分桶一致） */
    @Select(
        """
        SELECT CAST(TRUNC(EXTRACT(EPOCH FROM (CAST(#{now} AS TIMESTAMP) - oper_time)) / 3600) AS INTEGER) AS ago,
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE result = 0) AS failed
        FROM sys_oper_log
        WHERE oper_time >= CAST(#{since} AS TIMESTAMP)
        GROUP BY 1
        """
    )
    fun selectOperHourly(@Param("since") since: String, @Param("now") now: String): List<Map<String, Any?>>

    @Select(
        """
        SELECT CAST(CAST(#{now} AS TIMESTAMP) AS DATE) - CAST(oper_time AS DATE) AS ago,
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE result = 0) AS failed
        FROM sys_oper_log
        WHERE oper_time >= CAST(#{since} AS TIMESTAMP)
        GROUP BY 1
        """
    )
    fun selectOperDaily(@Param("since") since: String, @Param("now") now: String): List<Map<String, Any?>>

    @Select(
        """
        SELECT id,
               module,
               CAST(EXTRACT(EPOCH FROM CAST(oper_time AS TIME)) AS INTEGER) AS sec,
               result,
               cost
        FROM sys_oper_log
        WHERE oper_time >= CAST(#{start} AS TIMESTAMP)
          AND oper_time < CAST(#{start} AS TIMESTAMP) + INTERVAL '1 day'
        ORDER BY module, oper_time, id
        LIMIT 5000
        """
    )
    fun selectOperPointsOfDay(@Param("start") start: String): List<Map<String, Any?>>

    /* ── 登录日志（只计 event_type = 'LOGIN'，不含退出） ─────────────────────────────────────────── */

    @Select(
        """
        SELECT COUNT(*) AS total,
               COUNT(*) FILTER (WHERE status = 0) AS failed,
               COUNT(DISTINCT lower(username)) AS users,
               COUNT(DISTINCT ip) AS ips
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP)
        """
    )
    fun selectLoginOverview(@Param("since") since: String): Map<String, Any?>

    @Select(
        """
        SELECT CAST(TRUNC(EXTRACT(EPOCH FROM (CAST(#{now} AS TIMESTAMP) - login_time)) / 3600) AS INTEGER) AS ago,
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE status = 0) AS failed
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP)
        GROUP BY 1
        """
    )
    fun selectLoginHourly(@Param("since") since: String, @Param("now") now: String): List<Map<String, Any?>>

    @Select(
        """
        SELECT CAST(CAST(#{now} AS TIMESTAMP) AS DATE) - CAST(login_time AS DATE) AS ago,
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE status = 0) AS failed
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP)
        GROUP BY 1
        """
    )
    fun selectLoginDaily(@Param("since") since: String, @Param("now") now: String): List<Map<String, Any?>>

    /* ── 登录热力与异常聚合 ─────────────────────────────────── */

    /** 星期（0 周一 … 6 周日）× 小时 的登录量与失败量 */
    @Select(
        """
        SELECT CAST(EXTRACT(ISODOW FROM login_time) AS INTEGER) - 1 AS dow,
               CAST(EXTRACT(HOUR FROM login_time) AS INTEGER) AS "hour",
               COUNT(*) AS total,
               COUNT(*) FILTER (WHERE status = 0) AS failed
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP)
        GROUP BY 1, 2
        """
    )
    fun selectLoginHeatmap(@Param("since") since: String): List<Map<String, Any?>>

    /** 同一 IP 失败次数达到阈值：users 为该 IP 尝试过的不同账号数 */
    @Select(
        """
        SELECT ip AS "key",
               COUNT(*) FILTER (WHERE status = 0) AS failed,
               COUNT(*) AS total,
               COUNT(DISTINCT lower(username)) AS users,
               to_char(MIN(login_time), 'YYYY-MM-DD HH24:MI') AS "firstTime",
               to_char(MAX(login_time), 'YYYY-MM-DD HH24:MI') AS "lastTime"
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP) AND ip IS NOT NULL AND ip <> ''
        GROUP BY ip
        HAVING COUNT(*) FILTER (WHERE status = 0) >= #{threshold}
        ORDER BY failed DESC, "lastTime" DESC
        LIMIT 12
        """
    )
    fun selectLoginIpAnomalies(@Param("since") since: String, @Param("threshold") threshold: Int): List<Map<String, Any?>>

    /** 同一账号（不区分大小写，与登录一致）失败次数达到阈值：users 位置返回来源 IP 数 */
    @Select(
        """
        SELECT MIN(username) AS "key",
               COUNT(*) FILTER (WHERE status = 0) AS failed,
               COUNT(*) AS total,
               COUNT(DISTINCT ip) AS users,
               to_char(MIN(login_time), 'YYYY-MM-DD HH24:MI') AS "firstTime",
               to_char(MAX(login_time), 'YYYY-MM-DD HH24:MI') AS "lastTime"
        FROM sys_login_log
        WHERE event_type = 'LOGIN' AND login_time >= CAST(#{since} AS TIMESTAMP) AND username IS NOT NULL AND username <> ''
        GROUP BY lower(username)
        HAVING COUNT(*) FILTER (WHERE status = 0) >= #{threshold}
        ORDER BY failed DESC, "lastTime" DESC
        LIMIT 12
        """
    )
    fun selectLoginUserAnomalies(@Param("since") since: String, @Param("threshold") threshold: Int): List<Map<String, Any?>>
}
