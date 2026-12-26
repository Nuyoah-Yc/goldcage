package com.scaffold.system.mapper

import com.scaffold.common.domain.OrderBy
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 角色及其菜单、部门关联。 */
@Mapper
interface SysRoleMapper {

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_role r
        WHERE r.deleted = 0
          <if test="keyword != null and keyword != ''">
          AND (r.role_name ILIKE CONCAT('%', #{keyword}, '%') OR r.role_code ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND r.status = #{status}</if>
        </script>
        """
    )
    fun countRoles(@Param("keyword") keyword: String?, @Param("status") status: Int?): Long

    @Select(
        """
        <script>
        SELECT r.id,
               r.role_name AS name,
               r.role_code AS code,
               CASE r.data_scope
                   WHEN 'ALL' THEN '全部数据权限'
                   WHEN 'DEPT_AND_CHILD' THEN '本部门及以下数据权限'
                   WHEN 'DEPT' THEN '本部门数据权限'
                   WHEN 'CUSTOM' THEN '自定义数据权限'
                   ELSE '仅本人数据权限'
               END AS "dataScope",
               (SELECT COUNT(*) FROM sys_user_role ur JOIN sys_user cu ON cu.id = ur.user_id AND cu.deleted = 0 WHERE ur.role_id = r.id) AS "userCount",
               r.sort,
               r.status,
               r.builtin,
               to_char(r.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               (SELECT string_agg(CAST(rm.menu_id AS VARCHAR), ',' ORDER BY rm.menu_id)
                FROM sys_role_menu rm
                WHERE rm.role_id = r.id) AS "menuIdsText",
               (SELECT string_agg(CAST(rd.dept_id AS VARCHAR), ',' ORDER BY rd.dept_id)
                FROM sys_role_dept rd
                JOIN sys_dept d ON d.id = rd.dept_id AND d.deleted = 0
                WHERE rd.role_id = r.id) AS "deptIdsText",
               r.remark
        FROM sys_role r
        WHERE r.deleted = 0
          <if test="keyword != null and keyword != ''">
          AND (r.role_name ILIKE CONCAT('%', #{keyword}, '%') OR r.role_code ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND r.status = #{status}</if>
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun selectRoles(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Select(
        """
        SELECT r.id, r.data_scope AS "dataScope"
        FROM sys_user_role ur
        JOIN sys_role r ON r.id = ur.role_id
        WHERE ur.user_id = #{userId} AND r.status = 1 AND r.deleted = 0
        ORDER BY r.sort, r.id
        """
    )
    fun selectActiveRoleScopes(@Param("userId") userId: Long?): List<Map<String, Any?>>

    @Select("SELECT dept_id FROM sys_role_dept WHERE role_id = #{roleId} ORDER BY dept_id")
    fun selectRoleDeptIds(@Param("roleId") roleId: Long): List<Long>

    @Select("SELECT data_scope FROM sys_role WHERE id = #{roleId} AND deleted = 0")
    fun selectRoleDataScope(@Param("roleId") roleId: Long): String?

    @Select("SELECT menu_id FROM sys_role_menu WHERE role_id = #{roleId} ORDER BY menu_id")
    fun selectRoleMenuIds(@Param("roleId") roleId: Long): List<Long>

    @Select("SELECT id FROM sys_role WHERE lower(role_code) = lower(#{code}) AND deleted = 0")
    fun selectRoleIdByCode(@Param("code") code: String): Long?

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_role
        WHERE lower(role_code) = lower(#{code})
          AND deleted = 0
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """
    )
    fun countRoleCode(@Param("code") code: String, @Param("excludeId") excludeId: Long?): Long

    @Select(
        """
        SELECT COUNT(*)
        FROM sys_user_role ur
        JOIN sys_user u ON u.id = ur.user_id
        WHERE ur.role_id = #{roleId} AND u.deleted = 0
        """
    )
    fun countRoleUsers(@Param("roleId") roleId: Long): Long

    @Insert(
        """
        INSERT INTO sys_role (role_name, role_code, data_scope, sort, status, builtin, remark, create_by, update_by)
        VALUES (#{row.name}, #{row.code}, #{row.dataScope}, #{row.sort}, #{row.status}, 0, #{row.remark}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertRole(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_role
        SET role_name = COALESCE(#{row.name}, role_name),
            data_scope = COALESCE(#{row.dataScope}, data_scope),
            sort = COALESCE(#{row.sort}, sort),
            status = COALESCE(#{row.status}, status),
            remark = COALESCE(#{row.remark}, remark),
            update_by = #{operator}
        WHERE id = #{id} AND deleted = 0 AND builtin = 0
        """
    )
    fun updateRole(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_role
        SET deleted = 1, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0 AND builtin = 0
        """
    )
    fun softDeleteRole(@Param("id") id: Long, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_role_menu WHERE role_id = #{roleId}")
    fun deleteRoleMenus(@Param("roleId") roleId: Long)

    @Insert("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (#{roleId}, #{menuId}) ON CONFLICT DO NOTHING")
    fun insertRoleMenu(@Param("roleId") roleId: Long, @Param("menuId") menuId: Long)

    @Delete("DELETE FROM sys_role_dept WHERE role_id = #{roleId}")
    fun deleteRoleDepts(@Param("roleId") roleId: Long)

    @Insert("INSERT INTO sys_role_dept (role_id, dept_id) VALUES (#{roleId}, #{deptId}) ON CONFLICT DO NOTHING")
    fun insertRoleDept(@Param("roleId") roleId: Long, @Param("deptId") deptId: Long)
}
