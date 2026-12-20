package com.melltok.service

import com.melltok.dto.VideoProgressRequest
import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class RecommendationIntegrationTest @Autowired constructor(
    private val service: VideoService,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val hidden: HiddenVideoRepository,
    private val reports: VideoReportRepository,
    private val views: VideoViewRepository,
    private val favorites: VideoFavoriteRepository,
    private val impressions: VideoImpressionRepository,
    private val preferences: PreferenceService
) {
    private fun user(name: String) = users.save(User(username = name, passwordHash = "unused"))

    @Test
    fun `all eligible videos are reachable past 100 with idempotent retry and no phantom impressions`() {
        val viewer = user("long-session")
        val ids = videos.saveAll((1..127).map { Video(views = it.toLong()) }).map { it.id!! }.toSet()
        val previous = impressions.count()
        repeat(88) {
            val video = videos.save(Video(views = 2000L))
            views.save(VideoView(userId = viewer.id, videoId = video.id!!))
        }
        val restricted = videos.save(Video())
        hidden.save(HiddenVideo(userId = viewer.id, videoId = restricted.id!!))
        reports.save(VideoReport(userId = viewer.id, videoId = videos.save(Video()).id!!, reason = "test"))
        videos.save(Video(status = VideoStatus.QUARANTINED))
        videos.save(Video(processingStatus = VideoProcessingStatus.FAILED))
        var page = service.recommendationPage(viewer, null, 0)
        val seen = mutableSetOf<Long>()
        repeat(7) { index ->
            assertEquals(index, page.page)
            assertEquals(index < 6, page.hasMore)
            assertEquals(if (index < 6) 20 else 7, page.items.size)
            assertTrue(page.items.all { seen.add(it.id) })
            if (index == 2) {
                assertEquals(page.items.map { it.id }, service.recommendationPage(viewer, page.sessionId, index).items.map { it.id })
            }
            if (page.hasMore) page = service.recommendationPage(viewer, page.sessionId, index + 1)
        }
        assertEquals(ids, seen)
        assertTrue(service.recommendationPage(viewer, page.sessionId, 7).items.isEmpty())
        assertEquals(previous, impressions.count())
        service.recordImpression(ids.first(), viewer, "recommended")
        assertEquals(previous + 1, impressions.count())
    }

    @Test
    fun `undo preserves newer reactions and tag filtering matches whole tags`() {
        val viewer = user("restore-interests")
        val first = videos.save(Video(category = "Игры", tags = "кот"))
        val second = videos.save(Video(category = "Игры", tags = "лес, кот"))
        val other = videos.save(Video(tags = "котик"))
        service.notInterested(first.id!!, viewer)
        service.like(second.id!!, viewer)
        val page = service.recommendationPage(viewer, null, 0)
        assertEquals(listOf(other.id), page.items.map { it.id })
        service.undoNotInterested(first.id!!, viewer)
        val weights = preferences.recommendationWeights(viewer.id, hidden.findAllByUserId(viewer.id))
        assertTrue(weights.getValue(PreferenceType.CATEGORY to "игры") > 2.9)
        assertEquals(setOf(first.id, second.id), service.recommended(20, viewer, setOf(other.id!!)).map { it.id }.toSet())
    }

    @Test
    fun `latest cursor and second page use the same order and skip hidden rows before the limit`() {
        val viewer = user("latest-cursor")
        val first = videos.save(Video(createdAt = java.time.Instant.now().plusSeconds(120)))
        val next = videos.save(Video())
        repeat(8) {
            hidden.save(HiddenVideo(userId = viewer.id, videoId = videos.save(Video()).id!!))
        }
        val result = service.latest(1, viewer).single()
        assertEquals(next.id, result.id)
        assertEquals(first.id, service.latest(1, viewer, result.id).single().id)
    }

    @Test
    fun `library skips unavailable videos before limiting and seek alone never completes`() {
        val viewer = user("library-filter")
        val clip = videos.save(Video(durationSec = 120))
        fun save(video: Video) = favorites.save(VideoFavorite(userId = viewer.id, videoId = video.id!!))
        save(clip)
        save(videos.save(Video(status = VideoStatus.QUARANTINED)))
        save(videos.save(Video(processingStatus = VideoProcessingStatus.PROCESSING)))
        save(videos.save(Video(status = VideoStatus.HIDDEN)))
        assertEquals(clip.id, service.favorites(1, viewer).single().id)
        assertFalse(service.saveProgress(clip.id!!, viewer, VideoProgressRequest(119, 120, 1.0)).completed)
        assertEquals(clip.id, service.continueWatching(1, viewer).single().id)
        assertTrue(service.saveProgress(clip.id!!, viewer, VideoProgressRequest(119, 120, 115.0)).completed)
        assertTrue(service.continueWatching(1, viewer).isEmpty())
    }
}
