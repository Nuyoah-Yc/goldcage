package com.scaffold.system.mapper

import com.scaffold.common.domain.OrderBy
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.datascope.DataScopeSql
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 用户列表 / 计数共用的筛选条件，位于 WHERE u.deleted = 0 之后。 */
private const val USER_FILTERS = """
          <if test="keyword != null and keyword != ''">
          AND (u.username ILIKE CONCAT('%', #{keyword}, '%')
               OR u.nickname ILIKE CONCAT('%', #{keyword}, '%')
               OR u.phone ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND u.status = #{status}</if>
          <if test="deptId != null">
          AND u.dept_id IN (SELECT sd.id FROM sys_dept sd
                            WHERE sd.id = #{deptId} OR CAST(#{deptId} AS VARCHAR) = ANY(string_to_array(sd.ancestors, ',')))
          </if>
          <if test="postId != null">
          AND EXISTS (SELECT 1 FROM sys_user_post fup WHERE fup.user_id = u.id AND fup.post_id = #{postId})
          </if>
"""

/** 用户表的数据权限条件：归属用户即用户本人，归属部门为其所在部门。 */
private const val DATA_SCOPE_FILTER = DataScopeSql.OWNER + "u.id" + DataScopeSql.DEPT + "u.dept_id" + DataScopeSql.END

/** 用户及其角色、岗位关联。 */
@Mapper
interface SysUserMapper {

    @Select(
        "<script>" +
            """
        SELECT COUNT(*)
        FROM sys_user u
        WHERE u.deleted = 0
        """ + USER_FILTERS + DATA_SCOPE_FILTER +
            "</script>"
    )
    fun countUsers(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("deptId") deptId: Long?,
        @Param("postId") postId: Long?,
        @Param("scope") scope: DataScopeCriteria,
    ): Long

    @Select(
        "<script>" +
            """
        SELECT u.id,
               u.username,
               u.nickname,
               u.phone,
               u.email,
               u.dept_id AS "deptId",
               d.dept_name AS "deptName",
               (SELECT string_agg(CAST(p.id AS VARCHAR), ',' ORDER BY p.sort, p.id)
                FROM sys_user_post up
                JOIN sys_post p ON p.id = up.post_id AND p.deleted = 0
                WHERE up.user_id = u.id) AS "postIdsText",
               (SELECT string_agg(CAST(r.id AS VARCHAR), ',' ORDER BY r.sort, r.id)
                FROM sys_user_role ur
                JOIN sys_role r ON r.id = ur.role_id AND r.deleted = 0
                WHERE ur.user_id = u.id) AS "roleIdsText",
               COALESCE((SELECT string_agg(p.post_name, ',' ORDER BY p.sort, p.id)
                         FROM sys_user_post up
                         JOIN sys_post p ON p.id = up.post_id AND p.deleted = 0
                         WHERE up.user_id = u.id), '') AS "postName",
               COALESCE((SELECT string_agg(r.role_name, ',' ORDER BY r.sort, r.id)
                         FROM sys_user_role ur
                         JOIN sys_role r ON r.id = ur.role_id AND r.deleted = 0
                         WHERE ur.user_id = u.id), '') AS "roleName",
               u.status,
               to_char(u.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               to_char(u.last_login_time, 'YYYY-MM-DD HH24:MI') AS "lastLogin"
        FROM sys_user u
        LEFT JOIN sys_dept d ON d.id = u.dept_id
        WHERE u.deleted = 0
        """ + USER_FILTERS + DATA_SCOPE_FILTER +
            """
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        """ +
            "</script>"
    )
    fun selectUsers(
        @Param("keyword") keyword: String?,
        @Param("status") status: Int?,
        @Param("deptId") deptId: Long?,
        @Param("postId") postId: Long?,
        @Param("scope") scope: DataScopeCriteria,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    /** 权限关系图的用户节点：遵守数据权限，只取图谱展示所需字段。 */
    @Select(
        "<script>" +
            """
        SELECT u.id, u.username, u.nickname, d.dept_name AS "deptName", u.status
        FROM sys_user u
        LEFT JOIN sys_dept d ON d.id = u.dept_id
        WHERE u.deleted = 0
        """ + DATA_SCOPE_FILTER +
            """
        ORDER BY u.id
        LIMIT 2000
        """ +
            "</script>"
    )
    fun selectGraphUsers(@Param("scope") scope: DataScopeCriteria): List<Map<String, Any?>>

    /** 目标用户是否存在且在数据权限范围内，用户写操作前校验。 */
    @Select(
        "<script>" +
            """
        SELECT COUNT(*)
        FROM sys_user u
        WHERE u.id = #{id} AND u.deleted = 0
        """ + DATA_SCOPE_FILTER +
            "</script>"
    )
    fun countUserInScope(@Param("id") id: Long, @Param("scope") scope: DataScopeCriteria): Long

    @Select(
        """
        SELECT u.id, u.dept_id AS "deptId"
        FROM sys_user u
        WHERE lower(u.username) = lower(#{username}) AND u.deleted = 0 AND u.status = 1
        LIMIT 1
        """
    )
    fun selectUserProfileByUsername(@Param("username") username: String): Map<String, Any?>?

    @Select("SELECT role_id FROM sys_user_role WHERE user_id = #{id}")
    fun selectUserRoleIds(@Param("id") id: Long): List<Long>

    @Select("SELECT dept_id FROM sys_user WHERE id = #{id}")
    fun selectUserDeptId(@Param("id") id: Long): Long?

    /** 按 ID 取登录账号，含已删除用户，用于作废其会话。 */
    @Select("SELECT username FROM sys_user WHERE id = #{id}")
    fun selectUsername(@Param("id") id: Long): String?

    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM sys_user
        WHERE lower(username) = lower(#{username})
          AND deleted = 0
          <if test="excludeId != null">AND id != #{excludeId}</if>
        </script>
        """
    )
    fun countUsername(@Param("username") username: String, @Param("excludeId") excludeId: Long?): Long

    @Insert(
        """
        INSERT INTO sys_user (username, password, nickname, phone, email, dept_id, status, create_by, update_by)
        VALUES (#{row.username}, #{row.password}, #{row.nickname}, #{row.phone}, #{row.email}, #{row.deptId}, #{row.status}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertUser(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_user
        SET nickname = COALESCE(#{row.nickname}, nickname),
            phone = COALESCE(#{row.phone}, phone),
            email = COALESCE(#{row.email}, email),
            dept_id = COALESCE(#{row.deptId}, dept_id),
            status = COALESCE(#{row.status}, status),
            update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun updateUser(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_user
        SET status = #{status}, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun updateUserStatus(@Param("id") id: Long, @Param("status") status: Int, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_user
        SET password = #{password}, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun resetUserPassword(@Param("id") id: Long, @Param("password") password: String, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_user
        SET deleted = 1, update_by = #{operator}
        WHERE id = #{id} AND deleted = 0
        """
    )
    fun softDeleteUser(@Param("id") id: Long, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    fun deleteUserRoles(@Param("userId") userId: Long)

    @Insert("INSERT INTO sys_user_role (user_id, role_id) VALUES (#{userId}, #{roleId}) ON CONFLICT DO NOTHING")
    fun insertUserRole(@Param("userId") userId: Long, @Param("roleId") roleId: Long)

    @Delete("DELETE FROM sys_user_post WHERE user_id = #{userId}")
    fun deleteUserPosts(@Param("userId") userId: Long)

    @Insert("INSERT INTO sys_user_post (user_id, post_id) VALUES (#{userId}, #{postId}) ON CONFLICT DO NOTHING")
    fun insertUserPost(@Param("userId") userId: Long, @Param("postId") postId: Long)

    @Select(
        """
        SELECT ur.user_id AS "userId", ur.role_id AS "roleId"
        FROM sys_user_role ur
        JOIN sys_user u ON u.id = ur.user_id AND u.deleted = 0
        JOIN sys_role r ON r.id = ur.role_id AND r.deleted = 0
        ORDER BY ur.user_id, ur.role_id
        """
    )
    fun selectUserRoleLinks(): List<Map<String, Any?>>
}
