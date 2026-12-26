package com.scaffold.framework.datascope

/**
 * 数据权限 SQL 条件（全部数据、本人或可见部门），拼进 `<script>` 动态 SQL 的 WHERE 之后，参数名固定为 `scope`：
 *
 * ```
 * DataScopeSql.OWNER + "u.id" + DataScopeSql.DEPT + "u.dept_id" + DataScopeSql.END
 * ```
 *
 * 两处填“归属用户 ID 列”和“归属部门 ID 列”。只有 create_by（创建账号）的业务表先关联用户表取得这两列：
 *
 * ```
 * LEFT JOIN sys_user cu ON lower(cu.username) = lower(t.create_by) AND cu.deleted = 0
 * ```
 *
 * Service 方法需标注 [DataScope]，并把 [DataScopeContext.current] 作为 `scope` 传给 Mapper；漏标时按全部数据处理。
 */
object DataScopeSql {

    const val OWNER = """
          AND (
              #{scope.allScope} = TRUE
              OR """

    const val DEPT = """ = #{scope.userId}
              <if test="scope.deptIds != null and scope.deptIds.size > 0">
              OR """

    const val END = """ IN
              <foreach collection="scope.deptIds" item="scopeDeptId" open="(" separator="," close=")">
                  #{scopeDeptId}
              </foreach>
              </if>
          )
"""
}
