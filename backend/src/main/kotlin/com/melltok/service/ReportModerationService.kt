package com.melltok.service

import com.melltok.exception.ConflictException
import com.melltok.exception.NotFoundException
import com.melltok.model.VideoReportStatus
import com.melltok.model.VideoProcessingStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.VideoReportRepository
import com.melltok.repository.VideoRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class ReportModerationService(
    private val reports: VideoReportRepository,
    private val videos: VideoRepository,
    private val files: VideoFileService
) {
    @Transactional
    fun restoreVideo(reportId: Long, resolution: String?): Map<String, Any> {
        val report = reports.findById(reportId).orElseThrow { NotFoundException("Report not found") }
        val video = videos.lockAllByIdIn(listOf(report.videoId)).singleOrNull() ?: throw NotFoundException("Video not found")
        if (video.status == VideoStatus.DELETED) throw ConflictException("Deleted video cannot be restored")
        if (video.processingStatus != VideoProcessingStatus.READY) throw ConflictException("Video is not ready for the feed")

        video.requireUploadApproval()
        files.requirePublicationIntegrity(video)
        val now = Instant.now()
        val message = resolution?.trim()?.takeIf { it.isNotBlank() } ?: "Видео возвращено в ленту"
        val openReports = reports.findAllByVideoIdAndStatus(report.videoId, VideoReportStatus.OPEN)
        openReports.forEach {
            it.status = VideoReportStatus.REJECTED
            it.resolution = message
            it.resolvedAt = now
        }
        reports.saveAll(openReports)
        video.status = VideoStatus.ACTIVE
        video.updatedAt = now
        videos.save(video)
        return mapOf("status" to "active", "resolvedReports" to openReports.size)
    }
}
