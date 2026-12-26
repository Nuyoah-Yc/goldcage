package com.scaffold.system.mapper

import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 岗位。 */
@Mapper
interface SysPostMapper {

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_post p
        WHERE p.deleted = 0
          <if test="keyword != null and keyword != ''">
          AND (p.post_name ILIKE CONCAT('%', #{keyword}, '%') OR p.post_code ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND p.status = #{status}</if>
        </script>
        """
    )
    fun countPosts(@Param("keyword") keyword: String?, @Param("status") status: Int?): Long

    @Select(
        """
        <script>
        SELECT p.id,
               p.post_code AS "postCode",
               p.post_name AS "postName",
               p.sort,
               p.status,
               p.remark,
               to_char(p.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               (SELECT COUNT(*) FROM sys_user_post up JOIN sys_user cu ON cu.id = up.user_id AND cu.deleted = 0 WHERE up.post_id = p.id) AS "userCount"
        FROM sys_post p
        WHERE p.deleted = 0
          <if test="keyword != null and keyword != ''">
          AND (p.post_name ILIKE CONCAT('%', #{keyword}, '%') OR p.post_code ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND p.status = #{status}</if>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectPosts(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_post
        WHERE lower(post_code) = lower(#{postCode})
          AND deleted = 0
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """
    )
    fun countPostCode(@Param("postCode") postCode: String, @Param("excludeId") excludeId: Long?): Long

    @Insert(
        """
        INSERT INTO sys_post (post_code, post_name, sort, status, remark, create_by, update_by)
        VALUES (#{row.postCode}, #{row.postName}, #{row.sort}, #{row.status}, #{row.remark}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertPost(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_post
        SET post_name = COALESCE(#{row.postName}, post_name),
            sort = COALESCE(#{row.sort}, sort),
            status = COALESCE(#{row.status}, status),
            remark = COALESCE(#{row.remark}, remark),
            update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun updatePost(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_post
        SET deleted = 1, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun softDeletePost(@Param("id") id: Long, @Param("operator") operator: String): Int
}
