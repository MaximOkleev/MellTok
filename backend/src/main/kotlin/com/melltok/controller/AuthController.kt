package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/auth")
class AuthController(private val authService: AuthService) {
    @Operation(summary = "Зарегистрировать пользователя", operationId = "register")
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest): AuthResponse =
        authService.register(request.username, request.password)

    @Operation(summary = "Войти в аккаунт", operationId = "login")
    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): AuthResponse =
        authService.login(request.username, request.password)

    @Operation(summary = "Получить текущего пользователя", operationId = "getCurrentUser")
    @GetMapping("/me")
    fun me(@RequestHeader("Authorization", required = false) authorization: String?): CurrentUserDto =
        authService.currentUser(authorization)

    @Operation(summary = "Удалить свой аккаунт", operationId = "deleteOwnAccount")
    @DeleteMapping("/me")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun deleteOwnAccount(@RequestHeader("Authorization", required = false) authorization: String?) {
        authService.deleteOwnAccount(authorization)
    }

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
