package com.tgfeed.controller

import com.tgfeed.dto.*
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.core.io.support.ResourceRegion
import org.springframework.http.*
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import java.nio.file.Files
import java.time.Duration

@Validated
@RestController
@RequestMapping("/api/videos")
class VideoController(
    private val videoService: VideoService,
    private val authService: AuthService
) {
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

    @GetMapping("/{id}/file")
    fun file(@PathVariable id: Long): ResponseEntity<FileSystemResource> {
        val file = videoService.file(id)
        val fileName = file.fileName.toString().lowercase()

        val mediaType = when {
            fileName.endsWith(".mp4") -> MediaType.parseMediaType("video/mp4")
            fileName.endsWith(".webm") -> MediaType.parseMediaType("video/webm")
            fileName.endsWith(".mov") -> MediaType.parseMediaType("video/quicktime")
            else -> MediaType.APPLICATION_OCTET_STREAM
        }

        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .contentType(mediaType)
            .body(FileSystemResource(file))
    }

    @GetMapping("/feed")
    fun feed(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.feed(limit, authService.optionalUser(authorization))

    @GetMapping("/popular")
    fun popular(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.popular(limit, authService.optionalUser(authorization))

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

    @GetMapping("/latest")
    fun latest(
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) limit: Int,
        @RequestParam(required = false) afterId: Long?,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.latest(limit, authService.optionalUser(authorization), afterId)

    @GetMapping("/favorites")
    fun favorites(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.favorites(limit, authService.requireUser(authorization))

    @GetMapping("/history")
    fun history(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.history(limit, authService.requireUser(authorization))

    @GetMapping("/continue-watching")
    fun continueWatching(
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.continueWatching(limit, authService.requireUser(authorization))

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

    @GetMapping("/category")
    fun byCategory(
        @RequestParam category: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.byCategory(category, limit, authService.optionalUser(authorization))

    @GetMapping("/tag")
    fun byTag(
        @RequestParam tag: String,
        @RequestParam(defaultValue = "50") @Min(1) @Max(50) limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> = videoService.byTag(tag, limit, authService.optionalUser(authorization))

    @PostMapping("/{id}/progress")
    fun progress(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: VideoProgressRequest
    ): VideoDto = videoService.saveProgress(id, authService.requireUser(authorization), request)

    @PostMapping("/{id}/like")
    fun like(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.like(id, authService.requireUser(authorization))

    @PostMapping("/{id}/favorite")
    fun favorite(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.favorite(id, authService.requireUser(authorization))

    @PostMapping("/{id}/not-interested")
    fun notInterested(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): Map<String, Any> =
        videoService.notInterested(id, authService.requireUser(authorization))

    @PostMapping("/{id}/report")
    fun report(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ReportVideoRequest
    ): Map<String, Any> = videoService.report(id, authService.requireUser(authorization), request.reason)

    @PostMapping("/{id}/view")
    fun view(@PathVariable id: Long, @RequestHeader("Authorization", required = false) authorization: String?): VideoDto =
        videoService.view(id, authService.requireUser(authorization))
}
