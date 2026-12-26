package com.scaffold.admin.controller

import com.scaffold.common.domain.R
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

@RestController
@RequestMapping("/api")
class HealthController {

    /** 健康检查：status 固定 UP，time 为服务端当前时间 */
    @GetMapping("/health")
    fun health(): R<Map<String, Any>> = R.success(
        mapOf(
            "status" to "UP",
            "time" to OffsetDateTime.now().toString(),
        )
    )
}
