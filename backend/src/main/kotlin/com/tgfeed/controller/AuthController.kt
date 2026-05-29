package com.tgfeed.controller

import com.tgfeed.dto.LoginRequest
import com.tgfeed.dto.RegisterRequest
import com.tgfeed.service.AuthService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import com.tgfeed.dto.ChangePasswordRequest

@RestController
@RequestMapping("/api/auth")
class AuthController(
    private val authService: AuthService
) {
    @PostMapping("/register")
    fun register(@RequestBody request: RegisterRequest): ResponseEntity<Any> {
        return try {
            ResponseEntity.ok(authService.register(request.username, request.password))
        } catch (e: Exception) {
            ResponseEntity.badRequest().body(mapOf("error" to (e.message ?: "Register failed")))
        }
    }

    @PostMapping("/change-password")
    fun changePassword(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: ChangePasswordRequest
    ): ResponseEntity<Any> {
        return try {
            ResponseEntity.ok(authService.changePassword(authorization, request.oldPassword, request.newPassword))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Password change failed")))
        }
    }

    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): ResponseEntity<Any> {
        return try {
            ResponseEntity.ok(authService.login(request.username, request.password))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Login failed")))
        }
    }
}