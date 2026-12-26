package com.scaffold.system.mapper

import com.scaffold.framework.audit.ClientInfo
import com.scaffold.system.domain.AuthUserRow
import com.scaffold.system.domain.MenuRow
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

@Mapper
interface AuthMapper {

    @Select(
        """
        SELECT u.id, u.username, u.password, u.nickname, u.status, u.dept_id, d.dept_name
        FROM sys_user u
        LEFT JOIN sys_dept d ON d.id = u.dept_id
        WHERE lower(u.username) = lower(#{username}) AND u.deleted = 0
        LIMIT 1
        """
    )
    fun selectUserByUsername(@Param("username") username: String?): AuthUserRow?

    @Select(
        """
        SELECT r.role_code
        FROM sys_user_role ur
        JOIN sys_role r ON r.id = ur.role_id
        WHERE ur.user_id = #{userId} AND r.status = 1 AND r.deleted = 0
        ORDER BY r.sort, r.id
        """
    )
    fun selectRoleCodes(@Param("userId") userId: Long?): List<String>

    @Select(
        """
        SELECT DISTINCT m.permission
        FROM sys_user_role ur
        JOIN sys_role r ON r.id = ur.role_id AND r.status = 1 AND r.deleted = 0
        JOIN sys_role_menu rm ON rm.role_id = ur.role_id
        JOIN sys_menu m ON m.id = rm.menu_id
        WHERE ur.user_id = #{userId}
          AND m.status = 1
          AND m.permission IS NOT NULL
          AND m.permission <> ''
        ORDER BY m.permission
        """
    )
    fun selectPermissions(@Param("userId") userId: Long?): List<String>

    @Select(
        """
        SELECT DISTINCT m.id, m.parent_id, m.menu_name, m.menu_type, m.icon, m.path,
               m.component, m.permission, m.sort, m.visible
        FROM sys_user_role ur
        JOIN sys_role r ON r.id = ur.role_id AND r.status = 1 AND r.deleted = 0
        JOIN sys_role_menu rm ON rm.role_id = ur.role_id
        JOIN sys_menu m ON m.id = rm.menu_id
        WHERE ur.user_id = #{userId}
          AND m.status = 1
          AND m.menu_type IN ('dir', 'menu')
        ORDER BY m.parent_id, m.sort, m.id
        """
    )
    fun selectRouteMenus(@Param("userId") userId: Long?): List<MenuRow>

    /** 用户经由启用的角色得到的菜单与按钮。 */
    @Select(
        """
        SELECT DISTINCT rm.menu_id
        FROM sys_user_role ur
        JOIN sys_role r ON r.id = ur.role_id AND r.status = 1 AND r.deleted = 0
        JOIN sys_role_menu rm ON rm.role_id = ur.role_id
        WHERE ur.user_id = #{userId}
        """
    )
    fun selectMenuIds(@Param("userId") userId: Long): List<Long>

    /** 超级管理员：全部启用的权限码 */
    @Select(
        """
        SELECT DISTINCT permission
        FROM sys_menu
        WHERE status = 1 AND permission IS NOT NULL AND permission <> ''
        ORDER BY permission
        """
    )
    fun selectAllPermissions(): List<String>

    /** 超级管理员：全部启用的目录与菜单，隐藏项由 visible 标记 */
    @Select(
        """
        SELECT id, parent_id, menu_name, menu_type, icon, path, component, permission, sort, visible
        FROM sys_menu
        WHERE status = 1 AND menu_type IN ('dir', 'menu')
        ORDER BY parent_id, sort, id
        """
    )
    fun selectAllRouteMenus(): List<MenuRow>

    /** eventType：LOGIN 登录，LOGOUT 退出；登录统计只计 LOGIN */
    @Insert(
        """
        INSERT INTO sys_login_log (username, event_type, ip, browser, os, status, msg, login_time)
        VALUES (#{username}, #{eventType}, #{client.ip}, #{client.browser}, #{client.os}, #{status}, #{msg}, LOCALTIMESTAMP)
        """
    )
    fun insertLoginLog(
        @Param("username") username: String?,
        @Param("eventType") eventType: String,
        @Param("client") client: ClientInfo?,
        @Param("status") status: Int,
        @Param("msg") msg: String,
    )

    /** 登录成功后记录最近登录时间（sys_user.last_login_time），用户列表与看板据此展示 */
    @Update("UPDATE sys_user SET last_login_time = LOCALTIMESTAMP WHERE id = #{userId} AND deleted = 0")
    fun updateLastLoginTime(@Param("userId") userId: Long?)

    /** 参数仍是 [old] 时换成 [value]；已被改过的不动。 */
    @Update("UPDATE sys_config SET config_value = #{value} WHERE config_key = #{key} AND config_value = #{old}")
    fun replaceConfigValue(@Param("key") key: String, @Param("old") old: String, @Param("value") value: String): Int

    @Update(
        """
        UPDATE sys_user
        SET password = #{password}, update_by = #{username}, update_time = LOCALTIMESTAMP
        WHERE id = #{userId} AND deleted = 0
        """
    )
    fun updatePassword(
        @Param("userId") userId: Long?,
        @Param("username") username: String?,
        @Param("password") password: String,
    ): Int
}
