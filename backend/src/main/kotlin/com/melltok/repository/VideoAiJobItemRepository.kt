package com.melltok.repository

import com.melltok.model.VideoAiJobItem
import org.springframework.data.jpa.repository.JpaRepository

interface VideoAiJobItemRepository : JpaRepository<VideoAiJobItem, Long> {
    fun findAllByJob_IdOrderByVideoId(jobId: String): List<VideoAiJobItem>
}
