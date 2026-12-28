package com.melltok.controller

import com.melltok.dto.AdminUserDto
import com.melltok.dto.UpdateUserRoleRequest
import com.melltok.service.AuthService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin/users")
class AdminUserController(private val authService: AuthService) {
    @GetMapping("/audit")
    fun accountAudit(@RequestHeader("Authorization", required = false) authorization: String?) =
        authService.accountAudit(authorization)

    @Operation(summary = "Получить пользователей", operationId = "getAdminUsers")
    @GetMapping
    fun users(@RequestHeader("Authorization", required = false) authorization: String?): List<AdminUserDto> =
        authService.listUsers(authorization)

    @Operation(summary = "Обновить роль пользователя", operationId = "updateUserRole")
    @PatchMapping("/{id}/role")
    fun updateRole(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: UpdateUserRoleRequest
    ): AdminUserDto = authService.updateUserRole(authorization, id, request.role)

    @Operation(summary = "Удалить пользователя", operationId = "deleteUser")
    @DeleteMapping("/{id}")
    fun deleteUser(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): Map<String, String> {
        authService.deleteUser(authorization, id)
        return mapOf("status" to "deleted")
    }
}
