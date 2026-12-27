package com.scaffold.system.mapper

import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 参数配置。 */
@Mapper
interface SysConfigMapper {

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_config c
        <where>
          <if test="keyword != null and keyword != ''">
          AND (c.config_name ILIKE CONCAT('%', #{keyword}, '%') OR c.config_key ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
        </where>
        </script>
        """
    )
    fun countConfigs(@Param("keyword") keyword: String?): Long

    @Select(
        """
        <script>
        SELECT c.id,
               c.config_name AS name,
               c.config_key AS "key",
               c.config_value AS value,
               c.config_type AS type,
               c.builtin,
               to_char(c.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               c.remark
        FROM sys_config c
        <where>
          <if test="keyword != null and keyword != ''">
          AND (c.config_name ILIKE CONCAT('%', #{keyword}, '%') OR c.config_key ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
        </where>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectConfigs(
        @Param("keyword") keyword: String?,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Select("SELECT config_value FROM sys_config WHERE lower(config_key) = lower(#{key})")
    fun selectConfigValue(@Param("key") key: String): String?

    @Select("SELECT config_key FROM sys_config WHERE id = #{id}")
    fun selectConfigKey(@Param("id") id: Long): String?

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_config
        WHERE lower(config_key) = lower(#{key})
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """
    )
    fun countConfigKey(@Param("key") key: String, @Param("excludeId") excludeId: Long?): Long

    @Insert(
        """
        INSERT INTO sys_config (config_name, config_key, config_value, config_type, builtin, remark, create_by, update_by)
        VALUES (#{row.name}, #{row.key}, #{row.value}, #{row.type}, #{row.builtin}, #{row.remark}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertConfig(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    /** 内置参数由代码按键名读取，只允许改参数键值和备注。 */
    @Update(
        """
        UPDATE sys_config
        SET config_name = CASE WHEN builtin = 1 THEN config_name ELSE COALESCE(#{row.name}, config_name) END,
            config_value = COALESCE(#{row.value}, config_value),
            config_type = CASE WHEN builtin = 1 THEN config_type ELSE COALESCE(#{row.type}, config_type) END,
            builtin = CASE WHEN builtin = 1 THEN builtin ELSE COALESCE(#{row.builtin}, builtin) END,
            remark = COALESCE(#{row.remark}, remark),
            update_by = #{operator}
        WHERE id = #{id}
        """
    )
    fun updateConfig(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_config WHERE id = #{id} AND builtin = 0")
    fun deleteConfig(@Param("id") id: Long): Int
}
