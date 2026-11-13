package com.melltok.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "Пользователь в админке")
data class AdminUserDto(
    @field:Schema(description = "Уникальный идентификатор пользователя", example = "7")
    val id: Long,
    @field:Schema(description = "Логин пользователя", example = "demo_user")
    val username: String,
    @field:Schema(description = "Роль пользователя", example = "USER", allowableValues = ["USER", "ADMIN"])
    val role: String,
    @field:Schema(description = "Дата регистрации", type = "string", format = "date-time", example = "2026-07-17T10:35:00Z")
    val createdAt: String
)

@Schema(description = "Запрос смены пароля")
data class ChangePasswordRequest(
    @field:Schema(description = "Текущий пароль", maxLength = 128)
    @field:NotBlank
    @field:Size(max = 128)
    val oldPassword: String,
    @field:Schema(description = "Новый пароль", minLength = 8, maxLength = 128)
    @field:Size(min = 8, max = 128)
    val newPassword: String
)

@Schema(description = "Запрос обновления роли пользователя")
data class UpdateUserRoleRequest(
    @field:Schema(description = "Новая роль пользователя", example = "ADMIN", allowableValues = ["USER", "ADMIN"])
    @field:NotBlank
    val role: String
)

@Schema(description = "Запрос обновления метаданных видео")
data class UpdateVideoMetaRequest(
    @field:Schema(description = "Описание видео", nullable = true, maxLength = 2000)
    @field:Size(max = 2000)
    val caption: String?,
    @field:Schema(description = "Категория видео", nullable = true, maxLength = 50, example = "Игры")
    @field:Size(max = 50)
    val category: String?,
    @field:Schema(description = "Теги видео через запятую", nullable = true, maxLength = 500, example = "minecraft, смешное")
    @field:Size(max = 500)
    val tags: String?
)

@Schema(description = "Запрос обновления статуса видео")
data class UpdateVideoStatusRequest(
    @field:Schema(description = "Новый статус видео", example = "HIDDEN", allowableValues = ["ACTIVE", "HIDDEN", "DELETED"])
    @field:NotBlank
    val status: String
)

@Schema(description = "Запрос закрытия или отклонения жалобы")
data class ResolveReportRequest(
    @field:Schema(description = "Комментарий модератора", nullable = true, maxLength = 500)
    @field:Size(max = 500)
    val resolution: String? = null
)
