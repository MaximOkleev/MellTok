package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.servlet.http.HttpServletResponse
import com.melltok.config.SessionCookies
import org.springframework.web.bind.annotation.*

@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/auth")
class AuthController(private val authService: AuthService, private val sessions: SessionCookies,
                     private val accessPolicy: com.melltok.config.AccessPolicy) {
    @GetMapping("/access-mode")
    fun accessMode(): AccessModeDto = AccessModeDto(accessPolicy.closed, !accessPolicy.closed)

    @Operation(summary = "Зарегистрировать пользователя", operationId = "register")
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest, response: HttpServletResponse): AuthResponse =
        authService.register(request.username, request.password, request.invitation).also { sessions.issue(response, it) }

    @Operation(summary = "Войти в аккаунт", operationId = "login")
    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest, response: HttpServletResponse): AuthResponse =
        authService.login(request.username, request.password, request.factor).also { sessions.issue(response, it) }

    @PostMapping("/factor/setup")
    fun setupFactor(@RequestHeader("Authorization", required = false) authorization: String?,
                    @Valid @RequestBody request: FactorRequest) = authService.setupFactor(authorization, request)

    @PostMapping("/factor/confirm")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun confirmFactor(@RequestHeader("Authorization", required = false) authorization: String?,
                      @Valid @RequestBody request: FactorRequest) = authService.confirmFactor(authorization, request.factor)

    @Operation(summary = "Отключить второй фактор с подтверждением", operationId = "disableFactor")
    @PostMapping("/factor/disable")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun disableFactor(@RequestHeader("Authorization", required = false) authorization: String?,
                      @Valid @RequestBody request: FactorRequest) = authService.disableFactor(authorization, request)

    @GetMapping("/factor")
    fun factorStatus(@RequestHeader("Authorization", required = false) authorization: String?) =
        authService.factorStatus(authorization)

    @Operation(summary = "Получить свою аватарку", operationId = "getAvatar")
    @GetMapping("/avatar")
    fun getAvatar(@RequestHeader("Authorization", required = false) authorization: String?): AvatarDto =
        authService.avatar(authorization)

    @Operation(summary = "Загрузить свою аватарку", operationId = "uploadAvatar")
    @PostMapping("/avatar", consumes = [org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadAvatar(@RequestHeader("Authorization", required = false) authorization: String?,
                     @RequestPart("file") file: org.springframework.web.multipart.MultipartFile): AvatarDto {
        authService.requireUser(authorization)
        if (file.size !in 1L..com.melltok.service.AvatarImages.maxUploadBytes.toLong())
            throw com.melltok.exception.AccountInputException("AVATAR_INVALID", "Avatar exceeds size limit")
        return file.inputStream.use {
            authService.updateAvatar(authorization, it.readNBytes(com.melltok.service.AvatarImages.maxUploadBytes + 1))
        }
    }

    @Operation(summary = "Удалить свою аватарку", operationId = "removeAvatar")
    @DeleteMapping("/avatar")
    fun removeAvatar(@RequestHeader("Authorization", required = false) authorization: String?): AvatarDto =
        authService.removeAvatar(authorization)

    @Operation(summary = "Получить текущего пользователя", operationId = "getCurrentUser")
    @GetMapping("/me")
    fun me(@RequestHeader("Authorization", required = false) authorization: String?): CurrentUserDto =
        authService.currentUser(authorization)

    @Operation(summary = "Удалить свой аккаунт", operationId = "deleteOwnAccount")
    @DeleteMapping("/me")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun deleteOwnAccount(response: HttpServletResponse, @RequestHeader("Authorization", required = false) authorization: String?) {
        authService.deleteOwnAccount(authorization)
        sessions.clear(response)
    }

    @Operation(summary = "Выйти из аккаунта", operationId = "logout")
    @PostMapping("/logout")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun logout(response: HttpServletResponse, @RequestHeader("Authorization", required = false) authorization: String?) {
        authService.logout(authorization)
        sessions.clear(response)
    }

    @Operation(summary = "Активные входы на устройствах", operationId = "getSessions")
    @GetMapping("/sessions")
    fun getSessions(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<SessionDto> = authService.listSessions(authorization)

    @Operation(summary = "Завершить остальные сеансы", operationId = "revokeOtherSessions")
    @DeleteMapping("/sessions")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun revokeOtherSessions(
        @RequestHeader("Authorization", required = false) authorization: String?
    ) = authService.revokeOtherSessions(authorization)

    @Operation(summary = "Завершить другой вход", operationId = "revokeSession")
    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun revokeSession(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @PathVariable id: String
    ) = authService.revokeSession(authorization, id)

    @Operation(summary = "Сменить пароль", operationId = "changePassword")
    @PostMapping("/change-password")
    fun changePassword(
        response: HttpServletResponse,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ChangePasswordRequest
    ): AuthResponse = authService.changePassword(authorization, request.oldPassword, request.newPassword)
        .also { sessions.issue(response, it) }

    @Operation(summary = "Сохранить стартовые интересы пользователя", operationId = "saveOnboardingInterests")
    @PostMapping("/onboarding")
    fun onboarding(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: OnboardingRequest
    ): Map<String, Any> = authService.onboarding(authorization, request.interests)
}
