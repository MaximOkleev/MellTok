package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AdminStatsService
import com.melltok.service.AuthService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*

@Validated
@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin/stats")
class AdminStatsController(
    private val authService: AuthService,
    private val adminStatsService: AdminStatsService
) {
    @Operation(summary = "Получить сводную админскую статистику", operationId = "getAdminStats")
    @GetMapping
    fun stats(@RequestHeader("Authorization", required = false) authorization: String?): AdminStatsDto {
        authService.requireAdmin(authorization)
        return adminStatsService.stats()
    }

    @Operation(summary = "Получить просмотры по дням", operationId = "getViewsByDay")
    @GetMapping("/views-by-day")
    fun viewsByDay(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam(defaultValue = "30") @Min(1) @Max(365) days: Int
    ): List<DailyStatDto> {
        authService.requireAdmin(authorization)
        return adminStatsService.viewsByDay(days)
    }

    @Operation(summary = "Получить пользователей по дням", operationId = "getUsersByDay")
    @GetMapping("/users-by-day")
    fun usersByDay(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam(defaultValue = "30") @Min(1) @Max(365) days: Int
    ): List<UserDailyStatDto> {
        authService.requireAdmin(authorization)
        return adminStatsService.usersByDay(days)
    }

    @Operation(summary = "Получить аналитику по категориям", operationId = "getCategoryAnalytics")
    @GetMapping("/categories")
    fun categories(@RequestHeader("Authorization", required = false) authorization: String?): List<CategoryAnalyticsDto> {
        authService.requireAdmin(authorization)
        return adminStatsService.categoryAnalytics()
    }
}
