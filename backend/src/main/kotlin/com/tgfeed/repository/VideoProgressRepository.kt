package com.tgfeed.repository

import com.tgfeed.model.VideoProgress
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoProgressRepository : JpaRepository<VideoProgress, Long> {
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoProgress?

    @Query(
        """
        select p.videoId
        from VideoProgress p
        where p.userId = :userId
          and p.completed = false
          and p.positionSec > 0
        order by p.updatedAt desc
        """
    )
    fun continueWatchingVideoIds(@Param("userId") userId: Long): List<Long>
}
