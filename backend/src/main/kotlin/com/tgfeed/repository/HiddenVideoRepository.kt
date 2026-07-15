package com.tgfeed.repository

import com.tgfeed.model.HiddenVideo
import org.springframework.data.jpa.repository.JpaRepository

interface HiddenVideoRepository : JpaRepository<HiddenVideo, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun findAllByUserId(userId: Long): List<HiddenVideo>
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
}
