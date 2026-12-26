package com.scaffold.framework.config

import com.scaffold.framework.security.JwtAuthenticationFilter
import com.scaffold.framework.security.RestAccessDeniedHandler
import com.scaffold.framework.security.RestAuthenticationEntryPoint
import jakarta.servlet.DispatcherType
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher

@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(SecurityProperties::class)
class SecurityConfig {

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        jwtAuthenticationFilter: JwtAuthenticationFilter,
        restAuthenticationEntryPoint: RestAuthenticationEntryPoint,
        restAccessDeniedHandler: RestAccessDeniedHandler,
        securityProperties: SecurityProperties,
        @Value("\${springdoc.api-docs.enabled:false}") apiDocsEnabled: Boolean,
    ): SecurityFilterChain {
        http {
            csrf { disable() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            exceptionHandling {
                authenticationEntryPoint = restAuthenticationEntryPoint
                accessDeniedHandler = restAccessDeniedHandler
            }
            authorizeHttpRequests {
                // 推送等异步响应结束时会再分派一次，此时请求早已通过校验，且登录信息不再保留
                authorize(DispatcherTypeRequestMatcher(DispatcherType.ASYNC), permitAll)
                authorize("/api/health", permitAll)
                authorize("/api/auth/captcha", permitAll)
                authorize("/api/auth/login", permitAll)
                // 接口文档只在开启时免登录，正式环境默认关闭
                if (apiDocsEnabled) API_DOC_PATHS.forEach { authorize(it, permitAll) }
                securityProperties.anonymousPaths.forEach { authorize(it, permitAll) }
                authorize(anyRequest, authenticated)
            }
            addFilterBefore<UsernamePasswordAuthenticationFilter>(jwtAuthenticationFilter)
        }
        return http.build()
    }

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()

    @Bean
    fun userDetailsService(): UserDetailsService = UserDetailsService {
        throw UsernameNotFoundException("Authentication is handled by JWT")
    }

    @Bean
    fun authenticationManager(userDetailsService: UserDetailsService, passwordEncoder: PasswordEncoder): AuthenticationManager {
        val provider = DaoAuthenticationProvider(userDetailsService)
        provider.setPasswordEncoder(passwordEncoder)
        return ProviderManager(provider)
    }

    companion object {
        private val API_DOC_PATHS =
            listOf("/doc.html", "/webjars/**", "/favicon.ico", "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
    }
}
