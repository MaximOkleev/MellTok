package com.melltok.repository

import com.melltok.model.VideoReport
import com.melltok.model.VideoReportStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoReportRepository : JpaRepository<VideoReport, Long> {
    fun findAllByStatusOrderByCreatedAtDesc(status: VideoReportStatus): List<VideoReport>
    fun countByStatus(status: VideoReportStatus): Long
    fun existsByUserIdAndVideoIdAndStatus(userId: Long, videoId: Long, status: VideoReportStatus): Boolean
    fun findAllByUserIdAndStatus(userId: Long, status: VideoReportStatus): List<VideoReport>
    fun findAllByVideoIdAndStatus(videoId: Long, status: VideoReportStatus): List<VideoReport>
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)

    @Query("select count(v) from VideoReport v where v.videoId = :videoId and v.status = :status")
    fun countByVideoIdAndStatus(
        @Param("videoId") videoId: Long,
        @Param("status") status: VideoReportStatus
    ): Long

    @Query("select v.videoId as videoId, count(v) as total from VideoReport v where v.videoId in :videoIds and v.status = :status group by v.videoId")
    fun countsByVideoIdsAndStatus(
        @Param("videoIds") videoIds: Collection<Long>,
        @Param("status") status: VideoReportStatus
    ): List<VideoCountProjection>

    @Query("select v.reason as name, count(v) as total from VideoReport v where v.videoId = :videoId and v.status = :status group by v.reason order by count(v) desc")
    fun reasonCounts(
        @Param("videoId") videoId: Long,
        @Param("status") status: VideoReportStatus
    ): List<StatCountProjection>
}
