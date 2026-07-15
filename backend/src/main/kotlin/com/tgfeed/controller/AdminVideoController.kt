package com.tgfeed.controller

import com.tgfeed.dto.*
import com.tgfeed.service.AuthService
import com.tgfeed.service.VideoService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.MediaType
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile

@Validated
@RestController
@RequestMapping("/api/admin/videos")
class AdminVideoController(
    private val authService: AuthService,
    private val videoService: VideoService
) {
    @GetMapping
    fun videos(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) issue: String?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) size: Int
    ): VideoPageDto = videoService.adminVideos(status, issue, page, size, authService.requireAdmin(authorization))

    @PatchMapping("/{id}")
    fun updateVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: UpdateVideoMetaRequest
    ): VideoDto = videoService.updateMeta(id, request, authService.requireAdmin(authorization))

    @PatchMapping("/{id}/status")
    fun updateStatus(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: UpdateVideoStatusRequest
    ): VideoDto = videoService.updateStatus(id, request.status, authService.requireAdmin(authorization))

    @PostMapping(value = ["/upload"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestPart("file") file: MultipartFile,
        @RequestParam(required = false) caption: String?,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) tags: String?
    ): VideoDto = videoService.upload(file, caption, category, tags, authService.requireAdmin(authorization))

    @PostMapping("/{id}/reprocess")
    fun reprocess(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): Map<String, Any> = videoService.reprocess(id, authService.requireAdmin(authorization))

    @GetMapping("/{id}/report-reasons")
    fun reportReasons(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<AdminStatItemDto> {
        authService.requireAdmin(authorization)
        return videoService.reportReasonCounts(id)
    }

    @DeleteMapping("/{id}")
    fun deleteVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): Map<String, Any> {
        authService.requireAdmin(authorization)
        videoService.deleteVideo(id)
        return mapOf("status" to "deleted")
    }

    @PostMapping("/bulk-delete")
    fun bulkDelete(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: BulkVideoIdsRequest
    ): Map<String, Any> {
        authService.requireAdmin(authorization)
        return mapOf("status" to "deleted", "deleted" to videoService.deleteVideos(request.ids))
    }

    @PatchMapping("/bulk-meta")
    fun bulkMeta(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: BulkVideoMetaRequest
    ): Map<String, Any> {
        authService.requireAdmin(authorization)
        val updated = videoService.bulkUpdateMeta(
            videoIds = request.ids,
            category = request.category,
            tagToAdd = request.tagToAdd,
            tagToRemove = request.tagToRemove,
            status = request.status
        )
        return mapOf("status" to "updated", "updated" to updated)
    }

    @PostMapping("/ai-analyze")
    fun aiAnalyze(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: AiAnalyzeVideosRequest
    ): Map<String, Any> = videoService.analyzeVideos(request.ids, authService.requireAdmin(authorization))
}
