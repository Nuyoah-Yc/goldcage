package com.scaffold.admin

import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.PostgreSQLContainer

/**
 * 集成测试的临时 PostgreSQL 与 Redis：测试启动时用 Docker 创建，结束后自动删除，只需本机 Docker 在运行。
 * 连接信息由 @ServiceConnection 直接提供，不读取 DB_HOST、REDIS_HOST 等环境变量，测试不会写入开发库。
 *
 * 与 [CaptchaCodes] 一样由启动类扫描生效，测试类无需另行引入；各测试上下文共用同一组容器。
 */
@Configuration(proxyBeanMethods = false)
class TestInfrastructure {

    @Bean
    @ServiceConnection
    fun postgresContainer(): PostgreSQLContainer<*> = postgres

    @Bean
    @ServiceConnection(name = "redis")
    fun redisContainer(): GenericContainer<*> = redis

    // 镜像版本与根目录 docker-compose.yml 保持一致
    private companion object {
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:18-alpine")
        val redis: GenericContainer<*> = GenericContainer("redis:7-alpine").withExposedPorts(6379)
    }
}
