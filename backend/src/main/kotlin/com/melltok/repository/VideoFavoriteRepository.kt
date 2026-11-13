package com.melltok.repository

import com.melltok.model.VideoFavorite
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoFavoriteRepository : JpaRepository<VideoFavorite, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun findAllByUserIdOrderByCreatedAtDesc(userId: Long): List<VideoFavorite>
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoFavorite>

    @Query("select count(v) from VideoFavorite v where v.videoId = :videoId")
    fun countByVideoId(@Param("videoId") videoId: Long): Long

    @Query("select v.videoId as videoId, count(v) as total from VideoFavorite v where v.videoId in :videoIds group by v.videoId")
    fun countsByVideoIds(@Param("videoIds") videoIds: Collection<Long>): List<VideoCountProjection>
}
