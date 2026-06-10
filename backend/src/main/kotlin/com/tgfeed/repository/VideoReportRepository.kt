package com.tgfeed.repository

import com.tgfeed.model.VideoReport
import com.tgfeed.model.VideoReportStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoReportRepository : JpaRepository<VideoReport, Long> {
    fun findAllByStatusOrderByCreatedAtDesc(status: VideoReportStatus): List<VideoReport>
    fun countByStatus(status: VideoReportStatus): Long

    @Query("select count(v) from VideoReport v where v.videoId = :videoId and v.status = :status")
    fun countByVideoIdAndStatus(
        @Param("videoId") videoId: Long,
        @Param("status") status: VideoReportStatus
    ): Long
}
