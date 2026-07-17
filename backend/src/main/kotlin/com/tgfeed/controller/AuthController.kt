package com.tgfeed.controller

import com.tgfeed.dto.*
import com.tgfeed.service.AuthService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/auth")
class AuthController(private val authService: AuthService) {
    @Operation(summary = "Зарегистрировать пользователя", operationId = "registerUser")
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest): AuthResponse =
        authService.register(request.username, request.password)

    @Operation(summary = "Войти в аккаунт", operationId = "loginUser")
    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): AuthResponse =
        authService.login(request.username, request.password)

    @Operation(summary = "Сменить пароль", operationId = "changePassword")
    @PostMapping("/change-password")
    fun changePassword(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ChangePasswordRequest
    ): AuthResponse = authService.changePassword(authorization, request.oldPassword, request.newPassword)

    @Operation(summary = "Сохранить стартовые интересы пользователя", operationId = "saveOnboardingInterests")
    @PostMapping("/onboarding")
    fun onboarding(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: OnboardingRequest
    ): Map<String, Any> = authService.onboarding(authorization, request.interests)
}
