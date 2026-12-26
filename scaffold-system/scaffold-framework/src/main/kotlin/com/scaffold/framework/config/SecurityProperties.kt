package com.scaffold.framework.config

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 接口安全配置（scaffold.security）。
 *
 * @property anonymousPaths 业务追加的免登录地址，支持 Ant 通配符
 */
@ConfigurationProperties("scaffold.security")
data class SecurityProperties(val anonymousPaths: List<String> = emptyList())
