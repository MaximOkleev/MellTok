package com.tgfeed.repository

import com.tgfeed.model.VideoReport
import com.tgfeed.model.VideoReportStatus
import org.springframework.data.jpa.repository.JpaRepository

interface VideoReportRepository : JpaRepository<VideoReport, Long> {
    fun findAllByStatusOrderByCreatedAtDesc(status: VideoReportStatus): List<VideoReport>
    fun countByStatus(status: VideoReportStatus): Long
}
