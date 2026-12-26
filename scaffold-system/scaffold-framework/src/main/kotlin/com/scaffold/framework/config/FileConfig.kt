package com.scaffold.framework.config

import com.scaffold.framework.file.FileProperties
import com.scaffold.framework.file.FileStorage
import com.scaffold.framework.file.LocalFileStorage
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(FileProperties::class)
class FileConfig {

    /** 默认的本地存储；业务注册的 [FileStorage] 标注 `@Primary` 后优先使用。 */
    @Bean
    fun localFileStorage(properties: FileProperties): FileStorage = LocalFileStorage(properties.dir)
}
