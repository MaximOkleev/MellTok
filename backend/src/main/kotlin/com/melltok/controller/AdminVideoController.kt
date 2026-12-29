package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import com.melltok.service.AdminMediaGrantService
import com.melltok.service.VideoManagementService
import com.melltok.service.VideoMediaService
import com.melltok.service.VideoAiJobService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.HttpStatus
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile

@Validated
@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin/videos")
class AdminVideoController(
    private val authService: AuthService,
    private val videoManagement: VideoManagementService,
    private val videoMedia: VideoMediaService,
    private val mediaGrants: AdminMediaGrantService,
    private val aiJobs: VideoAiJobService
) {
    @Operation(summary = "Получить список видео для администрирования", operationId = "getAdminVideos")
    @GetMapping
    fun videos(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) issue: String?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "50") @Min(1) @Max(100) size: Int
    ): VideoPageDto = videoManagement.adminVideos(status, issue, page, size, authService.requireAdmin(authorization))

    @Operation(summary = "Получить краткоживущий доступ к медиа для модерации", operationId = "grantAdminVideoMediaAccess")
    @PostMapping("/{id}/media-access")
    fun mediaAccess(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoDto {
        val session = authService.requireAdminSession(authorization)
        val video = videoMedia.getAdminVideoById(id, session.user)
        val grant = mediaGrants.issue(id, session.id)
        val base = "/api/admin/media/$id"
        return video.copy(
            url = "$base/file?grant=$grant",
            previewUrl = video.previewUrl?.let { "$base/preview?grant=$grant" },
            thumbnailSheetUrl = video.thumbnailSheetUrl?.let { "$base/thumbnail-sheet?grant=$grant" }
        )
    }

    @Operation(summary = "Обновить метаданные видео", operationId = "updateVideoMetadata")
    @PatchMapping("/{id}")
    fun updateVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: UpdateVideoMetaRequest
    ): VideoDto = videoManagement.updateMeta(id, request, authService.requireAdmin(authorization))

    @Operation(summary = "Обновить статус видео", operationId = "updateVideoStatus")
    @PatchMapping("/{id}/status")
    fun updateStatus(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: UpdateVideoStatusRequest
    ): VideoDto = videoManagement.updateStatus(id, request.status, authService.requireAdmin(authorization))

    @Operation(summary = "Загрузить видео вручную", operationId = "uploadVideo")
    @PostMapping(value = ["/upload"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestPart("file") file: MultipartFile,
        @RequestParam(required = false) caption: String?,
        @RequestParam(required = false) category: String?,
        @RequestParam(required = false) tags: String?
    ): VideoDto = videoManagement.upload(file, caption, category, tags, authService.requireAdmin(authorization))

    @Operation(summary = "Подтвердить просмотр и публикацию ручной загрузки", operationId = "approveManualUpload")
    @PostMapping("/{id}/upload-approval")
    fun approveUpload(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: ApproveUploadRequest
    ): VideoDto = videoManagement.approveUpload(id, request, authService.requireAdmin(authorization))

    @Operation(summary = "Повторно обработать видео", operationId = "reprocessVideo")
    @PostMapping("/{id}/reprocess")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun reprocess(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<VideoAiJobDto> = ResponseEntity.accepted().body(
        aiJobs.enqueue(
            listOf(id),
            reprocess = true,
            user = authService.requireAdmin(authorization)
        )
    )

    @Operation(summary = "Получить причины жалоб на видео", operationId = "getVideoReportReasons")
    @GetMapping("/{id}/report-reasons")
    fun reportReasons(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<AdminStatItemDto> {
        authService.requireAdmin(authorization)
        return videoManagement.reportReasonCounts(id)
    }

    @Operation(summary = "Удалить видео", operationId = "deleteVideo")
    @DeleteMapping("/{id}")
    fun deleteVideo(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): Map<String, Any> {
        videoManagement.deleteVideo(id, authService.requireAdmin(authorization).id)
        return mapOf("status" to "deleted")
    }

    @Operation(summary = "Массово удалить видео", operationId = "bulkDeleteVideos")
    @PostMapping("/bulk-delete")
    fun bulkDelete(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: BulkVideoIdsRequest
    ): Map<String, Any> {
        val actor = authService.requireAdmin(authorization)
        return mapOf("status" to "deleted", "deleted" to videoManagement.deleteVideos(request.ids, actor.id))
    }

    @Operation(summary = "Массово обновить метаданные видео", operationId = "bulkUpdateVideoMetadata")
    @PatchMapping("/bulk-meta")
    fun bulkMeta(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: BulkVideoMetaRequest
    ): Map<String, Any> {
        val actor = authService.requireAdmin(authorization)
        val updated = videoManagement.bulkUpdateMeta(
            actor = actor.id,
            videoIds = request.ids,
            category = request.category,
            tagToAdd = request.tagToAdd,
            tagToRemove = request.tagToRemove,
            status = request.status
        )
        return mapOf("status" to "updated", "updated" to updated)
    }

    @Operation(summary = "Запустить AI-анализ видео", operationId = "analyzeVideosWithAi")
    @PostMapping("/ai-analyze")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun aiAnalyze(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody request: AiAnalyzeVideosRequest
    ): ResponseEntity<VideoAiJobDto> = ResponseEntity.accepted().body(
        aiJobs.enqueue(
            request.ids,
            reprocess = false,
            user = authService.requireAdmin(authorization)
        )
    )

    @Operation(summary = "Поставить в очередь все необработанные видео", operationId = "enqueueUnprocessed")
    @PostMapping("/ai-analyze/unprocessed")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun enqueueUnprocessed(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoAiJobDto> = aiJobs.enqueueUnprocessed(authService.requireAdmin(authorization))

    @Operation(summary = "Повторить анализ всех видео с ошибками ИИ", operationId = "retryAiFailures")
    @PostMapping("/ai-analyze/retry-failed")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun retryAiFailures(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): List<VideoAiJobDto> = aiJobs.retryAiFailures(authService.requireAdmin(authorization))

    @Operation(summary = "Получить состояние AI-задания", operationId = "getVideoAiJob")
    @GetMapping("/ai-jobs/{jobId}")
    fun aiJob(
        @PathVariable jobId: String,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): VideoAiJobDto = aiJobs.get(jobId, authService.requireAdmin(authorization))
}
