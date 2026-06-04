package com.tgfeed.controller

import com.tgfeed.dto.AiAnalyzeVideosRequest
import com.tgfeed.dto.BulkVideoIdsRequest
import com.tgfeed.dto.BulkVideoMetaRequest
import com.tgfeed.dto.UpdateVideoMetaRequest
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/admin/videos")
class AdminVideoController(
    private val authService: AuthService,
    private val videoService: VideoService
) {
    @PatchMapping("/{id}")
    fun updateVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: UpdateVideoMetaRequest
    ): ResponseEntity<Any> {
        return try {
            val admin = authService.requireAdmin(authorization)
            ResponseEntity.ok(videoService.updateMeta(id, request, admin))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Video update failed")))
        }
    }

    @DeleteMapping("/{id}")
    fun deleteVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)
            videoService.deleteVideo(id)
            ResponseEntity.ok(mapOf("status" to "deleted"))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Video delete failed")))
        }
    }

    @PostMapping("/bulk-delete")
    fun bulkDelete(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: BulkVideoIdsRequest
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)
            val deleted = videoService.deleteVideos(request.ids)
            ResponseEntity.ok(mapOf("status" to "deleted", "deleted" to deleted))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Bulk delete failed")))
        }
    }

    @PatchMapping("/bulk-meta")
    fun bulkMeta(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: BulkVideoMetaRequest
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)
            val updated = videoService.bulkUpdateMeta(
                videoIds = request.ids,
                category = request.category,
                tagToAdd = request.tagToAdd
            )
            ResponseEntity.ok(mapOf("status" to "updated", "updated" to updated))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Bulk update failed")))
        }
    }

    @PostMapping("/ai-analyze")
    fun aiAnalyze(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: AiAnalyzeVideosRequest
    ): ResponseEntity<Any> {
        return try {
            val admin = authService.requireAdmin(authorization)
            ResponseEntity.ok(videoService.analyzeVideos(request.ids, admin))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "AI analyze failed")))
        }
    }
}
