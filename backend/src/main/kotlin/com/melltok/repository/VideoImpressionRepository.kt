package com.melltok.repository

import com.melltok.model.VideoImpression
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface VideoImpressionRepository : JpaRepository<VideoImpression, Long> {
    fun findFirstByUserIdAndVideoIdAndShownAtBetweenOrderByShownAtDescIdDesc(
        userId: Long, videoId: Long, since: Instant, until: Instant
    ): VideoImpression?

    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun countByShownAtAfter(since: Instant): Long

    @Query("select count(distinct i.userId) from VideoImpression i where i.userId is not null and i.shownAt >= :since")
    fun activeUsersSince(@Param("since") since: Instant): Long

    @Query("select count(distinct i.videoId) from VideoImpression i where i.shownAt >= :since")
    fun videosShownSince(@Param("since") since: Instant): Long

    @Query("select i.videoId as videoId, count(i) as total from VideoImpression i where i.videoId in :videoIds group by i.videoId")
    fun countsByVideoIds(@Param("videoIds") videoIds: Collection<Long>): List<VideoCountProjection>
}
