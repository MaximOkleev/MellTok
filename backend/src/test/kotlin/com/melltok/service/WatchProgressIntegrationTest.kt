package com.melltok.service

import com.melltok.dto.VideoProgressRequest
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.repository.UserRepository
import com.melltok.repository.VideoRepository
import com.melltok.repository.VideoViewEventRepository
import com.melltok.repository.VideoViewRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class WatchProgressIntegrationTest @Autowired constructor(
    private val watchProgress: WatchProgressService,
    private val users: UserRepository,
    private val videos: VideoRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository
) {
    @Test
    fun `seeking does not count as a view and accepted watched time counts atomically once`() {
        val user = users.save(User(username = "watch-seek", passwordHash = "unused"))
        val video = videos.saveAndFlush(Video(durationSec = 120))
        val id = requireNotNull(video.id)

        val seekOnly = watchProgress.saveProgress(id, user, VideoProgressRequest(120, 120, watchedSec = 1.0))
        assertFalse(seekOnly.viewedByMe)
        assertEquals(0, videos.findById(id).orElseThrow().views)
        assertEquals(0, viewEvents.count())

        val accepted = watchProgress.saveProgress(id, user, VideoProgressRequest(120, 120, watchedSec = 8.0))
        assertTrue(accepted.viewedByMe)
        assertEquals(1, videos.findById(id).orElseThrow().views)
        assertEquals(1, viewEvents.count())

        watchProgress.saveProgress(id, user, VideoProgressRequest(120, 120, watchedSec = 20.0))
        assertEquals(1, videos.findById(id).orElseThrow().views)
        assertEquals(1, viewEvents.count())
        assertTrue(views.existsByUserIdAndVideoId(user.id, id))
    }

    @Test
    fun `view thresholds cover short medium and long videos`() {
        val user = users.save(User(username = "watch-thresholds", passwordHash = "unused"))
        for ((duration, threshold) in listOf(2 to 2, 10 to 3, 45 to 5, 120 to 8)) {
            val video = videos.saveAndFlush(Video(durationSec = duration))
            val id = requireNotNull(video.id)
            val below = watchProgress.saveProgress(id, user, VideoProgressRequest(threshold, duration, watchedSec = threshold - 1.0))
            assertFalse(below.viewedByMe, "duration=$duration must reject watchedSec=${threshold - 1}")
            val accepted = watchProgress.saveProgress(id, user, VideoProgressRequest(threshold, duration, watchedSec = threshold.toDouble()))
            assertTrue(accepted.viewedByMe, "duration=$duration must accept watchedSec=$threshold")
        }
    }
}
