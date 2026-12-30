package com.melltok.service

import tools.jackson.databind.ObjectMapper
import com.melltok.model.*
import com.melltok.dto.SearchCoverage
import com.melltok.repository.*
import com.sun.net.httpserver.HttpServer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest
@Transactional
class SearchIntegrationTest @Autowired constructor(
    private val json: ObjectMapper,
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
    fun `metadata relevance keeps date and id order across pages with tied timestamps`() {
        val viewer = user("metadata-viewer")
        val tied = (1..4).map { video().id }
        hidden.save(HiddenVideo(userId = viewer.id, videoId = tied.last()!!))
        val older = video().also { it.createdAt = Instant.parse("2025-01-01T00:00:00Z") }
        val pages = (0..1).map {
            videoQuery.search("search-regression", null, null, "relevance", it, 2, viewer, metadataOnly = true)
        }
        assertEquals(tied.dropLast(1).reversed() + older.id, pages.flatMap { it.items }.map { it.id })
        assertTrue(pages.all { it.total == 4L })
        assertEquals(listOf(true, false), pages.map { it.hasMore })
    }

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
    fun `metadata mode finds caption category and tags without contacting the configured service`() {
        val records = listOf(
            Video(caption = "синий тест"),
            Video(category = "синий тест"),
            Video(tags = "синий тест"),
            Video(caption = "синий тест", status = VideoStatus.QUARANTINED))
        val ids = videos.saveAllAndFlush(records).take(3).map { it.id }.toSet()
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            calls.incrementAndGet()
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            val metadata = VideoQueryService(videos, events, ContentSearch(url, "test", SimpleMeterRegistry(), "metadata"), mapper)
            val extended = VideoQueryService(videos, events, ContentSearch(url, "test", SimpleMeterRegistry(), "extended"), mapper)
            for (page in listOf(
                metadata.search("синий тест", null, null, "relevance", 0, 20, null, strict = true),
                extended.search("синий тест", null, null, "relevance", 0, 20, null, metadataOnly = true))) {
                assertEquals(SearchCoverage.METADATA, page.searchCoverage)
                assertEquals(ids, page.items.map { it.id }.toSet())
                assertEquals(3L, page.total)
            }
            assertEquals(0, calls.get())
            val fallback = extended.search("синий тест", null, null, "relevance", 0, 20, null)
            assertEquals(SearchCoverage.UNAVAILABLE, fallback.searchCoverage)
            assertEquals(ids, fallback.items.map { it.id }.toSet())
            assertEquals(1, calls.get())
        } finally { server.stop(0) }
    }

    @Test
    fun `scene matches merge with exact text before visibility counts and pagination`() {
        val viewer = user("scene-viewer")
        fun clip(name: String, caption: String = "", category: String = "outdoors") =
            videos.saveAndFlush(Video(storedFileName = name, caption = caption, category = category))
        val exact = clip("exact.mp4", "Закат над морем")
        val first = clip("first.mp4").also { it.durationSec = 7 }
        val second = clip("second.mp4")
        val hiddenClip = clip("hidden.mp4")
        hidden.save(HiddenVideo(userId = viewer.id, videoId = hiddenClip.id!!))
        clip("unrelated.mp4", category = "inside")
        clip("private.mp4").also { it.status = VideoStatus.QUARANTINED; videos.saveAndFlush(it) }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val offline = AtomicBoolean(false)
        val partial = AtomicBoolean(false)
        server.createContext("/search") { exchange ->
            if (offline.get()) {
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
                return@createContext
            }
            if (partial.get()) exchange.responseHeaders.add("X-MellTok-Search-Coverage", "PARTIAL")
            val body = json.readTree(exchange.requestBody)
            val valid = exchange.requestMethod == "POST" && body["query"]?.stringValue() == "закат над морем" &&
                body["includeMoments"]?.booleanValue() == true && exchange.requestHeaders.getFirst("X-Import-Token") == "local-test"
            val hits = if (body.path("strict").asBoolean()) "[]".toByteArray() else """[
                {"name":"hidden.mp4","atSec":1.2,"source":"frame"},
                "private.mp4","unrelated.mp4",
                {"name":"first.mp4","atSec":7.5,"source":"both"},
                {"name":"first.mp4","atSec":3,"source":"frame"},
                {"name":"exact.mp4","atSec":0,"source":"frame"},
                {"name":"second.mp4","atSec":4.25,"source":"speech"}
            ]""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (valid) 200 else 400, hits.size.toLong())
            exchange.responseBody.use { it.write(hits) }
        }
        server.start()
        val search = ContentSearch("http://127.0.0.1:${server.address.port}", "local-test", SimpleMeterRegistry())
        val service = VideoQueryService(videos, events, search, mapper)
        fun page(number: Int) = service.search("ЗАКАТ над морем", "outdoors", null, "relevance", number, 2, viewer)
        try {
            val result = page(0)
            assertEquals(SearchCoverage.EXTENDED, result.searchCoverage)
            assertEquals(3L, result.total)
            assertEquals(listOf(exact.id, first.id), result.items.map { it.id })
            assertEquals(listOf(0.0, 7.5), result.items.map { it.matchTimeSec })
            assertEquals(listOf("frame", "both"), result.items.map { it.matchSource })
            val serialized = json.writeValueAsString(result)
            assertFalse(serialized.contains(".mp4"))
            assertEquals(7.5, json.readTree(serialized)["content"][1]["matchTimeSec"].asDouble())
            assertFalse(json.readTree(json.writeValueAsString(service.getById(first.id!!, viewer))).has("matchTimeSec"))
            assertTrue(result.hasMore)
            val last = page(1)
            assertEquals(listOf(second.id), last.items.map { it.id })
            assertEquals("speech", last.items.single().matchSource)
            assertEquals(4.25, last.items.single().matchTimeSec)
            assertFalse(last.hasMore)
            val strict = service.search("ЗАКАТ над морем", "outdoors", null, "relevance", 0, 2, viewer, strict = true)
            assertEquals(exact.id, strict.items.single().id)
            assertNull(strict.items.single().matchTimeSec)
            partial.set(true)
            assertEquals(SearchCoverage.PARTIAL, page(0).searchCoverage)
            offline.set(true)
            assertEquals(SearchCoverage.UNAVAILABLE, page(0).searchCoverage)
            assertEquals(listOf(exact.id), page(0).items.map { it.id })
            offline.set(false)
            partial.set(false)
            assertEquals(listOf(exact.id, first.id, second.id), (page(0).items + page(1).items).map { it.id })
            assertEquals(SearchCoverage.EXTENDED, page(0).searchCoverage)
        } finally {
            server.stop(0)
        }
        val fallback = page(0)
        assertEquals(SearchCoverage.UNAVAILABLE, fallback.searchCoverage)
        val literal = fallback.items.single()
        assertEquals(exact.id, literal.id)
        assertNull(literal.matchTimeSec)
        assertNull(literal.matchSource)
    }

    @Test
    fun `extended search rejects unbound or outdated file hashes without losing literal matches`() {
        val hash = "a".repeat(64)
        val matching = videos.saveAndFlush(Video(storedFileName = "current.mp4", fileHash = hash))
        val literal = videos.saveAndFlush(Video(storedFileName = "changed.mp4", fileHash = "b".repeat(64), caption = "hashtest"))
        videos.saveAndFlush(Video(storedFileName = "unbound.mp4", fileHash = "c".repeat(64)))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/search") { exchange ->
            val bytes = """[{"name":"current.mp4","sha256":"$hash","atSec":1,"source":"frame"},
                {"name":"changed.mp4","sha256":"$hash","atSec":2,"source":"frame"},
                {"name":"unbound.mp4","atSec":3,"source":"frame"}]""".toByteArray()
            exchange.responseHeaders.add("Content-Type","application/json")
            exchange.responseHeaders.add("X-MellTok-Search-Coverage","EXTENDED")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val service = VideoQueryService(videos, events,
                ContentSearch("http://127.0.0.1:${server.address.port}", "local-test", SimpleMeterRegistry(), "extended"), mapper)
            val result = service.search("hash", null, null, "relevance", 0, 20, null)
            assertEquals(SearchCoverage.PARTIAL, result.searchCoverage)
            assertEquals(listOf(literal.id, matching.id), result.items.map { it.id })
            assertNull(result.items[0].matchTimeSec)
            assertEquals(1.0, result.items[1].matchTimeSec)
        } finally { server.stop(0) }
    }

    @Test
    fun `invalid model data timeouts and server errors preserve literal search`() {
        val exact = videos.saveAndFlush(Video(storedFileName = "text.mp4", caption = "rain", durationSec = 3))
        val legacy = videos.saveAndFlush(Video(storedFileName = "legacy.mp4"))
        videos.saveAndFlush(Video(storedFileName = "invalid.mp4"))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        var call = 0
        server.createContext("/search") { exchange ->
            exchange.requestBody.readBytes()
            val response = when (++call) {
                1 -> """["legacy.mp4",null,{"name":"text.mp4","atSec":4,"source":"speech"},
                    {"name":"invalid.mp4","atSec":-1,"source":"frame"},
                    {"name":"invalid.mp4","atSec":0,"source":"anything"},
                    {"name":"invalid.mp4","atSec":"1.0","source":"frame"}]"""
                2 -> """{"error":"offline"}"""
                3 -> "[broken"
                4 -> {
                    exchange.sendResponseHeaders(503, -1)
                    exchange.close()
                    return@createContext
                }
                else -> {
                    release.await(5, TimeUnit.SECONDS)
                    exchange.close()
                    return@createContext
                }
            }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        val metrics = SimpleMeterRegistry()
        val search = ContentSearch("http://127.0.0.1:${server.address.port}", "local-test", metrics)
        val service = VideoQueryService(videos, events, search, mapper)
        fun page() = service.search("rain", null, null, "relevance", 0, 20, null).items
        try {
            val mixed = page()
            assertEquals(listOf(exact.id, legacy.id), mixed.map { it.id })
            assertTrue(mixed.all { it.matchTimeSec == null && it.matchSource == null })
            repeat(3) { assertEquals(exact.id, page().single().id) }
            val start = System.nanoTime()
            assertEquals(exact.id, page().single().id)
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(4))
            assertEquals(4.0, metrics.counter("content_search_fallback").count())
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
