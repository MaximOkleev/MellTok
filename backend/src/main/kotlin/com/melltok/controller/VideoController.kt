package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import com.melltok.service.VideoService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.core.io.Resource
import org.springframework.http.*
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import java.util.UUID

@Validated
@Tag(name = "Videos")
@RestController
@RequestMapping("/api/videos")
class VideoController(
    private val videoService: VideoService,
    private val authService: AuthService,
    private val responses: MediaResponseFactory
) {
    @Operation(summary = "Получить видео по ID", operationId = "getVideoById")
    @GetMapping("/{id}")
    fun byId(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoDto = videoService.getById(id, authService.optionalUser(authorization))

    @Operation(summary = "Получить превью видео", operationId = "getVideoPreview")
    @GetMapping("/{id}/preview")
    fun preview(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.image(videoService.preview(id))

    @Operation(summary = "Получить лист миниатюр видео", operationId = "getVideoThumbnailSheet")
    @GetMapping("/{id}/thumbnail-sheet")
    fun thumbnailSheet(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.image(videoService.thumbnailSheet(id))

    @Operation(summary = "Получить видеофайл целиком", operationId = "getVideoFile")
    @GetMapping("/{id}/file", headers = ["!Range"])
    fun file(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.file(videoService.file(id))

    @Operation(summary = "Получить фрагмент видеофайла", operationId = "getVideoFileRange")
    @GetMapping("/{id}/file", headers = ["Range"])
    fun fileRange(
        @PathVariable id: Long,
        @RequestHeader(HttpHeaders.RANGE) rangeHeader: String
    ): ResponseEntity<Resource> = responses.fileRange(videoService.file(id), rangeHeader)

    @Operation(summary = "Учесть показ активного ролика", operationId = "recordImpression")
    @PostMapping("/{id}/impression")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun impression(
        @PathVariable id: Long,
        @RequestParam surface: String,
        @RequestHeader("Authorization", required = false) authorization: String?
    ) = videoService.recordImpression(id, authService.optionalUser(authorization), surface)

    @Operation(summary = "Получить основную ленту видео", operationId = "getVideoFeed")
    @GetMapping("/feed")
    fun feed(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.feed(limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить популярные видео", operationId = "getPopularVideos")
    @GetMapping("/popular")
    fun popular(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.popular(limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить персональную ленту", operationId = "getPersonalFeed", tags = ["Recommendations"])
    @GetMapping("/recommended")
    fun recommended(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestParam(required = false) excludeIds: String?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.recommended(
        limit,
        authService.requireUser(authorization),
        excludeIds.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.take(100).toSet()
    )

    @Operation(summary = "Получить следующую порцию рекомендаций", operationId = "getRecommendationPage", tags = ["Recommendations"])
    @PostMapping("/recommended/page")
    fun recommendationPage(
        @RequestParam(required = false) sessionId: UUID?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): RecommendationPageDto = videoService.recommendationPage(authService.requireUser(authorization), sessionId, page)

    @Operation(summary = "Получить новые видео", operationId = "getLatestVideos")
    @GetMapping("/latest")
    fun latest(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestParam(required = false) afterId: Long?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.latest(limit, authService.optionalUser(authorization), afterId)

    @Operation(summary = "Получить избранные видео", operationId = "getFavoriteVideos", tags = ["Videos"])
    @GetMapping("/favorites")
    fun favorites(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.favorites(limit, authService.requireUser(authorization))

    @Operation(summary = "Получить историю просмотров", operationId = "getWatchHistory", tags = ["Watch progress"])
    @GetMapping("/history")
    fun history(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.history(limit, authService.requireUser(authorization))

    @Operation(summary = "Получить видео для продолжения просмотра", operationId = "getContinueWatchingVideos", tags = ["Watch progress"])
    @GetMapping("/continue-watching")
    fun continueWatching(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.continueWatching(limit, authService.requireUser(authorization))

    @Operation(summary = "Найти видео", operationId = "searchVideos", tags = ["Videos"])
    @GetMapping("/search")
    fun search(
        @RequestParam(defaultValue = "") q: String,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) tag: String?,
        @RequestParam(defaultValue = "relevance") sort: String,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) size: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoPageDto = videoService.search(q, category, tag, sort, page, size, authService.optionalUser(authorization))

    @Operation(summary = "Получить видео по категории", operationId = "getVideosByCategory")
    @GetMapping("/category")
    fun byCategory(
        @RequestParam category: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.byCategory(category, limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить видео по тегу", operationId = "getVideosByTag")
    @GetMapping("/tag")
    fun byTag(
        @RequestParam tag: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.byTag(tag, limit, authService.optionalUser(authorization))

    @Operation(summary = "Сохранить прогресс просмотра", operationId = "saveWatchProgress", tags = ["Watch progress"])
    @PostMapping("/{id}/progress")
    fun progress(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: VideoProgressRequest
    ): VideoDto = videoService.saveProgress(id, authService.requireUser(authorization), request)

    @Operation(summary = "Поставить или убрать лайк", operationId = "likeVideo")
    @PostMapping("/{id}/like")
    fun like(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.like(id, authService.requireUser(authorization))

    @Operation(summary = "Добавить или убрать видео из избранного", operationId = "addVideoToFavorites")
    @PostMapping("/{id}/favorite")
    fun favorite(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.favorite(id, authService.requireUser(authorization))

    @Operation(summary = "Отметить видео как неинтересное", operationId = "markVideoNotInterested")
    @PostMapping("/{id}/not-interested")
    fun notInterested(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoService.notInterested(id, authService.requireUser(authorization))

    @Operation(summary = "Отменить отметку неинтересного видео", operationId = "undoVideoNotInterested")
    @DeleteMapping("/{id}/not-interested")
    fun undoNotInterested(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoService.undoNotInterested(id, authService.requireUser(authorization))

    @Operation(summary = "Удалить видео из истории просмотров", operationId = "removeVideoFromHistory", tags = ["Watch progress"])
    @DeleteMapping("/{id}/history")
    fun removeFromHistory(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoService.removeFromHistory(id, authService.requireUser(authorization))

    @Operation(summary = "Пожаловаться на видео", operationId = "createReport", tags = ["Reports"])
    @PostMapping("/{id}/report")
    fun report(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ReportVideoRequest
    ): Map<String, Any> = videoService.report(id, authService.requireUser(authorization), request.reason)

    @Operation(summary = "Засчитать просмотр видео", operationId = "recordVideoView", tags = ["Watch progress"])
    @PostMapping("/{id}/view")
    fun view(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.view(id, authService.requireUser(authorization))

}
