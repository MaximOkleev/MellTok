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
    private val recommendations: VideoRecommendationService,
    private val playback: WatchProgressService
) {
    @Test
    fun `progress may precede the event and retries cannot steal another impression`() {
        val user = users.save(User(username = "offline", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        val key = java.util.UUID.randomUUID()
        playback.saveProgress(id, user, VideoProgressRequest(2, 20, 2.0, key, "recommended"))
        interactions.recordImpression(id, user, "search", eventId = java.util.UUID.randomUUID())
        interactions.recordImpression(id, user, "recommended", eventId = key)
        playback.saveProgress(id, user, VideoProgressRequest(8, 20, 8.0, key, "recommended"))
        assertEquals(2, impressions.findAll().count { it.videoId == id })
        assertEquals("watch", impressions.findByUserIdAndEventId(user.id, key)?.outcome)
        val other = users.save(User(username = "offline-other", passwordHash = "unused"))
        interactions.recordImpression(id, other, "search", eventId = key)
        assertNull(impressions.findByUserIdAndEventId(other.id, key)?.outcome)
    }

    @Test
    fun `a watch replaces a provisional skip and another surface ends attribution`() {
        val user = users.save(User(username = "metrics-viewer", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        interactions.recordImpression(id, user, "recommended")
        val item = impressions.findAll().single { it.videoId == id }
        assertEquals("v19", item.algorithmVersion)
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
    fun `a repeat impression starts a new interval and keeps only its own reason`() {
        val user = users.save(User(username = "metrics-repeat", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        fun watch(sec: Int) = playback.saveProgress(id, user, VideoProgressRequest(sec, 20, sec.toDouble()))
        watch(4)
        val page = recommendations.recommendationPage(user, null, 0)
        val label = requireNotNull(page.items.single { it.id == id }.recommendationReason)
        interactions.recordImpression(id, user, "recommended", page.sessionId)
        val current = impressions.findAll().single { it.videoId == id }
        assertEquals(label, current.reason?.label)
        watch(6)
        assertEquals("skip", current.outcome)
        watch(8)
        assertEquals("watch", current.outcome)
        val other = users.save(User(username = "other-viewer", passwordHash = "unused"))
        interactions.recordImpression(id, other, "recommended", page.sessionId)
        assertNull(impressions.findAll().single { it.userId == other.id }.reason)
    }

    @Test
    fun `a first completion is credited only once`() {
        val user = users.save(User(username = "metrics-end", passwordHash = "unused"))
        val id = videos.saveAndFlush(Video(durationSec = 20)).id!!
        repeat(2) {
            val impression = interactions.recordImpression(id, user, "recommended")
            assertEquals(0, impression.shownAt.nano % 1000)
            playback.saveProgress(id, user, VideoProgressRequest(20, 20, 20.0))
        }
        assertEquals(1, impressions.findAll().count { it.videoId == id && it.outcome == "complete" })
    }
}
