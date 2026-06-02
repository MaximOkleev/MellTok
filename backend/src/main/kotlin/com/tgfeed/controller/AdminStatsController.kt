package com.tgfeed.controller

import com.tgfeed.service.AdminStatsService
import com.tgfeed.service.AuthService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/admin/stats")
class AdminStatsController(
    private val authService: AuthService,
    private val adminStatsService: AdminStatsService
) {
    @GetMapping
    fun stats(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)
            ResponseEntity.ok(adminStatsService.stats())
        } catch (e: Exception) {
            ResponseEntity.status(403).body(mapOf("error" to (e.message ?: "Stats load failed")))
        }
    }
}