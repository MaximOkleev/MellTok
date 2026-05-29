package com.tgfeed.controller

import com.tgfeed.dto.UpdateUserRoleRequest
import com.tgfeed.service.AuthService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/admin/users")
class AdminUserController(
    private val authService: AuthService
) {
    @GetMapping
    fun users(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            ResponseEntity.ok(authService.listUsers(authorization))
        } catch (e: Exception) {
            ResponseEntity.status(403).body(mapOf("error" to (e.message ?: "Users load failed")))
        }
    }

    @PatchMapping("/{id}/role")
    fun updateRole(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: UpdateUserRoleRequest
    ): ResponseEntity<Any> {
        return try {
            ResponseEntity.ok(authService.updateUserRole(authorization, id, request.role))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Role update failed")))
        }
    }

    @DeleteMapping("/{id}")
    fun deleteUser(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.deleteUser(authorization, id)
            ResponseEntity.ok(mapOf("status" to "deleted"))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "User delete failed")))
        }
    }
}