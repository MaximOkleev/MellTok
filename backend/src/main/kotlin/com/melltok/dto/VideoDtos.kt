package com.melltok.dto

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin

@Schema(description = "Данные видео для ленты, поиска, избранного и админки")
data class VideoDto(
    @field:Schema(description = "Уникальный идентификатор видео", example = "125")
    val id: Long,
    @field:Schema(description = "URL потока видео", example = "/api/videos/125/file")
    val url: String,
    @field:Schema(description = "URL JPEG-превью видео", nullable = true, example = "/api/videos/125/preview")
    val previewUrl: String?,
    @field:Schema(description = "URL листа миниатюр для перемотки", nullable = true, example = "/api/videos/125/thumbnail-sheet")
    val thumbnailSheetUrl: String?,
    @field:Schema(description = "Количество колонок в листе миниатюр", example = "10")
    val thumbnailSheetColumns: Int = 10,
    @field:Schema(description = "ID исходного сообщения Telegram", nullable = true, example = "8912")
    val telegramMessageId: Long?,
    @field:Schema(description = "Ссылка на исходное сообщение", nullable = true)
    val sourceMessageUrl: String?,
    @field:Schema(description = "Описание или подпись видео", nullable = true, maxLength = 2000, example = "Кот пытается поймать мыльные пузыри")
    val caption: String?,
    @field:Schema(description = "Количество засчитанных просмотров", example = "42")
    val views: Long,
    @field:Schema(description = "Количество лайков", example = "7")
    val likes: Long,
    @field:Schema(description = "Количество добавлений в избранное", example = "3")
    val favoritesCount: Long = 0,
    @field:Schema(description = "Количество жалоб", example = "0")
    val reportsCount: Long = 0,
    @field:Schema(description = "Сводный рейтинг популярности", example = "58")
    val rating: Long = 0,
    @field:Schema(description = "Оценка качества видео, нормализованная по показам и поведению", example = "0.82")
    val qualityScore: Double = 0.0,
    @field:Schema(description = "Поставил ли текущий пользователь лайк", example = "false")
    val likedByMe: Boolean = false,
    @field:Schema(description = "Смотрел ли текущий пользователь видео", example = "true")
    val viewedByMe: Boolean = false,
    @field:Schema(description = "Добавлено ли видео в избранное текущим пользователем", example = "false")
    val favoriteByMe: Boolean = false,
    @field:Schema(description = "Последняя сохранённая позиция просмотра в секундах", nullable = true, example = "12")
    val progressSec: Int? = null,
    val historyGeneration: Long = 0,
    val progressEventAtMs: Long? = null,
    @field:Schema(description = "Последний сохранённый прогресс в процентах", nullable = true, example = "40")
    val progressPercent: Int? = null,
    @field:Schema(description = "Максимальная достигнутая позиция просмотра в секундах", nullable = true, example = "18")
    val maxProgressSec: Int? = null,
    @field:Schema(description = "Фактически проигранное время без перемоток и буферизации", nullable = true, example = "14")
    val watchedSec: Double? = null,
    val completed: Boolean = false,
    @field:Schema(description = "Длительность видео в секундах", nullable = true, example = "31")
    val durationSec: Int?,
    @field:Schema(description = "Категория видео", nullable = true, maxLength = 50, example = "Животные")
    val category: String?,
    @field:Schema(description = "Теги видео через запятую", nullable = true, maxLength = 500, example = "кот, пузыри, смешное")
    val tags: String?,
    @field:Schema(description = "Публичный статус видео", example = "ACTIVE", allowableValues = ["ACTIVE", "HIDDEN", "DELETED"])
    val status: String,
    @field:Schema(description = "Статус обработки видео", example = "READY", allowableValues = ["PENDING", "PROCESSING", "READY", "FAILED"])
    val processingStatus: String,
    @field:Schema(description = "Уверенность AI-анализа от 0 до 1", nullable = true, example = "0.91")
    val aiConfidence: Double?,
    @field:Schema(nullable = true, allowableValues = ["PENDING", "RUNNING", "READY", "UNKNOWN", "FAILED"])
    val aiStatus: String? = null,
    @field:Schema(nullable = true, maxLength = 64)
    val aiError: String? = null,
    @field:Schema(description = "Источник категории", example = "AI", allowableValues = ["IMPORT", "AI", "MANUAL"])
    val categorySource: String,
    @field:Schema(description = "Источник тегов", example = "AI", allowableValues = ["IMPORT", "AI", "MANUAL"])
    val tagsSource: String,
    @field:Schema(description = "Дата создания записи", type = "string", format = "date-time", example = "2026-07-17T10:35:00Z")
    val createdAt: Instant,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Начало найденного эпизода в секундах", nullable = true, minimum = "0", example = "7.5")
    val matchTimeSec: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Источник совпадения в эпизоде", nullable = true, allowableValues = ["frame", "speech", "both"])
    val matchSource: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Почему видео попало в рекомендации", nullable = true, example = "Вы выбрали эту тему")
    val recommendationReason: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val uploadReview: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val uploadApprovedAt: Instant? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val similarVideoId: Long? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val uploadWidth: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val uploadHeight: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val sourceAuthor: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val publicationRights: String? = null
)

data class ApproveUploadRequest(
    val reviewed: Boolean = false,
    val acceptWarnings: Boolean = false,
    val publicationAuthorized: Boolean = false,
    @field:Size(max = 255) val sourceAuthor: String? = null
)

data class ImportVideoRequest(
    val telegramMessageId: Long?,
    @field:NotBlank
    @field:Size(max = 255)
    val storedFileName: String,
    @field:Size(max = 255)
    val originalFileName: String? = null,
    @field:Size(max = 255)
    val sourceChatId: String? = null,
    @field:Size(max = 1000)
    val sourceMessageUrl: String? = null,
    @field:Size(max = 255) val sourceAuthor: String? = null,
    @field:Min(0)
    val sizeBytes: Long? = null,
    @field:Min(1)
    @field:Max(86400)
    val durationSec: Int? = null,
    @field:Size(max = 2000)
    val caption: String? = null,
    @field:Size(max = 255)
    val previewFileName: String? = null,
    @field:Size(max = 255)
    val thumbnailSheetFileName: String? = null,
    @field:Size(max = 50)
    val category: String? = null,
    @field:Size(max = 500)
    val tags: String? = null,
    @field:Size(min = 64, max = 64)
    val fileHash: String? = null,
    @field:DecimalMin("0.0")
    @field:DecimalMax("1.0")
    val aiConfidence: Double? = null,
    @field:Pattern(regexp = "READY|UNKNOWN|FAILED")
    val aiStatus: String? = null,
    @field:Size(max = 64)
    val aiError: String? = null
)

data class ImportVideoResponse(
    val saved: Boolean,
    val video: VideoDto,
    val duplicateOfFile: String? = null
)

data class ViewRequest(
    val userKey: String? = null
)

@Schema(description = "Запрос сохранения прогресса просмотра")
data class VideoProgressRequest(
    @field:Schema(description = "Текущая позиция просмотра в секундах", minimum = "0", maximum = "86400", example = "17")
    @field:Min(0)
    @field:Max(86400)
    val positionSec: Int,
    @field:Schema(description = "Длительность видео в секундах", nullable = true, minimum = "1", maximum = "86400", example = "42")
    @field:Min(1)
    @field:Max(86400)
    val durationSec: Int? = null,
    @field:Schema(description = "Монотонное фактически проигранное время без перемоток", nullable = true, minimum = "0", maximum = "86400", example = "14")
    @field:DecimalMin("0.0")
    @field:DecimalMax("86400.0")
    val watchedSec: Double? = null,
    val impressionId: java.util.UUID? = null,
    val impressionSurface: String? = null,
    val impressionSession: java.util.UUID? = null,
    val offlineResume: Boolean = false,
    @field:Min(0) val historyGeneration: Long? = null,
    @field:Min(1) val eventAtMs: Long? = null
)

@Schema(description = "Запрос создания жалобы на видео")
data class ReportVideoRequest(
    @field:Schema(description = "Причина жалобы", maxLength = 200, example = "Спам")
    @field:NotBlank
    @field:Size(max = 200)
    val reason: String
)

data class SimpleResponse(
    val ok: Boolean,
    val message: String
)

data class BulkVideoIdsRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>
)

data class BulkVideoMetaRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>,
    @field:Size(max = 50)
    val category: String? = null,
    @field:Size(max = 30)
    val tagToAdd: String? = null,
    @field:Size(max = 30)
    val tagToRemove: String? = null,
    val status: String? = null
)

data class AiAnalyzeVideosRequest(
    @field:Size(min = 1, max = 100)
    val ids: List<Long>
)

data class VideoAiJobDto(
    val id: String,
    val status: String,
    val videoIds: List<Long>,
    val reprocess: Boolean,
    val attempts: Int,
    val updated: Int,
    val error: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val completedAt: Instant?,
    val videos: List<VideoDto> = emptyList()
)

@Schema(description = "Единый постраничный ответ")
data class PageResponse<T>(
    @field:Schema(description = "Элементы текущей страницы")
    val content: List<T>,
    @field:Schema(description = "Номер страницы, начиная с 0", example = "0")
    val page: Int,
    @field:Schema(description = "Размер страницы", example = "20")
    val size: Int,
    @field:Schema(description = "Общее количество элементов", example = "125")
    val totalElements: Long,
    @field:Schema(description = "Общее количество страниц", example = "7")
    val totalPages: Int,
    @field:Schema(description = "Это первая страница", example = "true")
    val first: Boolean,
    @field:Schema(description = "Это последняя страница", example = "false")
    val last: Boolean
)

enum class SearchCoverage { METADATA, EXTENDED, PARTIAL, UNAVAILABLE }

@Schema(description = "Постраничный ответ со списком видео. Поля items/total/hasMore оставлены для совместимости, content/totalElements/totalPages/first/last являются единым форматом пагинации.")
data class VideoPageDto(
    @field:Schema(description = "Видео текущей страницы, устаревшее имя поля для совместимости")
    val items: List<VideoDto>,
    @field:Schema(description = "Номер страницы, начиная с 0", example = "0")
    val page: Int,
    @field:Schema(description = "Размер страницы", example = "20")
    val size: Int,
    @field:Schema(description = "Общее количество видео, устаревшее имя поля для совместимости", example = "125")
    val total: Long,
    @field:Schema(description = "Есть ли следующая страница, устаревшее имя поля для совместимости", example = "true")
    val hasMore: Boolean,
    @field:Schema(description = "Видео текущей страницы")
    val content: List<VideoDto> = items,
    @field:Schema(description = "Общее количество видео", example = "125")
    val totalElements: Long = total,
    @field:Schema(description = "Общее количество страниц", example = "7")
    val totalPages: Int = if (size <= 0) 0 else ((total + size - 1) / size).toInt(),
    @field:Schema(description = "Это первая страница", example = "true")
    val first: Boolean = page <= 0,
    @field:Schema(description = "Это последняя страница", example = "false")
    val last: Boolean = !hasMore,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val searchCoverage: SearchCoverage? = null
)

data class ImportRunReportRequest(
    @field:NotBlank val mode: String,
    @field:Min(0) val downloaded: Int = 0,
    @field:Min(0) val registered: Int = 0,
    @field:Min(0) val skipped: Int = 0,
    @field:Min(0) val errors: Int = 0,
    @field:Min(0) val previewed: Int = 0
)
