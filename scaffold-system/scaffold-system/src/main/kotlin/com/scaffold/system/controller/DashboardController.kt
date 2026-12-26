package com.scaffold.system.controller

import com.scaffold.common.domain.R
import com.scaffold.system.service.DashboardService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/dashboard")
class DashboardController(private val service: DashboardService) {

    /** 工作台汇总：range = 24h / 7d / 30d */
    @GetMapping("/summary")
    fun summary(@RequestParam(required = false, defaultValue = "24h") range: String): R<Map<String, Any?>> =
        R.success(service.summary(range))
}
