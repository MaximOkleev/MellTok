package com.melltok.service

import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@SpringBootTest
@Transactional
class SearchIntegrationTest @Autowired constructor(
    private val service: VideoService,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val hidden: HiddenVideoRepository,
    private val reports: VideoReportRepository,
    private val favorites: VideoFavoriteRepository
) {
    private fun user(name: String) = users.save(User(username = name, passwordHash = "unused"))
    private fun video(views: Long = 0, likes: Long = 0) = videos.saveAndFlush(Video(
        caption = "search-regression", views = views, likes = likes,
        createdAt = Instant.parse("2026-01-01T00:00:00Z")
    ))

    @Test
    fun `admin catalog pages have a stable order for videos imported together`() {
        val admin = users.save(User(username = "catalog-admin", passwordHash = "unused", role = UserRole.ADMIN))
        val ids = (1..5).map { video().id }
        val pages = (0..2).map { service.adminVideos(null, null, it, 2, admin) }
        assertEquals(ids.reversed(), pages.flatMap { it.items }.map { it.id })
        assertEquals(listOf(true, true, false), pages.map { it.hasMore })
    }

    @Test
    fun `visibility is applied before pagination and counting and is scoped to user`() {
        val viewer = user("search-viewer")
        val other = user("search-other")
        val visible = (1..3).map { video() }
        val reported = video()
        val concealed = video()
        video().also { it.status = VideoStatus.QUARANTINED; videos.save(it) }
        video().also { it.processingStatus = VideoProcessingStatus.FAILED; videos.save(it) }
        hidden.save(HiddenVideo(userId = viewer.id, videoId = concealed.id!!))
        reports.save(VideoReport(userId = viewer.id, videoId = reported.id!!, reason = "test"))
        hidden.save(HiddenVideo(userId = other.id, videoId = visible[0].id!!))
        reports.save(VideoReport(userId = viewer.id, videoId = visible[1].id!!, reason = "resolved", status = VideoReportStatus.CLOSED))
        reports.save(VideoReport(userId = viewer.id, videoId = visible[2].id!!, reason = "rejected", status = VideoReportStatus.REJECTED))

        val first = service.search("search-regression", null, null, "latest", 0, 2, viewer)
        val second = service.search("search-regression", null, null, "latest", 1, 2, viewer)
        assertEquals(3L, first.totalElements)
        assertEquals(2, first.items.size)
        assertTrue(first.hasMore)
        assertEquals(1, second.items.size)
        assertFalse(second.hasMore)
        assertEquals(visible.reversed().map { it.id }, (first.items + second.items).map { it.id })
        val guest = service.search("search-regression", null, null, "latest", 0, 50, null)
        assertEquals(5L, guest.totalElements)
        val beyond = service.search("search-regression", null, null, "latest", 5, 2, viewer)
        assertEquals(3L, beyond.totalElements)
        assertTrue(beyond.items.isEmpty())
        assertFalse(beyond.hasMore)
    }

    @Test
    fun `rating uses all signals globally before paging with stable ties`() {
        val viewer = user("rating-viewer")
        val favorite = video(views = 1) // 6
        val liked = video(likes = 2) // 6, wins tie by id
        val penalized = video(views = 12) // 2
        val plain = video(views = 4) // 4
        favorites.save(VideoFavorite(userId = viewer.id, videoId = favorite.id!!))
        reports.save(VideoReport(userId = viewer.id, videoId = penalized.id!!, reason = "open"))
        reports.save(VideoReport(userId = viewer.id, videoId = liked.id!!, reason = "closed", status = VideoReportStatus.CLOSED))
        val pages = (0..1).map { service.search("search-regression", null, null, "RaTiNg", it, 2, null) }
        assertEquals(listOf(liked.id, favorite.id, plain.id, penalized.id), pages.flatMap { it.items }.map { it.id })
        assertEquals(listOf(6L, 6L, 4L, 2L), pages.flatMap { it.items }.map { it.rating })
        assertTrue(pages[0].hasMore)
        assertFalse(pages[1].hasMore)
        assertTrue(pages.all { it.totalElements == 4L })
        val personal = service.search("search-regression", null, null, "rating", 0, 2, viewer)
        assertEquals(3L, personal.totalElements)
        assertEquals(listOf(liked.id, favorite.id), personal.items.map { it.id })
    }
}
