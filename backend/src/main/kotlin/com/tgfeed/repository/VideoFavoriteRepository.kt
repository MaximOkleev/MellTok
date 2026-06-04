package com.tgfeed.repository

import com.tgfeed.model.VideoFavorite
import org.springframework.data.jpa.repository.JpaRepository

interface VideoFavoriteRepository : JpaRepository<VideoFavorite, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun findAllByUserIdOrderByCreatedAtDesc(userId: Long): List<VideoFavorite>
}
