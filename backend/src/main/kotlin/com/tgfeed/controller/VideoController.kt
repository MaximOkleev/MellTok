package com.tgfeed.controller

import com.tgfeed.dto.SimpleResponse
import com.tgfeed.dto.ViewRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.service.VideoService
import org.springframework.core.io.FileSystemResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/videos")
class VideoController(
    private val videoService: VideoService
) {
    @GetMapping("/feed")
    fun feed(@RequestParam(defaultValue = "20") limit: Int): List<VideoDto> = videoService.feed(limit)

    @GetMapping("/{id}/stream")
    fun stream(@PathVariable id: Long): ResponseEntity<FileSystemResource> {
        val video = videoService.getVideo(id)
        val path = videoService.getVideoPath(video)

        if (!videoService.existsOnDisk(video)) {
            return ResponseEntity.notFound().build()
        }

        val resource = FileSystemResource(path)
        return ResponseEntity.ok()
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .contentType(MediaType.parseMediaType("video/mp4"))
            .body(resource)
    }

    @PostMapping("/{id}/view")
    fun view(
        @PathVariable id: Long,
        @RequestBody(required = false) request: ViewRequest?
    ): SimpleResponse {
        videoService.markViewed(id, request?.userKey)
        return SimpleResponse(ok = true, message = "view saved")
    }

    @PostMapping("/{id}/like")
    fun like(@PathVariable id: Long): SimpleResponse {
        videoService.like(id)
        return SimpleResponse(ok = true, message = "like saved")
    }
}
