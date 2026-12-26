package com.scaffold.system.mapper

import com.scaffold.common.domain.DateRange
import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

/** 操作日志与登录日志的查询和清理；写入见 JdbcOperationLogRecorder 与 AuthMapper，统计见 MonitorStatsMapper。 */
@Mapper
interface SysLogMapper {

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_oper_log l
        <where>
          <if test="keyword != null and keyword != ''">
          AND (l.module ILIKE CONCAT('%', #{keyword}, '%')
               OR l.action ILIKE CONCAT('%', #{keyword}, '%')
               OR l.oper_name ILIKE CONCAT('%', #{keyword}, '%')
               OR l.request_url ILIKE CONCAT('%', #{keyword}, '%')
               OR l.request_params ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="result != null">AND l.result = #{result}</if>
          <if test="range.startDate != null">AND l.oper_time &gt;= #{range.startDate}</if>
          <if test="range.endDate != null">AND l.oper_time &lt; #{range.dayAfterEnd}</if>
        </where>
        </script>
        """
    )
    fun countOperLogs(
        @Param("keyword") keyword: String?,
        @Param("result") result: Int?,
        @Param("range") range: DateRange,
    ): Long

    @Select(
        """
        <script>
        SELECT l.id,
               l.module,
               l.action,
               l.request_method AS method,
               l.request_url AS url,
               l.request_params AS params,
               l.oper_name AS "operName",
               l.dept_name AS dept,
               l.ip,
               l.location,
               l.cost,
               l.result,
               l.error_msg AS "errorMsg",
               to_char(l.oper_time, 'YYYY-MM-DD HH24:MI:SS') AS "operTime"
        FROM sys_oper_log l
        <where>
          <if test="keyword != null and keyword != ''">
          AND (l.module ILIKE CONCAT('%', #{keyword}, '%')
               OR l.action ILIKE CONCAT('%', #{keyword}, '%')
               OR l.oper_name ILIKE CONCAT('%', #{keyword}, '%')
               OR l.request_url ILIKE CONCAT('%', #{keyword}, '%')
               OR l.request_params ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="result != null">AND l.result = #{result}</if>
          <if test="range.startDate != null">AND l.oper_time &gt;= #{range.startDate}</if>
          <if test="range.endDate != null">AND l.oper_time &lt; #{range.dayAfterEnd}</if>
        </where>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectOperLogs(
        @Param("keyword") keyword: String?,
        @Param("result") result: Int?,
        @Param("range") range: DateRange,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Delete("DELETE FROM sys_oper_log WHERE id = #{id}")
    fun deleteOperLog(@Param("id") id: Long): Int

    @Delete("DELETE FROM sys_oper_log")
    fun clearOperLogs(): Int

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_login_log l
        <where>
          <if test="keyword != null and keyword != ''">
          AND (l.username ILIKE CONCAT('%', #{keyword}, '%')
               OR l.ip ILIKE CONCAT('%', #{keyword}, '%')
               OR l.msg ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND l.status = #{status}</if>
          <if test="range.startDate != null">AND l.login_time &gt;= #{range.startDate}</if>
          <if test="range.endDate != null">AND l.login_time &lt; #{range.dayAfterEnd}</if>
        </where>
        </script>
        """
    )
    fun countLoginLogs(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("range") range: DateRange,
    ): Long

    @Select(
        """
        <script>
        SELECT l.id,
               l.username,
               l.ip,
               l.location,
               l.browser,
               l.os,
               l.status,
               l.msg,
               to_char(l.login_time, 'YYYY-MM-DD HH24:MI:SS') AS "loginTime"
        FROM sys_login_log l
        <where>
          <if test="keyword != null and keyword != ''">
          AND (l.username ILIKE CONCAT('%', #{keyword}, '%')
               OR l.ip ILIKE CONCAT('%', #{keyword}, '%')
               OR l.msg ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND l.status = #{status}</if>
          <if test="range.startDate != null">AND l.login_time &gt;= #{range.startDate}</if>
          <if test="range.endDate != null">AND l.login_time &lt; #{range.dayAfterEnd}</if>
        </where>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectLoginLogs(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("range") range: DateRange,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Delete("DELETE FROM sys_login_log WHERE id = #{id}")
    fun deleteLoginLog(@Param("id") id: Long): Int

    @Delete("DELETE FROM sys_login_log")
    fun clearLoginLogs(): Int
}
