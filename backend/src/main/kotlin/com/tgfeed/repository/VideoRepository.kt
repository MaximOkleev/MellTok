package com.tgfeed.repository

import com.tgfeed.model.Video
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoRepository : JpaRepository<Video, Long> {
    fun findByTelegramMessageId(telegramMessageId: Long): Video?
    fun existsByTelegramMessageId(telegramMessageId: Long): Boolean

    @Query(value = "select * from videos order by random() limit :limit", nativeQuery = true)
    fun randomVideos(@Param("limit") limit: Int): List<Video>
}
