package com.melltok.repository

import com.melltok.model.VideoUserRevision
import org.springframework.data.jpa.repository.JpaRepository

interface VideoUserRevisionRepository : JpaRepository<VideoUserRevision, Long> {
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoUserRevision?
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoUserRevision>
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
}
