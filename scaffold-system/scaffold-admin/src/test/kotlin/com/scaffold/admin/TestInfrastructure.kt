package com.scaffold.admin

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.test.context.DynamicPropertyRegistrar
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.containers.wait.strategy.Wait
import java.nio.file.Files
import java.nio.file.Path

/**
 * 集成测试的临时 PostgreSQL、Redis 与 ZeroTier 控制器：测试启动时用 Docker 创建，结束后自动删除，只需本机 Docker 在运行。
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

    @Bean
    fun zerotierContainer(): GenericContainer<*> = zerotier

    /** 控制器的地址和访问令牌要等它启动后才知道。 */
    @Bean
    fun zerotierProperties(@Qualifier("zerotierContainer") container: GenericContainer<*>) = DynamicPropertyRegistrar { registry ->
        Files.writeString(ZEROTIER_TOKEN, container.execInContainer("cat", "/var/lib/zerotier-one/authtoken.secret").stdout)
        registry.add("scaffold.network.controller-url") { "http://${container.host}:${container.getMappedPort(9993)}" }
        registry.add("scaffold.network.token-file") { ZEROTIER_TOKEN.toString() }
    }

    // 镜像版本与根目录 compose.admin.yaml 保持一致
    private companion object {
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:18-alpine")
        val redis: GenericContainer<*> = GenericContainer("redis:7-alpine").withExposedPorts(6379)
        val zerotier: GenericContainer<*> = GenericContainer("zyclonite/zerotier:router-1.16.2").withExposedPorts(9993)
            .withCreateContainerCmdModifier { it.withEntrypoint("entrypoint.sh", "-U") }
            .withEnv(mapOf("ZT_OVERRIDE_LOCAL_CONF" to "true", "ZT_ALLOW_MANAGEMENT_FROM" to "0.0.0.0/0"))
            .waitingFor(Wait.forSuccessfulCommand("zerotier-cli info"))
    }
}

/** 控制器的访问令牌文件；暂时挪开它，就能模拟虚拟网络服务没有启动。 */
val ZEROTIER_TOKEN: Path = Path.of("target/test-zerotier-token")
