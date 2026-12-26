package com.scaffold.system.mapper

import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 字典类型与字典数据。 */
@Mapper
interface SysDictMapper {

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_dict_type t
        <where>
          <if test="keyword != null and keyword != ''">
          AND (t.dict_name ILIKE CONCAT('%', #{keyword}, '%') OR t.dict_type ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND t.status = #{status}</if>
        </where>
        </script>
        """
    )
    fun countDictTypes(@Param("keyword") keyword: String?, @Param("status") status: Int?): Long

    @Select(
        """
        <script>
        SELECT t.id,
               t.dict_name AS "dictName",
               t.dict_type AS "dictType",
               t.status,
               to_char(t.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               t.remark
        FROM sys_dict_type t
        <where>
          <if test="keyword != null and keyword != ''">
          AND (t.dict_name ILIKE CONCAT('%', #{keyword}, '%') OR t.dict_type ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND t.status = #{status}</if>
        </where>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectDictTypes(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Select("SELECT dict_type FROM sys_dict_type WHERE id = #{id}")
    fun selectDictTypeCode(@Param("id") id: Long): String?

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_dict_type
        WHERE lower(dict_type) = lower(#{dictType})
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """
    )
    fun countDictType(@Param("dictType") dictType: String, @Param("excludeId") excludeId: Long?): Long

    @Insert(
        """
        INSERT INTO sys_dict_type (dict_name, dict_type, status, remark, create_by, update_by)
        VALUES (#{row.dictName}, #{row.dictType}, #{row.status}, #{row.remark}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertDictType(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_dict_type
        SET dict_name = COALESCE(#{row.dictName}, dict_name),
            status = COALESCE(#{row.status}, status),
            remark = COALESCE(#{row.remark}, remark),
            update_by = #{operator}
        WHERE id = #{id}
        """
    )
    fun updateDictType(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_dict_type WHERE id = #{id}")
    fun deleteDictType(@Param("id") id: Long): Int

    @Select(
        """
        SELECT d.id,
               d.dict_label AS label,
               d.dict_value AS value,
               d.sort,
               d.status,
               d.tone,
               d.is_default AS def
        FROM sys_dict_data d
        WHERE lower(d.dict_type) = lower(#{dictType})
        ORDER BY d.sort, d.id
        """
    )
    fun selectDictData(@Param("dictType") dictType: String): List<Map<String, Any?>>

    /** 业务下拉只提供启用字典的启用选项，管理接口仍按字典管理权限保护。 */
    @Select(
        """
        SELECT d.dict_label AS label, d.dict_value AS value, d.tone,
               d.is_default AS def, d.status
        FROM sys_dict_data d
        JOIN sys_dict_type t ON lower(t.dict_type) = lower(d.dict_type) AND t.status = 1
        WHERE lower(d.dict_type) = lower(#{dictType}) AND d.status = 1
        ORDER BY d.sort, d.id
        """
    )
    fun selectDictOptions(@Param("dictType") dictType: String): List<Map<String, Any?>>

    @Select("SELECT COUNT(*) FROM sys_dict_data WHERE lower(dict_type) = lower(#{dictType})")
    fun countDictDataByType(@Param("dictType") dictType: String): Long

    @Insert(
        """
        INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, sort, status, tone, is_default, remark, create_by, update_by)
        VALUES (#{row.dictType}, #{row.label}, #{row.value}, #{row.sort}, #{row.status}, #{row.tone}, #{row.def}, #{row.remark}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertDictData(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_dict_data
        SET dict_type = COALESCE(#{row.dictType}, dict_type),
            dict_label = COALESCE(#{row.label}, dict_label),
            dict_value = COALESCE(#{row.value}, dict_value),
            sort = COALESCE(#{row.sort}, sort),
            status = COALESCE(#{row.status}, status),
            tone = COALESCE(#{row.tone}, tone),
            is_default = COALESCE(#{row.def}, is_default),
            remark = COALESCE(#{row.remark}, remark),
            update_by = #{operator}
        WHERE id = #{id}
        """
    )
    fun updateDictData(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_dict_data WHERE id = #{id}")
    fun deleteDictData(@Param("id") id: Long): Int
}
