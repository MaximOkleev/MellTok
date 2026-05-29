package com.tgfeed.controller

import com.tgfeed.dto.LoginRequest
import com.tgfeed.dto.LoginResponse
import com.tgfeed.service.AuthService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/auth")
class AuthController(
    private val authService: AuthService
) {
    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): ResponseEntity<Any> {
        val token = authService.login(request.username, request.password)
            ?: return ResponseEntity.status(401).body(mapOf("error" to "Bad username or password"))

        return ResponseEntity.ok(LoginResponse(token = token, username = request.username))
    }
}
