package com.scaffold.admin

import org.apache.ibatis.annotations.Mapper
import org.mybatis.spring.annotation.MapperScan
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

/** Mapper 按 @Mapper 注解在 com.scaffold 下自动扫描，新增业务包无需在此登记。 */
@MapperScan(basePackages = ["com.scaffold"], annotationClass = Mapper::class)
@SpringBootApplication(scanBasePackages = ["com.scaffold"])
class ScaffoldAdminApplication

fun main(args: Array<String>) {
    runApplication<ScaffoldAdminApplication>(*args)
}
