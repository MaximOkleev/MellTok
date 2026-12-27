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
    private val events: SearchQueryEventRepository,
    private val mapper: VideoMapperService,
    private val videoManagement: VideoManagementService,
    private val videoQuery: VideoQueryService,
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
        val pages = (0..2).map { videoManagement.adminVideos(null, null, it, 2, admin) }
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

        val first = videoQuery.search("search-regression", null, null, "latest", 0, 2, viewer)
        val second = videoQuery.search("search-regression", null, null, "latest", 1, 2, viewer)
        assertEquals(3L, first.totalElements)
        assertEquals(2, first.items.size)
        assertTrue(first.hasMore)
        assertEquals(1, second.items.size)
        assertFalse(second.hasMore)
        assertEquals(visible.reversed().map { it.id }, (first.items + second.items).map { it.id })
        val guest = videoQuery.search("search-regression", null, null, "latest", 0, 50, null)
        assertEquals(5L, guest.totalElements)
        val beyond = videoQuery.search("search-regression", null, null, "latest", 5, 2, viewer)
        assertEquals(3L, beyond.totalElements)
        assertTrue(beyond.items.isEmpty())
        assertFalse(beyond.hasMore)
    }

    @Test
    fun `tags are literal complete tokens with stable totals and ordering`() {
        val tags = listOf("спорт", "киберспорт", " Игры ,  СпОрТ , зима", "тег_1%,load", "тегA1z",
            "x, спорт", "o'hara", "зимний спорт", null)
        val rows = tags.map { tag -> video().also { it.tags = tag } }
        videos.flush()
        fun page(n: Int) = videoQuery.search("", null, " СПОРТ ", "latest", n, 2, null)
        val pages = listOf(page(0), page(1))
        val expected = listOf(rows[5].id, rows[2].id, rows[0].id)
        assertEquals(expected, pages.flatMap { it.items }.map { it.id })
        assertEquals(listOf(3L, 3L), pages.map { it.totalElements })
        assertEquals(listOf(true, false), pages.map { it.hasMore })
        fun find(tag: String) = videoQuery.byTag(tag, 20, null).map { it.id }
        assertEquals(expected, find("спорт"))
        assertEquals(listOf(rows[3].id), find("тег_1%"))
        assertEquals(listOf(rows[6].id), find("o'hara"))
        assertTrue(find("тег%").isEmpty())
        assertTrue(find("игры,спорт").isEmpty())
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
        val pages = (0..1).map { videoQuery.search("search-regression", null, null, "RaTiNg", it, 2, null) }
        assertEquals(listOf(liked.id, favorite.id, plain.id, penalized.id), pages.flatMap { it.items }.map { it.id })
        assertEquals(listOf(6L, 6L, 4L, 2L), pages.flatMap { it.items }.map { it.rating })
        assertTrue(pages[0].hasMore)
        assertFalse(pages[1].hasMore)
        assertTrue(pages.all { it.totalElements == 4L })
        val personal = videoQuery.search("search-regression", null, null, "rating", 0, 2, viewer)
        assertEquals(3L, personal.totalElements)
        assertEquals(listOf(liked.id, favorite.id), personal.items.map { it.id })
    }

    @Test
    fun `scene matches merge with exact text before visibility counts and pagination`() {
        val viewer = user("scene-viewer")
        fun clip(name: String, caption: String = "", category: String = "outdoors") =
            videos.saveAndFlush(Video(storedFileName = name, caption = caption, category = category))
        val exact = clip("exact.mp4", "Закат над морем")
        val first = clip("first.mp4")
        val second = clip("second.mp4")
        val hiddenClip = clip("hidden.mp4")
        hidden.save(HiddenVideo(userId = viewer.id, videoId = hiddenClip.id!!))
        clip("unrelated.mp4", category = "inside")
        clip("private.mp4").also { it.status = VideoStatus.QUARANTINED; videos.saveAndFlush(it) }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            val json = """["hidden.mp4","private.mp4","unrelated.mp4","first.mp4","exact.mp4","second.mp4"]"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, json.length.toLong())
            exchange.responseBody.use { it.write(json.toByteArray()) }
        }
        server.start()
        val search = ContentSearch("http://127.0.0.1:${server.address.port}", "local-test",
            io.micrometer.core.instrument.simple.SimpleMeterRegistry())
        val service = VideoQueryService(videos, events, search, mapper)
        fun page(number: Int) = service.search("ЗАКАТ над морем", "outdoors", null, "relevance", number, 2, viewer)
        try {
            val result = page(0)
            assertEquals(3L, result.total)
            assertEquals(listOf(exact.id, first.id), result.items.map { it.id })
            assertTrue(result.hasMore)
            assertEquals(listOf(second.id), page(1).items.map { it.id })
            assertFalse(page(1).hasMore)
        } finally {
            server.stop(0)
        }
        assertEquals(listOf(exact.id), page(0).items.map { it.id })
    }
}
