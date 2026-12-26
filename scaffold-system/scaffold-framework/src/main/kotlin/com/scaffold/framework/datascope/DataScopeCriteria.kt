package com.scaffold.framework.datascope

/**
 * 数据权限范围，供 MyBatis 动态 SQL 以 `scope.allScope`、`scope.userId`、`scope.deptIds` 引用。
 *
 * @property isAllScope 是否全部数据（MyBatis 属性名 allScope）
 * @property userId 当前用户 ID，用于“仅本人”过滤
 * @property deptIds 可访问的部门 ID（已去重、不含 null）
 */
class DataScopeCriteria private constructor(
    val isAllScope: Boolean,
    val userId: Long?,
    deptIds: List<Long>,
) {

    val deptIds: List<Long> = deptIds.toList()

    companion object {
        @JvmStatic
        fun all(): DataScopeCriteria = DataScopeCriteria(true, null, emptyList())

        @JvmStatic
        fun selfOnly(userId: Long?): DataScopeCriteria = DataScopeCriteria(false, userId, emptyList())

        @JvmStatic
        fun limited(userId: Long?, deptIds: List<Long?>?): DataScopeCriteria =
            DataScopeCriteria(false, userId, deptIds.orEmpty().filterNotNull().distinct())
    }
}
