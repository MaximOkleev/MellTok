package com.melltok.repository

import com.melltok.model.HiddenVideo
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface HiddenVideoRepository : JpaRepository<HiddenVideo, Long> {
    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun findAllByUserId(userId: Long): List<HiddenVideo>
    fun findAllByUserIdAndCreatedAtAfter(userId: Long, since: Instant): List<HiddenVideo>
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
}
