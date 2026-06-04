package com.tgfeed.controller

import com.tgfeed.dto.AdminVideoReportDto
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.repository.VideoReportRepository
import com.tgfeed.repository.VideoRepository
import com.tgfeed.service.AuthService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/admin/reports")
class AdminReportController(
    private val authService: AuthService,
    private val videoReportRepository: VideoReportRepository,
    private val videoRepository: VideoRepository
) {
    @GetMapping
    fun reports(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)

            val reports = videoReportRepository.findAllByStatusOrderByCreatedAtDesc(VideoReportStatus.OPEN)
                .map { report ->
                    val video = videoRepository.findById(report.videoId).orElse(null)

                    AdminVideoReportDto(
                        id = report.id,
                        videoId = report.videoId,
                        userId = report.userId,
                        reason = report.reason,
                        status = report.status.name,
                        createdAt = report.createdAt.toString(),
                        videoCaption = video?.caption,
                        videoPreviewUrl = video?.id?.let { id ->
                            if (video.previewFileName != null) "/api/videos/$id/preview" else null
                        },
                        videoCategory = video?.category,
                        videoTags = video?.tags
                    )
                }

            ResponseEntity.ok(reports)
        } catch (e: Exception) {
            ResponseEntity.status(403).body(mapOf("error" to (e.message ?: "Reports load failed")))
        }
    }

    @PostMapping("/{id}/close")
    fun closeReport(
        @PathVariable id: Long,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)

            val report = videoReportRepository.findById(id).orElseThrow {
                IllegalArgumentException("Report not found")
            }

            report.status = VideoReportStatus.CLOSED
            videoReportRepository.save(report)

            ResponseEntity.ok(mapOf("status" to "closed"))
        } catch (e: Exception) {
            ResponseEntity.status(400).body(mapOf("error" to (e.message ?: "Report close failed")))
        }
    }
}
