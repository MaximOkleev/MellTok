package com.tgfeed.repository

import com.tgfeed.model.VideoView
import org.springframework.data.jpa.repository.JpaRepository

interface VideoViewRepository : JpaRepository<VideoView, Long> {
    fun existsByUserKeyAndVideoId(userKey: String, videoId: Long): Boolean
}
