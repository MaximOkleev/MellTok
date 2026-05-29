package com.tgfeed.repository

import com.tgfeed.model.VideoLike
import org.springframework.data.jpa.repository.JpaRepository

interface VideoLikeRepository : JpaRepository<VideoLike, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
}