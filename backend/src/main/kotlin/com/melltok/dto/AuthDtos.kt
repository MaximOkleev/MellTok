package com.melltok.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

@Schema(description = "Данные для регистрации пользователя")
data class RegisterRequest(
    @field:Schema(description = "Логин пользователя", minLength = 3, maxLength = 50, example = "demo_user")
    @field:NotBlank
    @field:Size(min = 3, max = 50)
    @field:Pattern(regexp = "^[\\p{L}\\p{N}_.-]+$", message = "must contain only letters, numbers, dot, dash or underscore")
    val username: String,

    @field:Schema(description = "Пароль пользователя", minLength = 8, maxLength = 128, example = "strong-password")
    @field:NotBlank
    @field:Size(min = 8, max = 128)
    val password: String,
    @field:Size(max = 64) val invitation: String? = null
) {
    override fun toString() = "RegisterRequest(redacted)"
}

@Schema(description = "Данные для входа пользователя")
data class LoginRequest(
    @field:Schema(description = "Логин пользователя", maxLength = 50, example = "demo_user")
    @field:NotBlank
    @field:Size(max = 50)
    val username: String,

    @field:Schema(description = "Пароль пользователя", maxLength = 128, example = "strong-password")
    @field:NotBlank
    @field:Size(max = 128)
    val password: String,
    @field:Size(max = 64) val factor: String? = null
) {
    override fun toString() = "LoginRequest(redacted)"
}

class FactorRequest(@field:Size(max = 128) val password: String = "",
                    @field:Size(max = 64) val factor: String = "")
class FactorSetup(val secret: String, val codes: List<String>)
data class AvatarDto(val avatar: String?) {
    override fun toString() = "AvatarDto(redacted)"
}

@Schema(description = "Ответ успешной авторизации")
data class AuthResponse(
    @get:com.fasterxml.jackson.annotation.JsonIgnore
    @field:Schema(hidden = true)
    val token: String,
    val id: Long,
    @field:Schema(description = "Логин пользователя", example = "demo_user")
    val username: String,
    @field:Schema(description = "Роль пользователя", example = "USER", allowableValues = ["USER", "ADMIN"])
    val role: String,
    @field:Schema(description = "Unix timestamp истечения токена", example = "1784300000")
    val expiresAt: Long
) {
    override fun toString() = "AuthResponse(id=$id, role=$role, expiresAt=$expiresAt)"
}

@Schema(description = "Активный вход пользователя")
data class SessionDto(
    val id: String,
    val current: Boolean,
    val device: String,
    @field:Schema(format = "date-time")
    val createdAt: String,
    @field:Schema(format = "date-time")
    val expiresAt: String
)

@Schema(description = "Текущий пользователь")
data class CurrentUserDto(
    val expiresAt: Long,
    @field:Schema(description = "Уникальный идентификатор пользователя", example = "7")
    val id: Long,
    @field:Schema(description = "Логин пользователя", example = "demo_user")
    val username: String,
    @field:Schema(description = "Роль пользователя", example = "USER", allowableValues = ["USER", "ADMIN"])
    val role: String,
    @field:Schema(description = "Дата регистрации", type = "string", format = "date-time", example = "2026-07-17T10:35:00Z")
    val createdAt: String
)

@Schema(description = "Стартовые интересы пользователя после регистрации")
data class OnboardingRequest(
    @field:Schema(description = "Список выбранных интересов", minLength = 3, maxLength = 12, example = "[\"Игры\", \"Музыка\", \"Спорт\"]")
    @field:Size(min = 3, max = 12)
    val interests: List<
        @NotBlank
        @Size(max = 50)
        String
    > = emptyList()
)
