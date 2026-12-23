package com.melltok.repository

import com.melltok.model.VideoView
import org.springframework.data.jpa.repository.JpaRepository

interface VideoViewRepository : JpaRepository<VideoView, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoView?
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoView>
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
}
