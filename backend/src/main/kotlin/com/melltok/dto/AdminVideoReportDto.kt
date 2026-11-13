package com.melltok.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Жалоба на видео в админке")
data class AdminVideoReportDto(
    @field:Schema(description = "Уникальный идентификатор жалобы", example = "11")
    val id: Long,
    @field:Schema(description = "Идентификатор видео", example = "125")
    val videoId: Long,
    @field:Schema(description = "Идентификатор пользователя, создавшего жалобу", example = "7")
    val userId: Long,
    @field:Schema(description = "Причина жалобы", example = "Спам")
    val reason: String,
    @field:Schema(description = "Статус жалобы", example = "OPEN", allowableValues = ["OPEN", "CLOSED", "REJECTED"])
    val status: String,
    @field:Schema(description = "Дата создания жалобы", type = "string", format = "date-time", example = "2026-07-17T10:35:00Z")
    val createdAt: String,
    @field:Schema(description = "Описание видео", nullable = true)
    val videoCaption: String?,
    @field:Schema(description = "URL превью видео", nullable = true)
    val videoPreviewUrl: String?,
    @field:Schema(description = "Статус видео", nullable = true)
    val videoStatus: String?,
    @field:Schema(description = "Категория видео", nullable = true)
    val videoCategory: String?,
    @field:Schema(description = "Теги видео", nullable = true)
    val videoTags: String?,
    @field:Schema(description = "Комментарий модератора", nullable = true)
    val resolution: String?,
    @field:Schema(description = "Дата закрытия жалобы", nullable = true, type = "string", format = "date-time")
    val resolvedAt: String?,
    @field:Schema(description = "Количество жалоб по причинам для этого видео")
    val reasonCounts: Map<String, Long>
)
