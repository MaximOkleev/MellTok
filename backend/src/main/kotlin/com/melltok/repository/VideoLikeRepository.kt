package com.melltok.repository

import com.melltok.model.VideoLike
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoLikeRepository : JpaRepository<VideoLike, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoLike>

    @Query("select v.videoId from VideoLike v where v.userId = :userId")
    fun likedVideoIds(@Param("userId") userId: Long): List<Long>

    @Query("select v.videoId as videoId, count(v) as total from VideoLike v where v.videoId in :videoIds group by v.videoId")
    fun countsByVideoIds(@Param("videoIds") videoIds: Collection<Long>): List<VideoCountProjection>
}
