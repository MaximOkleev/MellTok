package com.tgfeed.repository

import com.tgfeed.model.VideoFavorite
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoFavoriteRepository : JpaRepository<VideoFavorite, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun findAllByUserIdOrderByCreatedAtDesc(userId: Long): List<VideoFavorite>

    @Query("select count(v) from VideoFavorite v where v.videoId = :videoId")
    fun countByVideoId(@Param("videoId") videoId: Long): Long
}
