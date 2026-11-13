package com.melltok.controller

import com.melltok.dto.SystemDiagnosticsDto
import com.melltok.service.AuthService
import com.melltok.service.SystemDiagnosticsService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin/system")
class SystemController(
    private val authService: AuthService,
    private val diagnosticsService: SystemDiagnosticsService
) {
    @Operation(summary = "Получить диагностику системы", operationId = "getSystemDiagnostics")
    @GetMapping
    fun diagnostics(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): SystemDiagnosticsDto {
        authService.requireAdmin(authorization)
        return diagnosticsService.diagnostics()
    }
}
