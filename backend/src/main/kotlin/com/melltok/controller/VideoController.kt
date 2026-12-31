package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import com.melltok.service.LibraryPage
import com.melltok.service.VideoInteractionService
import com.melltok.service.VideoLibraryService
import com.melltok.service.VideoMediaService
import com.melltok.service.VideoQueryService
import com.melltok.service.VideoRecommendationService
import com.melltok.service.WatchProgressService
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
    private val videoInteraction: VideoInteractionService,
    private val videoLibrary: VideoLibraryService,
    private val videoMedia: VideoMediaService,
    private val videoQuery: VideoQueryService,
    private val videoRecommendation: VideoRecommendationService,
    private val watchProgress: WatchProgressService,
    private val authService: AuthService,
    private val responses: MediaResponseFactory
) {
    @Operation(summary = "Получить видео по ID", operationId = "getVideoById")
    @GetMapping("/{id}")
    fun byId(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoDto = videoQuery.getById(id, authService.optionalUser(authorization))

    @Operation(summary = "Получить превью видео", operationId = "getVideoPreview")
    @GetMapping("/{id}/preview")
    fun preview(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.image(videoMedia.preview(id))

    @Operation(summary = "Получить лист миниатюр видео", operationId = "getVideoThumbnailSheet")
    @GetMapping("/{id}/thumbnail-sheet")
    fun thumbnailSheet(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.image(videoMedia.thumbnailSheet(id))

    @Operation(summary = "Получить видеофайл целиком", operationId = "getVideoFile")
    @GetMapping("/{id}/file", headers = ["!Range"])
    fun file(@PathVariable id: Long): ResponseEntity<Resource> =
        responses.file(videoMedia.file(id))

    @Operation(summary = "Получить фрагмент видеофайла", operationId = "getVideoFileRange")
    @GetMapping("/{id}/file", headers = ["Range"])
    fun fileRange(
        @PathVariable id: Long,
        @RequestHeader(HttpHeaders.RANGE) rangeHeader: String
    ): ResponseEntity<Resource> = responses.fileRange(videoMedia.file(id), rangeHeader)

    @Operation(summary = "Учесть показ активного ролика", operationId = "recordImpression")
    @PostMapping("/{id}/impression")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun impression(
        @PathVariable id: Long,
        @RequestParam surface: String,
        @RequestParam(required = false) sessionId: UUID?,
        @RequestParam(required = false) eventId: UUID?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ) {
        videoInteraction.recordImpression(id, authService.optionalUser(authorization), surface, sessionId, eventId)
    }

    @Operation(summary = "Получить основную ленту видео", operationId = "getVideoFeed")
    @GetMapping("/feed")
    fun feed(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoQuery.feed(limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить популярные видео", operationId = "getPopularVideos")
    @GetMapping("/popular")
    fun popular(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoQuery.popular(limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить персональную ленту", operationId = "getPersonalFeed", tags = ["Recommendations"])
    @GetMapping("/recommended")
    fun recommended(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestParam(required = false) excludeIds: String?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoRecommendation.recommended(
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
    ): RecommendationPageDto = videoRecommendation.recommendationPage(authService.requireUser(authorization), sessionId, page)

    @Operation(summary = "Получить новые видео", operationId = "getLatestVideos")
    @GetMapping("/latest")
    fun latest(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestParam(required = false) afterId: Long?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoQuery.latest(limit, authService.optionalUser(authorization), afterId)

    @Operation(summary = "Получить страницу библиотеки", operationId = "getLibraryPage")
    @GetMapping("/library/{section}")
    fun libraryPage(
        @PathVariable section: String,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) limit: Int,
        @RequestParam(required = false) cursor: String?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): LibraryPage = videoLibrary.page(section, limit, cursor, authService.requireUser(authorization))

    @Operation(summary = "Получить избранные видео", operationId = "getFavoriteVideos", tags = ["Videos"])
    @GetMapping("/favorites")
    fun favorites(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoLibrary.favorites(limit, authService.requireUser(authorization))

    @Operation(summary = "Получить историю просмотров", operationId = "getWatchHistory", tags = ["Watch progress"])
    @GetMapping("/history")
    fun history(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoLibrary.history(limit, authService.requireUser(authorization))

    @Operation(summary = "Получить видео для продолжения просмотра", operationId = "getContinueWatchingVideos", tags = ["Watch progress"])
    @GetMapping("/continue-watching")
    fun continueWatching(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoLibrary.continueWatching(limit, authService.requireUser(authorization))

    @Operation(summary = "Найти видео", operationId = "searchVideos", tags = ["Videos"])
    @GetMapping("/search")
    fun search(
        @RequestParam(defaultValue = "") q: String,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) tag: String?,
        @RequestParam(defaultValue = "relevance") sort: String,
        @RequestParam(defaultValue = "false") strict: Boolean,
        @RequestParam(defaultValue = "false") metadataOnly: Boolean,
        @RequestParam(required = false) searchId: UUID?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) size: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoPageDto = videoQuery.search(q, category, tag, sort, page, size, authService.optionalUser(authorization), strict, metadataOnly, searchId)

    @Operation(summary = "Получить видео по категории", operationId = "getVideosByCategory")
    @GetMapping("/category")
    fun byCategory(
        @RequestParam category: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoQuery.byCategory(category, limit, authService.optionalUser(authorization))

    @Operation(summary = "Получить видео по тегу", operationId = "getVideosByTag")
    @GetMapping("/tag")
    fun byTag(
        @RequestParam tag: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoQuery.byTag(tag, limit, authService.optionalUser(authorization))

    @Operation(summary = "Сохранить прогресс просмотра", operationId = "saveWatchProgress", tags = ["Watch progress"])
    @PostMapping("/{id}/progress")
    fun progress(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: VideoProgressRequest
    ): VideoDto = watchProgress.saveProgress(id, authService.requireUser(authorization), request)

    @Operation(summary = "Поставить или убрать лайк", operationId = "likeVideo")
    @PostMapping("/{id}/like")
    fun like(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?,
             @RequestParam(required = false) active: Boolean?, @RequestParam(required = false) eventAtMs: Long?): VideoDto =
        videoInteraction.like(id, authService.requireUser(authorization), active, eventAtMs)

    @Operation(summary = "Добавить или убрать видео из избранного", operationId = "addVideoToFavorites")
    @PostMapping("/{id}/favorite")
    fun favorite(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?,
                 @RequestParam(required = false) active: Boolean?, @RequestParam(required = false) eventAtMs: Long?): VideoDto =
        videoInteraction.favorite(id, authService.requireUser(authorization), active, eventAtMs)

    @Operation(summary = "Отметить видео как неинтересное", operationId = "markVideoNotInterested")
    @PostMapping("/{id}/not-interested")
    fun notInterested(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoInteraction.notInterested(id, authService.requireUser(authorization))

    @Operation(summary = "Отменить отметку неинтересного видео", operationId = "undoVideoNotInterested")
    @DeleteMapping("/{id}/not-interested")
    fun undoNotInterested(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoInteraction.undoNotInterested(id, authService.requireUser(authorization))

    @Operation(summary = "Удалить видео из истории просмотров", operationId = "removeVideoFromHistory", tags = ["Watch progress"])
    @DeleteMapping("/{id}/history")
    fun removeFromHistory(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?,
                          @RequestParam(required = false) historyGeneration: Long?): Map<String, Any> =
        watchProgress.removeFromHistory(id, authService.requireUser(authorization), historyGeneration)

    @Operation(summary = "Пожаловаться на видео", operationId = "createReport", tags = ["Reports"])
    @PostMapping("/{id}/report")
    fun report(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ReportVideoRequest
    ): Map<String, Any> = videoInteraction.report(id, authService.requireUser(authorization), request.reason)

    @Operation(summary = "Засчитать просмотр видео", operationId = "recordVideoView", tags = ["Watch progress"])
    @PostMapping("/{id}/view")
    fun view(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        watchProgress.view(id, authService.requireUser(authorization))

}
