package com.tgfeed.controller

import com.tgfeed.dto.*
import com.tgfeed.service.AuthService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/auth")
class AuthController(private val authService: AuthService) {
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest): AuthResponse =
        authService.register(request.username, request.password)

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): AuthResponse =
        authService.login(request.username, request.password)

    @PostMapping("/change-password")
    fun changePassword(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ChangePasswordRequest
    ): AuthResponse = authService.changePassword(authorization, request.oldPassword, request.newPassword)

    @PostMapping("/onboarding")
    fun onboarding(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: OnboardingRequest
    ): Map<String, Any> = authService.onboarding(authorization, request.interests)
}
