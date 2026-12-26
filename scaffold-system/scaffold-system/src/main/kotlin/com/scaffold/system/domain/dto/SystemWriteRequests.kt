package com.scaffold.system.domain.dto

/*
 * 系统管理写接口请求体。字段均可空：新增时由服务层校验必填并补默认值，
 * 修改时为 null 的字段保持原值（SQL 使用 COALESCE）。
 */

/**
 * 用户新增 / 修改。
 *
 * @property username 登录账号（仅新增）
 * @property password 初始密码（仅新增，6–64 位），缺省取参数 sys.user.initPassword
 * @property nickname 用户昵称
 * @property phone 手机号
 * @property email 邮箱
 * @property deptId 所属部门 ID
 * @property status 状态：1 正常，0 停用
 * @property roleIds 角色 ID 列表；修改时为 null 表示不变
 * @property postIds 岗位 ID 列表；修改时为 null 表示不变
 */
data class UserWriteRequest(
    val username: String? = null,
    val password: String? = null,
    val nickname: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val deptId: Long? = null,
    val status: Int? = null,
    val roleIds: List<Long>? = null,
    val postIds: List<Long>? = null,
)

/** 用户状态变更，[status] 只能为 1 正常或 0 停用。 */
data class UserStatusRequest(val status: Int? = null)

/** 管理员重置用户密码，[password] 为 6–64 位，缺省取参数 sys.user.initPassword。 */
data class UserPasswordResetRequest(val password: String? = null)

/**
 * 角色新增 / 修改。
 *
 * @property name 角色名称
 * @property code 角色编码（仅新增）
 * @property dataScope 数据权限：ALL、DEPT_AND_CHILD、DEPT、CUSTOM、SELF
 * @property sort 排序
 * @property status 状态：1 正常，0 停用
 * @property remark 备注
 * @property menuIds 授权菜单 ID；修改时为 null 表示不变
 * @property deptIds 自定义数据权限（CUSTOM）可见的部门 ID；修改时为 null 表示不变
 */
data class RoleWriteRequest(
    val name: String? = null,
    val code: String? = null,
    val dataScope: String? = null,
    val sort: Int? = null,
    val status: Int? = null,
    val remark: String? = null,
    val menuIds: List<Long>? = null,
    val deptIds: List<Long>? = null,
)

/**
 * 部门新增 / 修改。
 *
 * @property parentId 上级部门 ID，0 或空为根
 * @property name 部门名称
 * @property leader 负责人
 * @property phone 联系电话
 * @property email 邮箱
 * @property sort 排序
 * @property status 状态：1 正常，0 停用
 */
data class DeptWriteRequest(
    val parentId: Long? = null,
    val name: String? = null,
    val leader: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val sort: Int? = null,
    val status: Int? = null,
)

/**
 * 菜单新增 / 修改。
 *
 * @property parentId 上级菜单 ID，0 或空为根
 * @property name 菜单名称
 * @property type 类型：dir、menu、button
 * @property icon 图标
 * @property path 路由地址
 * @property component 前端组件路径
 * @property permission 权限标识
 * @property sort 排序
 * @property visible 是否显示：1 显示，0 隐藏
 * @property status 状态：1 正常，0 停用
 */
data class MenuWriteRequest(
    val parentId: Long? = null,
    val name: String? = null,
    val type: String? = null,
    val icon: String? = null,
    val path: String? = null,
    val component: String? = null,
    val permission: String? = null,
    val sort: Int? = null,
    val visible: Int? = null,
    val status: Int? = null,
)

/**
 * 岗位新增 / 修改。
 *
 * @property postCode 岗位编码（仅新增）
 * @property postName 岗位名称
 * @property sort 排序
 * @property status 状态：1 正常，0 停用
 * @property remark 备注
 */
data class PostWriteRequest(
    val postCode: String? = null,
    val postName: String? = null,
    val sort: Int? = null,
    val status: Int? = null,
    val remark: String? = null,
)

/**
 * 字典类型新增 / 修改。
 *
 * @property dictName 字典名称
 * @property dictType 字典类型编码（仅新增）
 * @property status 状态：1 正常，0 停用
 * @property remark 备注
 */
data class DictTypeWriteRequest(
    val dictName: String? = null,
    val dictType: String? = null,
    val status: Int? = null,
    val remark: String? = null,
)

/**
 * 字典数据新增 / 修改。
 *
 * @property dictType 所属字典类型编码
 * @property label 显示标签
 * @property value 字典值
 * @property sort 排序
 * @property status 状态：1 正常，0 停用
 * @property tone 标签色调
 * @property def 是否默认选项
 * @property remark 备注
 */
data class DictDataWriteRequest(
    val dictType: String? = null,
    val label: String? = null,
    val value: String? = null,
    val sort: Int? = null,
    val status: Int? = null,
    val tone: String? = null,
    val def: Boolean? = null,
    val remark: String? = null,
)

/**
 * 参数配置新增 / 修改。
 *
 * @property name 参数名称
 * @property key 参数键名（仅新增）
 * @property value 参数键值
 * @property type 参数类型：Y 系统、N 业务
 * @property builtin 是否系统内置；内置参数只能改参数键值和备注，不可删除
 * @property remark 备注
 */
data class ConfigWriteRequest(
    val name: String? = null,
    val key: String? = null,
    val value: String? = null,
    val type: String? = null,
    val builtin: Boolean? = null,
    val remark: String? = null,
)
