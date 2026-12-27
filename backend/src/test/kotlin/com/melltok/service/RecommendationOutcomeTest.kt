package com.melltok.service

import com.melltok.dto.VideoProgressRequest
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.repository.UserRepository
import com.melltok.repository.VideoImpressionRepository
import com.melltok.repository.VideoRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class RecommendationOutcomeTest @Autowired constructor(
    private val users: UserRepository,
    private val videos: VideoRepository,
    private val impressions: VideoImpressionRepository,
    private val interactions: VideoInteractionService,
    private val playback: WatchProgressService
) {
    @Test
    fun `a watch replaces a provisional skip and another surface ends attribution`() {
        val user = users.save(User(username = "metrics-viewer", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        interactions.recordImpression(id, user, "recommended")
        val item = impressions.findAll().single { it.videoId == id }
        assertEquals("v14", item.algorithmVersion)
        fun watch(sec: Int) = playback.saveProgress(id, user, VideoProgressRequest(sec, 20, sec.toDouble()))
        watch(2)
        assertEquals("skip", item.outcome)
        watch(7)
        assertEquals("watch", item.outcome)
        interactions.recordImpression(id, user, "search")
        watch(20)
        assertEquals("watch", item.outcome)
        val search = impressions.findAll().single { it.videoId == id && it.surface == "search" }
        assertNull(search.algorithmVersion)
        assertNull(search.outcome)
    }

    @Test
    fun `a first completion is credited only once`() {
        val user = users.save(User(username = "metrics-end", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        repeat(2) {
            interactions.recordImpression(id, user, "recommended")
            playback.saveProgress(id, user, VideoProgressRequest(20, 20, 20.0))
        }
        assertEquals(1, impressions.findAll().count { it.videoId == id && it.outcome == "complete" })
    }
}
