package com.tgfeed.repository

import com.tgfeed.model.VideoView
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoViewRepository : JpaRepository<VideoView, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoView?

    @Query("select v.videoId from VideoView v where v.userId = :userId")
    fun viewedVideoIds(@Param("userId") userId: Long): List<Long>

    @Query("select v.videoId from VideoView v where v.userId = :userId order by v.createdAt desc")
    fun historyVideoIds(@Param("userId") userId: Long): List<Long>
}
