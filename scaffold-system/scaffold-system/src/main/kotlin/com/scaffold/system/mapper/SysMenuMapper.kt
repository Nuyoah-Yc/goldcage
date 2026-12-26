package com.scaffold.system.mapper

import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

/** 菜单。 */
@Mapper
interface SysMenuMapper {

    @Select(
        """
        <script>
        SELECT m.id,
               m.parent_id AS "parentId",
               m.menu_name AS name,
               m.menu_type AS type,
               m.icon,
               m.path,
               m.component,
               m.permission,
               m.sort,
               m.visible,
               m.status
        FROM sys_menu m
        <where>
          <if test="keyword != null and keyword != ''">
          AND (m.menu_name ILIKE CONCAT('%', #{keyword}, '%') OR m.permission ILIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="status != null">AND m.status = #{status}</if>
        </where>
        ORDER BY m.parent_id, m.sort, m.id
        </script>
        """
    )
    fun selectMenus(@Param("keyword") keyword: String?, @Param("status") status: Int?): List<Map<String, Any?>>

    @Select("SELECT COUNT(*) FROM sys_menu WHERE parent_id = #{menuId}")
    fun countMenuChildren(@Param("menuId") menuId: Long): Long

    @Select("SELECT COUNT(*) FROM sys_role_menu WHERE menu_id = #{menuId}")
    fun countMenuRoles(@Param("menuId") menuId: Long): Long

    @Insert(
        """
        INSERT INTO sys_menu (parent_id, menu_name, menu_type, icon, path, component, permission, sort, visible, status, create_by, update_by)
        VALUES (#{row.parentId}, #{row.name}, #{row.type}, #{row.icon}, #{row.path}, #{row.component}, #{row.permission}, #{row.sort}, #{row.visible}, #{row.status}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insertMenu(@Param("row") row: MutableMap<String, Any?>, @Param("operator") operator: String): Int

    @Update(
        """
        UPDATE sys_menu
        SET parent_id = COALESCE(#{row.parentId}, parent_id),
            menu_name = COALESCE(#{row.name}, menu_name),
            menu_type = COALESCE(#{row.type}, menu_type),
            icon = COALESCE(#{row.icon}, icon),
            path = COALESCE(#{row.path}, path),
            component = COALESCE(#{row.component}, component),
            permission = COALESCE(#{row.permission}, permission),
            sort = COALESCE(#{row.sort}, sort),
            visible = COALESCE(#{row.visible}, visible),
            status = COALESCE(#{row.status}, status),
            update_by = #{operator}
        WHERE id = #{id}
        """
    )
    fun updateMenu(@Param("id") id: Long, @Param("row") row: Map<String, Any?>, @Param("operator") operator: String): Int

    @Delete("DELETE FROM sys_menu WHERE id = #{id}")
    fun deleteMenu(@Param("id") id: Long): Int
}
