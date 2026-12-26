package com.scaffold.system.mapper

import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 部门。 */
@Mapper
interface SysDeptMapper {

    @Select(
        """
        <script>
        SELECT d.id,
               d.parent_id AS "parentId",
               d.dept_name AS name,
               d.leader,
               d.phone,
               d.email,
               d.sort,
               d.status,
               (SELECT COUNT(*) FROM sys_user u WHERE u.dept_id = d.id AND u.deleted = 0) AS "memberCount"
        FROM sys_dept d
        WHERE d.deleted = 0
          <if test="keyword != null and keyword != ''">
          AND (d.dept_name ILIKE CONCAT('%', #{keyword}, '%') OR d.leader ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND d.status = #{status}</if>
        ORDER BY d.parent_id, d.sort, d.id
        </script>
        """
    )
    fun selectDepts(@Param("keyword") keyword: String?, @Param("status") status: Int?): List<Map<String, Any?>>

    @Select(
        """
        SELECT d.id
        FROM sys_dept d
        WHERE d.deleted = 0
          AND (d.id = #{deptId} OR CAST(#{deptId} AS VARCHAR) = ANY(string_to_array(d.ancestors, ',')))
        ORDER BY d.id
        """
    )
    fun selectDeptAndChildIds(@Param("deptId") deptId: Long): List<Long>

    @Select(
        """
        SELECT ancestors
        FROM sys_dept
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun selectDeptAncestors(@Param("id") id: Long): String?

    @Select("SELECT COUNT(*) FROM sys_dept WHERE parent_id = #{deptId} AND deleted = 0")
    fun countDeptChildren(@Param("deptId") deptId: Long): Long

    @Select("SELECT COUNT(*) FROM sys_user WHERE dept_id = #{deptId} AND deleted = 0")
    fun countDeptUsers(@Param("deptId") deptId: Long): Long

    @Insert(
        """
        INSERT INTO sys_dept (parent_id, ancestors, dept_name, leader, phone, email, sort, status, create_by, update_by)
        VALUES (#{row.parentId}, #{row.ancestors}, #{row.name}, #{row.leader}, #{row.phone}, #{row.email}, #{row.sort}, #{row.status}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertDept(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_dept
        SET parent_id = COALESCE(#{row.parentId}, parent_id),
            ancestors = COALESCE(#{row.ancestors}, ancestors),
            dept_name = COALESCE(#{row.name}, dept_name),
            leader = COALESCE(#{row.leader}, leader),
            phone = COALESCE(#{row.phone}, phone),
            email = COALESCE(#{row.email}, email),
            sort = COALESCE(#{row.sort}, sort),
            status = COALESCE(#{row.status}, status),
            update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun updateDept(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    /** 部门移动后更新全部下级的 ancestors：到 deptId 为止的前缀换成 path（以 deptId 结尾），其后部分保留。 */
    @Update(
        """
        UPDATE sys_dept
        SET ancestors = regexp_replace(ancestors, CONCAT('^(.*,)?', CAST(#{deptId} AS VARCHAR), '(?=,|${'$'})'), #{path}),
            update_by = #{operator}
        WHERE deleted = 0
          AND CAST(#{deptId} AS VARCHAR) = ANY(string_to_array(ancestors, ','))
        """
    )
    fun updateDescendantAncestors(@Param("deptId") deptId: Long, @Param("path") path: String, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_dept
        SET deleted = 1, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun softDeleteDept(@Param("id") id: Long, @Param("operator") operator: String): Int
}
