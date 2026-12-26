package com.scaffold.modules.probe

import com.scaffold.common.domain.R
import com.scaffold.framework.datascope.DataScope
import com.scaffold.framework.datascope.DataScopeContext
import com.scaffold.framework.datascope.DataScopeCriteria
import com.scaffold.framework.datascope.DataScopeSql
import com.scaffold.framework.param.ParamReader
import com.scaffold.framework.security.currentUsername
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/*
 * 测试用业务包：只放在 com.scaffold.modules 下，不在启动类或系统模块做任何登记，
 * 用来验证业务模块的接口、Mapper、数据权限、参数读取和免登录地址可以直接使用。
 */

@Mapper
interface ProbeMapper {

    /** 以两行内置数据代替业务表：创建人分别为 admin 与 username。 */
    @Select(
        "<script>" +
            """
        SELECT t.id
        FROM (VALUES (1, 'admin'), (2, CAST(#{username} AS VARCHAR))) AS t(id, create_by)
        LEFT JOIN sys_user cu ON lower(cu.username) = lower(t.create_by) AND cu.deleted = 0
        WHERE 1 = 1
        """ + DataScopeSql.OWNER + "cu.id" + DataScopeSql.DEPT + "cu.dept_id" + DataScopeSql.END +
            """
        ORDER BY t.id
        </script>"""
    )
    fun selectIds(@Param("username") username: String, @Param("scope") scope: DataScopeCriteria): List<Int>
}

@Service
class ProbeService(private val mapper: ProbeMapper, private val params: ParamReader) {

    @DataScope
    fun ids(): List<Int> = mapper.selectIds(currentUsername(), DataScopeContext.current())

    fun limit(): Int = params.int("PROBE.limit", -1)
}

@RestController
@RequestMapping("/api/probe")
class ProbeController(private val service: ProbeService) {

    @GetMapping("/orders")
    fun orders(): R<List<Int>> = R.success(service.ids())

    @GetMapping("/public/info")
    fun info(): R<Map<String, Any?>> =
        R.success(mapOf("operator" to currentUsername(), "limit" to service.limit()))
}
