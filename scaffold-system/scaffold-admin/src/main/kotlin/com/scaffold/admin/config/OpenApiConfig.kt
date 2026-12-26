package com.scaffold.admin.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** 接口文档：开启后访问 /doc.html，点「Authorize」填入登录返回的 token 即可调试需要登录的接口。 */
@Configuration
@ConditionalOnProperty("springdoc.api-docs.enabled", havingValue = "true")
class OpenApiConfig {

    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(Info().title("后台管理脚手架接口").description("统一返回结构为 code、message、data、traceId；code 为 200 表示成功。"))
        .components(
            Components().addSecuritySchemes(
                BEARER,
                SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"),
            )
        )
        .addSecurityItem(SecurityRequirement().addList(BEARER))

    companion object {
        private const val BEARER = "BearerAuth"
    }
}
