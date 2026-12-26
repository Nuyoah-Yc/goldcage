package com.scaffold.system.domain.vo

/**
 * 当前登录用户信息。
 *
 * @property userId 用户 ID
 * @property username 登录账号
 * @property nickname 用户昵称
 * @property deptId 所属部门 ID
 * @property deptName 所属部门名称
 * @property roles 已启用角色编码
 * @property permissions 权限码；超级管理员为全部启用权限
 * @property defaultTheme 默认外观 light / dark / auto，取参数 sys.index.appearance；用户自己选过外观时以用户的为准
 */
data class CurrentUserResponse(
    val userId: Long?,
    val username: String?,
    val nickname: String?,
    val deptId: Long?,
    val deptName: String?,
    val roles: List<String>,
    val permissions: List<String>,
    val defaultTheme: String,
)

/**
 * 登录页验证码。
 *
 * @property enabled 是否需要验证码；为 false 时其余字段为空，登录不必提交验证码
 * @property uuid 校验键，登录时作为 captchaUuid 提交
 * @property image PNG 图片的 data URL
 */
data class CaptchaResponse(val enabled: Boolean, val uuid: String? = null, val image: String? = null)

/**
 * 登录成功响应。
 *
 * @property token JWT 访问令牌
 * @property expiresIn 有效期（秒）
 */
data class LoginResponse(val token: String, val expiresIn: Long)

/**
 * 前端路由树节点。
 *
 * @property id 菜单 ID
 * @property parentId 上级菜单 ID
 * @property name 菜单名称
 * @property path 路由地址
 * @property component 前端组件路径
 * @property icon 图标
 * @property permission 权限标识
 * @property visible 是否在导航中显示；false 时只注册路由，用于详情页等不进菜单的页面
 * @property children 子路由
 */
class RouteVO(
    val id: Long?,
    val parentId: Long?,
    val name: String?,
    val path: String?,
    val component: String?,
    val icon: String?,
    val permission: String?,
    val visible: Boolean,
    val children: MutableList<RouteVO> = mutableListOf(),
)
