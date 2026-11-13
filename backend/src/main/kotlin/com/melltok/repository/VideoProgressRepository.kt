package com.melltok.repository

import com.melltok.model.VideoProgress
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoProgressRepository : JpaRepository<VideoProgress, Long> {
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoProgress?
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoProgress>
    fun findAllByVideoIdIn(videoIds: Collection<Long>): List<VideoProgress>
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)

    @Query(
        """
        select p.videoId
        from VideoProgress p
        where p.userId = :userId
          and p.completed = false
          and p.positionSec >= 5
        order by p.lastOpenedAt desc
        """
    )
    fun continueWatchingVideoIds(@Param("userId") userId: Long): List<Long>

    @Query("select coalesce(avg(p.maxPositionSec * 100.0 / nullif(p.durationSec, 0)), 0) from VideoProgress p where p.durationSec is not null")
    fun averageProgressPercent(): Double

    fun countByCompletedTrue(): Long
    fun countByQuickExitPenalizedTrue(): Long
}
