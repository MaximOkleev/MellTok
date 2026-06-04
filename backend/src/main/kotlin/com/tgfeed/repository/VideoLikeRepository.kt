package com.tgfeed.repository

import com.tgfeed.model.VideoLike
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoLikeRepository : JpaRepository<VideoLike, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)

    @Query("select v.videoId from VideoLike v where v.userId = :userId")
    fun likedVideoIds(@Param("userId") userId: Long): List<Long>
}
