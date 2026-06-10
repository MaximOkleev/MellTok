package com.tgfeed.controller

import com.tgfeed.dto.ReportVideoRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.dto.VideoProgressRequest
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import org.springframework.core.io.FileSystemResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/videos")
class VideoController(
    private val videoService: VideoService,
    private val authService: AuthService
) {
    @GetMapping("/{id}/preview")
    fun preview(@PathVariable id: Long): ResponseEntity<FileSystemResource> {
        val file = videoService.preview(id)

        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .contentType(MediaType.IMAGE_JPEG)
            .body(FileSystemResource(file))
    }

    @GetMapping("/feed")
    fun feed(
        @RequestParam(defaultValue = "8") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.feed(limit, user)
    }

    @GetMapping("/popular")
    fun popular(
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.popular(limit, user)
    }

    @GetMapping("/recommended")
    fun recommended(
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.requireUser(authorization)
        return videoService.recommended(limit, user)
    }

    @GetMapping("/favorites")
    fun favorites(
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.requireUser(authorization)
        return videoService.favorites(limit, user)
    }

    @GetMapping("/history")
    fun history(
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.requireUser(authorization)
        return videoService.history(limit, user)
    }

    @GetMapping("/continue-watching")
    fun continueWatching(
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.requireUser(authorization)
        return videoService.continueWatching(limit, user)
    }

    @PostMapping("/{id}/progress")
    fun progress(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: VideoProgressRequest
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.saveProgress(id, user, request))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Progress save failed")))
        }
    }

    @PostMapping("/{id}/like")
    fun like(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.like(id, user))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Like failed")))
        }
    }

    @PostMapping("/{id}/favorite")
    fun favorite(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.favorite(id, user))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Favorite failed")))
        }
    }

    @PostMapping("/{id}/not-interested")
    fun notInterested(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.notInterested(id, user))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Not interested failed")))
        }
    }

    @PostMapping("/{id}/report")
    fun report(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: ReportVideoRequest
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.report(id, user, request.reason))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Report failed")))
        }
    }

    @PostMapping("/{id}/view")
    fun view(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            val user = authService.requireUser(authorization)
            ResponseEntity.ok(videoService.view(id, user))
        } catch (e: Exception) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "View failed")))
        }
    }

    @GetMapping("/search")
    fun search(
        @RequestParam q: String,
        @RequestParam(defaultValue = "8") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.search(q, limit, user)
    }

    @GetMapping("/latest")
    fun latest(
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.latest(limit, user)
    }

    @GetMapping("/category")
    fun byCategory(
        @RequestParam category: String,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.byCategory(category, limit, user)
    }

    @GetMapping("/tag")
    fun byTag(
        @RequestParam tag: String,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoDto> {
        val user = authService.optionalUser(authorization)
        return videoService.byTag(tag, limit, user)
    }

    @GetMapping("/{id}/file")
    fun file(@PathVariable id: Long): ResponseEntity<FileSystemResource> {
        val file = videoService.file(id)

        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(FileSystemResource(file))
    }
}
