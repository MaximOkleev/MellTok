package com.melltok.controller

import com.melltok.dto.AdminVideoReportDto
import com.melltok.dto.ResolveReportRequest
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.VideoReportStatus
import com.melltok.repository.VideoReportRepository
import com.melltok.repository.VideoRepository
import com.melltok.service.AuthService
import com.melltok.service.ReportModerationService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*
import java.time.Instant

@Tag(name = "Reports")
@RestController
@RequestMapping("/api/admin/reports")
class AdminReportController(
    private val authService: AuthService,
    private val reports: VideoReportRepository,
    private val videos: VideoRepository,
    private val moderation: ReportModerationService
) {
    @Operation(summary = "Получить жалобы на видео", operationId = "getVideoReports")
    @GetMapping
    fun reports(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam(defaultValue = "OPEN") status: String
    ): List<AdminVideoReportDto> {
        authService.requireAdmin(authorization)
        val parsed = runCatching { VideoReportStatus.valueOf(status.uppercase()) }
            .getOrElse { throw ValidationException("Unknown report status") }
        val rows = reports.findAllByStatusOrderByCreatedAtDesc(parsed)
        val videoById = videos.findAllById(rows.map { it.videoId }.distinct()).associateBy { it.id }
        val reasonCounts = rows.groupBy { it.videoId }.mapValues { (_, items) ->
            items.groupingBy { it.reason }.eachCount().mapValues { it.value.toLong() }
        }
        return rows.map { report ->
            val video = videoById[report.videoId]
            AdminVideoReportDto(
                id = report.id,
                videoId = report.videoId,
                userId = report.userId,
                reason = report.reason,
                status = report.status.name,
                createdAt = report.createdAt.toString(),
                videoCaption = video?.caption,
                videoPreviewUrl = video?.takeIf { it.status == com.melltok.model.VideoStatus.ACTIVE }
                    ?.previewFileName?.let { "/api/videos/${video.id}/preview" },
                videoStatus = video?.status?.name,
                videoCategory = video?.category,
                videoTags = video?.tags,
                resolution = report.resolution,
                resolvedAt = report.resolvedAt?.toString(),
                reasonCounts = reasonCounts[report.videoId].orEmpty()
            )
        }
    }

    @Operation(summary = "Закрыть или отклонить жалобу", operationId = "resolveVideoReport")
    @PostMapping("/{id}/{action:close|reject}")
    fun resolve(
        @PathVariable id: Long,
        @PathVariable action: String,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody(required = false) request: ResolveReportRequest?
    ): Map<String, String> {
        authService.requireAdmin(authorization)
        val report = reports.findById(id).orElseThrow { NotFoundException("Report not found") }
        report.status = if (action == "reject") VideoReportStatus.REJECTED else VideoReportStatus.CLOSED
        report.resolution = request?.resolution?.trim()?.takeIf { it.isNotBlank() }
        report.resolvedAt = Instant.now()
        reports.save(report)
        return mapOf("status" to report.status.name.lowercase())
    }

    @Operation(summary = "Вернуть видео в ленту и отклонить открытые жалобы", operationId = "restoreReportedVideo")
    @PostMapping("/{id}/restore")
    fun restore(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody(required = false) request: ResolveReportRequest?
    ): Map<String, Any> {
        authService.requireAdmin(authorization)
        return moderation.restoreVideo(id, request?.resolution)
    }
}
