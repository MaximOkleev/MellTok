package com.tgfeed.controller

import com.tgfeed.dto.VideoDto
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import org.springframework.core.io.FileSystemResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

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