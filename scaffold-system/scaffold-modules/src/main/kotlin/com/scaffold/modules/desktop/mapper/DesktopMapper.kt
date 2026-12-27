package com.scaffold.modules.desktop.mapper

import com.scaffold.common.domain.OrderBy
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.datascope.DataScopeSql
import com.scaffold.modules.desktop.domain.AssignedDesktop
import com.scaffold.modules.desktop.domain.DesktopInstance
import com.scaffold.modules.desktop.domain.DesktopUser
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Options
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

const val HARDWARE_PREFIX = "desktop.hardware."

/** 同一次读取取得桌面和参数的快照，状态刷新时不必为每台桌面再查一次。 */
private const val WITH_HARDWARE = """
    SELECT t.*, c.config_value AS hardware_json
    FROM desktop_instance t
    LEFT JOIN sys_config c ON lower(c.config_key) = '$HARDWARE_PREFIX' || t.hardware_key
    WHERE t.deleted = 0
"""

/** 当前用户可见的桌面：按创建人（cu）的数据权限过滤，列表、实时推送和操作校验共用。 */
private const val VISIBLE = """
        FROM desktop_instance t
        LEFT JOIN sys_user cu ON lower(cu.username) = lower(t.create_by) AND cu.deleted = 0
        WHERE t.deleted = 0
""" + DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END

private const val FILTERS = """
        <if test="keyword != null and keyword != ''">
        AND (t.instance_name ILIKE CONCAT('%', #{keyword}, '%') OR t.hostname ILIKE CONCAT('%', #{keyword}, '%')
             OR t.remark ILIKE CONCAT('%', #{keyword}, '%'))
        </if>
        <if test="ids != null">
        AND t.id IN <foreach collection="ids" item="one" open="(" separator="," close=")">#{one}</foreach>
        </if>
"""

@Mapper
interface DesktopMapper {

    @Select("<script>SELECT COUNT(*) $VISIBLE $FILTERS</script>")
    fun count(
        @Param("keyword") keyword: String?,
        @Param("ids") ids: Collection<Long>?,
        @Param("scope") scope: DataScopeCriteria,
    ): Long

    /** 列表与详情字段；不含任何密码，只标明是否已设置；订阅链接只给出域名，用来认出是哪一个。 */
    @Select(
        """
        <script>
        SELECT t.id, t.instance_key AS "instanceKey", t.instance_name AS "name", t.remark, t.hostname, t.timezone, t.page_title AS "pageTitle",
               t.scale, t.memory_mb AS "memoryMb", t.cpu_limit AS "cpuLimit",
               t.lan_access AS "lanAccess", t.allowed_origins AS "allowedOrigins",
               t.login_user AS "loginUser", t.proxy_type AS "proxyType", t.proxy_host AS "proxyHost", t.proxy_port AS "proxyPort",
               t.proxy_username AS "proxyUsername", (COALESCE(t.proxy_password, '') != '') AS "proxyPasswordSet",
               substring(t.subscription_url from '^https://([^/?#]+)') AS "subscriptionHost", t.proxy_node AS "proxyNode",
               t.host_access AS "hostAccess", t.microphone, t.webcam, t.hardware_key AS "hardwareKey",
               t.network_id AS "networkId", t.network_ip AS "networkIp",
               t.data_volume AS "dataVolume", t.import_sources AS "importSources",
               t.compose_project AS "composeProject", t.create_by AS "createBy",
               to_char(t.create_time, 'YYYY-MM-DD HH24:MI') AS "createTime",
               to_char(t.update_time, 'YYYY-MM-DD HH24:MI') AS "updateTime"
        $VISIBLE $FILTERS
        ORDER BY ${'$'}{orderBy.sql}
        LIMIT #{pageSize} OFFSET #{offset}
        </script>
        """
    )
    fun select(
        @Param("keyword") keyword: String?,
        @Param("ids") ids: Collection<Long>?,
        @Param("scope") scope: DataScopeCriteria,
        @Param("orderBy") orderBy: OrderBy,
        @Param("offset") offset: Int,
        @Param("pageSize") pageSize: Int,
    ): List<Map<String, Any?>>

    @Select("<script>SELECT t.id $VISIBLE</script>")
    fun selectVisibleIds(@Param("scope") scope: DataScopeCriteria): List<Long>

    @Select("<script>SELECT COUNT(*) $VISIBLE AND t.id = #{id}</script>")
    fun countVisible(@Param("id") id: Long, @Param("scope") scope: DataScopeCriteria): Long

    @Select("$WITH_HARDWARE ORDER BY t.id")
    fun selectAll(): List<DesktopInstance>

    @Select("$WITH_HARDWARE AND t.id = #{id}")
    fun selectById(@Param("id") id: Long): DesktopInstance?

    /** 可以引用的硬件配置，只取标识和名称。参数键名不区分大小写，桌面保存的标识统一为小写。 */
    @Select(
        """
        SELECT lower(substr(config_key, ${HARDWARE_PREFIX.length + 1})) AS "key", config_name AS "name"
        FROM sys_config WHERE lower(config_key) LIKE '$HARDWARE_PREFIX%' ORDER BY 1
        """
    )
    fun selectHardware(): List<Map<String, Any?>>

    @Select("SELECT EXISTS(SELECT 1 FROM desktop_instance WHERE deleted = 0 AND hardware_key = #{key})")
    fun referencesHardware(@Param("key") key: String): Boolean

    @Insert(
        """
        INSERT INTO desktop_instance (
            instance_key, instance_name, remark, hostname, timezone, page_title, scale, memory_mb, cpu_limit,
            lan_access, allowed_origins, login_user, login_password, keyring_password,
            proxy_type, proxy_host, proxy_port, proxy_username, proxy_password, subscription_url, proxy_node, host_access, microphone, webcam,
            hardware_key, data_volume, import_sources, network_id, network_ip, network_member, network_identity,
            compose_project, applied_hash, desired_running, create_by, update_by)
        VALUES (
            #{row.instanceKey}, #{row.instanceName}, #{row.remark}, #{row.hostname}, #{row.timezone}, #{row.pageTitle},
            #{row.scale}, #{row.memoryMb}, #{row.cpuLimit},
            #{row.lanAccess}, #{row.allowedOrigins}, #{row.loginUser}, #{row.loginPassword},
            #{row.keyringPassword}, #{row.proxyType}, #{row.proxyHost}, #{row.proxyPort}, #{row.proxyUsername}, #{row.proxyPassword},
            #{row.subscriptionUrl}, #{row.proxyNode}, #{row.hostAccess}, #{row.microphone}, #{row.webcam},
            #{row.hardwareKey}, #{row.dataVolume}, #{row.importSources}, #{row.networkId}, #{row.networkIp}, #{row.networkMember}, #{row.networkIdentity},
            #{row.composeProject}, #{row.appliedHash}, #{row.desiredRunning}, #{operator}, #{operator})
        """
    )
    @Options(useGeneratedKeys = true, keyProperty = "row.id", keyColumn = "id")
    fun insert(@Param("row") row: DesktopInstance, @Param("operator") operator: String): Int

    /** 只更新配置；运行相关的字段由 [updateApplied]、[updateDesired]、[updateError] 单独维护，互不覆盖。 */
    @Update(
        """
        UPDATE desktop_instance
        SET instance_name = #{row.instanceName}, remark = #{row.remark}, hostname = #{row.hostname},
            timezone = #{row.timezone}, page_title = #{row.pageTitle}, scale = #{row.scale}, memory_mb = #{row.memoryMb},
            cpu_limit = #{row.cpuLimit}, lan_access = #{row.lanAccess},
            allowed_origins = #{row.allowedOrigins}, login_user = #{row.loginUser}, login_password = #{row.loginPassword},
            proxy_type = #{row.proxyType}, proxy_host = #{row.proxyHost}, proxy_port = #{row.proxyPort},
            proxy_username = #{row.proxyUsername}, proxy_password = #{row.proxyPassword},
            subscription_url = #{row.subscriptionUrl}, proxy_node = #{row.proxyNode}, host_access = #{row.hostAccess},
            microphone = #{row.microphone}, webcam = #{row.webcam}, hardware_key = #{row.hardwareKey}, network_id = #{row.networkId}, network_ip = #{row.networkIp},
            network_member = #{row.networkMember}, network_identity = #{row.networkIdentity}, update_by = #{operator}
        WHERE id = #{row.id} AND deleted = 0
        """
    )
    fun updateConfig(@Param("row") row: DesktopInstance, @Param("operator") operator: String): Int

    /** 已按当前配置重建容器：记录配置摘要，不再属于原来的 Compose 项目。 */
    @Update("UPDATE desktop_instance SET applied_hash = #{hash}, compose_project = NULL WHERE id = #{id}")
    fun updateApplied(@Param("id") id: Long, @Param("hash") hash: String): Int

    @Update("UPDATE desktop_instance SET desired_running = #{running} WHERE id = #{id}")
    fun updateDesired(@Param("id") id: Long, @Param("running") running: Boolean): Int

    @Update("UPDATE desktop_instance SET last_error = #{error} WHERE id = #{id}")
    fun updateError(@Param("id") id: Long, @Param("error") error: String?): Int

    /**
     * 已用备份覆盖数据：换成备份里的钥匙环口令，否则恢复出来的登录状态无法解锁；旧目录属于被覆盖的数据，不再合并。
     * 清空配置摘要，让下次启动按新的挂载方式重建容器。
     */
    @Update("UPDATE desktop_instance SET keyring_password = #{password}, import_sources = NULL, applied_hash = NULL WHERE id = #{id}")
    fun updateRestored(@Param("id") id: Long, @Param("password") password: String?): Int

    @Update("UPDATE desktop_instance SET import_sources = NULL WHERE id = #{id}")
    fun clearImports(@Param("id") id: Long): Int

    /** 数据权限范围内已删除、数据卷没有被现有桌面使用的桌面，最近删除的在前；数据卷是否还在由调用方核对。 */
    @Select(
        """
        <script>
        SELECT t.* FROM desktop_instance t
        LEFT JOIN sys_user cu ON lower(cu.username) = lower(t.create_by) AND cu.deleted = 0
        WHERE t.deleted = 1 AND NOT EXISTS (SELECT 1 FROM desktop_instance o WHERE o.deleted = 0 AND o.data_volume = t.data_volume)
        """ + DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END + """
        ORDER BY t.update_time DESC, t.id DESC
        </script>
        """
    )
    fun selectDeleted(@Param("scope") scope: DataScopeCriteria): List<DesktopInstance>

    /** 数据权限范围内的账号（小写）。备份按所属桌面的创建人过滤，桌面删除后仍然适用。 */
    @Select("<script>SELECT lower(cu.username) FROM sys_user cu WHERE cu.deleted = 0 " + DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END + "</script>")
    fun selectVisibleOwners(@Param("scope") scope: DataScopeCriteria): List<String>

    // ── 使用人 ──

    /** 这些桌面的使用人；已删除的账号不算。 */
    @Select(
        """
        <script>
        SELECT du.desktop_id, du.user_id, u.nickname, u.username, (u.status = 1) AS active
        FROM desktop_user du JOIN sys_user u ON u.id = du.user_id AND u.deleted = 0
        WHERE du.desktop_id IN <foreach collection="ids" item="one" open="(" separator="," close=")">#{one}</foreach>
        ORDER BY du.create_time, du.user_id
        </script>
        """
    )
    fun selectUsers(@Param("ids") ids: Collection<Long>): List<DesktopUser>

    /** 分配给该账号的桌面；账号停用后立即为空。 */
    @Select(
        """
        SELECT t.id, t.instance_name AS name
        FROM desktop_instance t
        JOIN desktop_user du ON du.desktop_id = t.id
        JOIN sys_user u ON u.id = du.user_id AND u.deleted = 0 AND u.status = 1
        WHERE t.deleted = 0 AND lower(u.username) = lower(#{username})
        ORDER BY t.id
        """
    )
    fun selectAssigned(@Param("username") username: String): List<AssignedDesktop>

    /** 数据权限范围内可以分配的账号。 */
    @Select(
        "<script>SELECT cu.id, cu.nickname, cu.username FROM sys_user cu WHERE cu.deleted = 0 AND cu.status = 1 " +
            DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END + " ORDER BY cu.id</script>"
    )
    fun selectAssignable(@Param("scope") scope: DataScopeCriteria): List<Map<String, Any?>>

    @Insert("INSERT INTO desktop_user (desktop_id, user_id, create_by) VALUES (#{desktopId}, #{userId}, #{operator}) ON CONFLICT DO NOTHING")
    fun insertUser(@Param("desktopId") desktopId: Long, @Param("userId") userId: Long, @Param("operator") operator: String): Int

    @Delete("DELETE FROM desktop_user WHERE desktop_id = #{desktopId} AND user_id = #{userId}")
    fun deleteUser(@Param("desktopId") desktopId: Long, @Param("userId") userId: Long): Int

    /** 包括已删除账号留下的分配。 */
    @Select("SELECT user_id FROM desktop_user WHERE desktop_id = #{desktopId}")
    fun selectUserIds(@Param("desktopId") desktopId: Long): List<Long>

    @Update("UPDATE desktop_instance SET deleted = 1, update_by = #{operator} WHERE id = #{id} AND deleted = 0")
    fun softDelete(@Param("id") id: Long, @Param("operator") operator: String): Int

    /** 内置管理员的密码摘要，用来提醒仍在使用默认密码。 */
    @Select("SELECT password FROM sys_user WHERE lower(username) = 'admin' AND deleted = 0")
    fun selectAdminPasswordHash(): String?
}
