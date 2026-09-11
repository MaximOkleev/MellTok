package com.tgfeed.controller

import com.tgfeed.dto.*
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import io.micrometer.core.instrument.MeterRegistry
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.InputStreamResource
import org.springframework.core.io.Resource
import org.springframework.http.*
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.time.Duration

@Validated
@Tag(name = "Videos")
@RestController
@RequestMapping("/api/videos")
class VideoController(
    private val videoService: VideoService,
    private val authService: AuthService,
    private val registry: MeterRegistry
) {
    @Operation(summary = "Получить видео по ID", operationId = "getVideoById")
    @GetMapping("/{id}")
    fun byId(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoDto = videoService.getById(id, authService.optionalUser(authorization))

    @Operation(summary = "Получить превью видео", operationId = "getVideoPreview")
    @GetMapping("/{id}/preview")
    fun preview(@PathVariable id: Long): ResponseEntity<Resource> {
        val path = videoService.preview(id)
        val resource = FileSystemResource(path)
        val etag = "\"${Files.size(path)}-${Files.getLastModifiedTime(path).toMillis()}\""
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .eTag(etag)
            .lastModified(Files.getLastModifiedTime(path).toMillis())
            .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic().immutable())
            .contentType(MediaType.IMAGE_JPEG)
            .contentLength(resource.contentLength())
            .body(resource)
    }

    @Operation(summary = "Получить лист миниатюр видео", operationId = "getVideoThumbnailSheet")
    @GetMapping("/{id}/thumbnail-sheet")
    fun thumbnailSheet(@PathVariable id: Long): ResponseEntity<Resource> {
        val path = videoService.thumbnailSheet(id)
        val resource = FileSystemResource(path)
        val etag = "\"${Files.size(path)}-${Files.getLastModifiedTime(path).toMillis()}\""
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .eTag(etag)
            .lastModified(Files.getLastModifiedTime(path).toMillis())
            .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic().immutable())
            .contentType(MediaType.IMAGE_JPEG)
            .contentLength(resource.contentLength())
            .body(resource)
    }

    @Operation(summary = "Получить видеофайл целиком", operationId = "getVideoFile")
    @GetMapping("/{id}/file", headers = ["!Range"])
    fun file(@PathVariable id: Long): ResponseEntity<Resource> {
        val file = videoService.file(id)
        val resource = FileSystemResource(file)
        val bytes = resource.contentLength()
        recordVideoStream(bytes, ranged = false)
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .contentType(videoMediaType(file.fileName.toString()))
            .contentLength(bytes)
            .body(resource)
    }

    @Operation(summary = "Получить фрагмент видеофайла", operationId = "getVideoFileRange")
    @GetMapping("/{id}/file", headers = ["Range"])
    fun fileRange(
        @PathVariable id: Long,
        @RequestHeader(HttpHeaders.RANGE) rangeHeader: String
    ): ResponseEntity<Resource> {
        val file = videoService.file(id)
        val contentLength = Files.size(file)
        val mediaType = videoMediaType(file.fileName.toString())

        val range = try {
            HttpRange.parseRanges(rangeHeader).firstOrNull()
        } catch (_: IllegalArgumentException) {
            null
        } ?: return rangeNotSatisfiable(contentLength, mediaType)

        val start = try {
            range.getRangeStart(contentLength)
        } catch (_: IllegalArgumentException) {
            return rangeNotSatisfiable(contentLength, mediaType)
        }
        val end = try {
            range.getRangeEnd(contentLength)
        } catch (_: IllegalArgumentException) {
            return rangeNotSatisfiable(contentLength, mediaType)
        }
        if (start >= contentLength || end < start) return rangeNotSatisfiable(contentLength, mediaType)

        val count = end - start + 1
        recordVideoStream(count, ranged = true)
        val input = Files.newInputStream(file)
        input.skipNBytes(start)
        val resource = InputStreamResource(LimitedInputStream(input, count))

        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .header(HttpHeaders.CONTENT_RANGE, "bytes $start-$end/$contentLength")
            .contentType(mediaType)
            .contentLength(count)
            .body(resource)
    }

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

    private fun videoMediaType(fileName: String): MediaType {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".mp4") -> MediaType.parseMediaType("video/mp4")
            lower.endsWith(".webm") -> MediaType.parseMediaType("video/webm")
            lower.endsWith(".mov") -> MediaType.parseMediaType("video/quicktime")
            else -> MediaType.APPLICATION_OCTET_STREAM
        }
    }

    private fun rangeNotSatisfiable(contentLength: Long, mediaType: MediaType): ResponseEntity<Resource> =
        ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .header(HttpHeaders.CONTENT_RANGE, "bytes */$contentLength")
            .contentType(mediaType)
            .build()

    private fun recordVideoStream(bytes: Long, ranged: Boolean) {
        val range = if (ranged) "true" else "false"
        registry.counter("video_stream_requests", "range", range).increment()
        registry.counter("video_stream_bytes", "range", range).increment(bytes.coerceAtLeast(0).toDouble())
    }

    private class LimitedInputStream(source: InputStream, private var remaining: Long) : FilterInputStream(source) {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val value = super.read()
            if (value != -1) remaining--
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            val read = super.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (read > 0) remaining -= read.toLong()
            return read
        }
    }
}
