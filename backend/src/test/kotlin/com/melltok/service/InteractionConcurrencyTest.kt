package com.melltok.service

import com.melltok.dto.VideoProgressRequest
import com.melltok.exception.ConflictException
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.model.PreferenceType
import com.melltok.repository.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.delete
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
class InteractionConcurrencyTest @Autowired constructor(
    private val users: UserRepository,
    private val videos: VideoRepository,
    private val interactions: VideoInteractionService,
    private val watch: WatchProgressService,
    private val recommendations: VideoRecommendationService,
    private val preferences: UserPreferenceRepository,
    private val progress: VideoProgressRepository,
    private val jdbc: JdbcTemplate,
    private val mvc: MockMvc,
    private val auth: AuthService
) {
    private val userIds = mutableListOf<Long>()
    private val videoIds = mutableListOf<Long>()
    private val suffix = UUID.randomUUID().toString().take(12)

    @BeforeEach
    fun disposableOnly() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        require(requireNotNull(System.getenv("SPRING_DATASOURCE_URL")).startsWith("jdbc:postgresql://127.0.0.1:"))
    }

    private fun user(n: Int = userIds.size): User =
        users.saveAndFlush(User(username = "y4-$suffix-$n", passwordHash = "unused")).also { userIds += it.id }

    private fun clip(): Long = requireNotNull(videos.saveAndFlush(
        Video(storedFileName = "y4-$suffix-${videoIds.size}.mp4", durationSec = 120, category = "Спорт", tags = "спорт")
    ).id).also { videoIds += it }

    private fun count(table: String, video: Long): Long =
        jdbc.queryForObject("select count(*) from $table where video_id=?", Long::class.java, video)!!

    private fun <T> concurrent(n: Int, action: (Int) -> T): List<T> {
        val gate = CountDownLatch(1)
        val ready = CountDownLatch(n)
        val pool = Executors.newFixedThreadPool(n)
        try {
            val tasks = (0 until n).map { i ->
                pool.submit<T> {
                    ready.countDown()
                    check(gate.await(20, TimeUnit.SECONDS))
                    action(i)
                }
            }
            check(ready.await(20, TimeUnit.SECONDS))
            gate.countDown()
            return tasks.map { it.get(90, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @AfterEach
    fun cleanup() {
        videoIds.forEach { jdbc.update("delete from videos where id=?", it) }
        userIds.forEach { jdbc.update("delete from users where id=?", it) }
    }

    @Test
    fun `parallel viewers preserve all current likes and accepted unique views`() {
        val audience = (0 until 50).map { user(it) }
        val id = clip()
        for (size in listOf(2, 10, 50)) {
            concurrent(size) { interactions.like(id, audience[it], true) }
            assertEquals(size.toLong(), count("video_likes", id))
            assertEquals(size.toLong(), videos.findById(id).orElseThrow().likes)
            concurrent(size) { interactions.like(id, audience[it], false) }
            assertEquals(0L, count("video_likes", id))
            assertEquals(0L, videos.findById(id).orElseThrow().likes)
        }
        concurrent(10) { watch.saveProgress(id, audience[it], VideoProgressRequest(15, 120, 10.0)) }
        assertEquals(10L, count("video_views", id))
        assertEquals(10L, videos.findById(id).orElseThrow().views)
        assertEquals(10L, count("video_view_events", id))
    }

    @Test
    fun `two devices setting identical state and a delayed retry do not toggle or train twice`() {
        val viewer = user()
        val id = clip()
        val at = Instant.now().toEpochMilli() - 3_000
        concurrent(10) { interactions.like(id, viewer, true, at) }
        assertEquals(1L, count("video_likes", id))
        assertEquals(1L, videos.findById(id).orElseThrow().likes)
        assertEquals(3, preferences.findByUserIdAndTypeAndValueIgnoreCase(viewer.id, PreferenceType.CATEGORY, "спорт")!!.score)
        concurrent(10) { interactions.favorite(id, viewer, true, at) }
        assertEquals(1L, count("video_favorites", id))
        assertEquals(8, preferences.findByUserIdAndTypeAndValueIgnoreCase(viewer.id, PreferenceType.CATEGORY, "спорт")!!.score)
        concurrent(2) { interactions.like(id, viewer, false, at + 100) }
        concurrent(2) { interactions.favorite(id, viewer, false, at + 100) }
        interactions.like(id, viewer, true, at)
        interactions.favorite(id, viewer, true, at)
        assertEquals(0L, count("video_likes", id))
        assertEquals(0L, count("video_favorites", id))
        assertEquals(0L, videos.findById(id).orElseThrow().likes)
        assertEquals(0, preferences.findByUserIdAndTypeAndValueIgnoreCase(viewer.id, PreferenceType.CATEGORY, "спорт")!!.score)
    }

    @Test
    fun `concurrent new progress merges maxima preserves intentional rewind and rejects obsolete history`() {
        val viewer = user()
        val id = clip()
        val at = Instant.now().toEpochMilli() - 3_000
        val older = VideoProgressRequest(80, 120, 50.0, historyGeneration = 0, eventAtMs = at)
        val newer = VideoProgressRequest(20, 120, 10.0, historyGeneration = 0, eventAtMs = at + 100)
        concurrent(2) { watch.saveProgress(id, viewer, if (it == 0) newer else older) }
        val row = progress.findByUserIdAndVideoId(viewer.id, id)!!
        assertEquals(20, row.positionSec)
        assertEquals(80, row.maxPositionSec)
        assertEquals(50.0, row.watchedSec)
        assertEquals(1L, count("video_progress", id))
        assertEquals(1L, count("video_views", id))
        assertEquals(1L, videos.findById(id).orElseThrow().views)
        val trained = preferences.findByUserIdAndTypeAndValueIgnoreCase(viewer.id, PreferenceType.CATEGORY, "спорт")!!.score
        concurrent(4) { watch.saveProgress(id, viewer, older) }
        assertEquals(row.updatedAt, progress.findByUserIdAndVideoId(viewer.id, id)!!.updatedAt)
        assertEquals(trained, preferences.findByUserIdAndTypeAndValueIgnoreCase(viewer.id, PreferenceType.CATEGORY, "спорт")!!.score)
        watch.removeFromHistory(id, viewer, 0)
        assertThrows(ConflictException::class.java) { watch.saveProgress(id, viewer, older) }
        assertThrows(ConflictException::class.java) {
            watch.saveProgress(id, viewer, VideoProgressRequest(70, 120, offlineResume = true, historyGeneration = 0))
        }
        assertThrows(ConflictException::class.java) {
            watch.saveProgress(id, viewer, VideoProgressRequest(70, 120, offlineResume = true))
        }
        assertNull(progress.findByUserIdAndVideoId(viewer.id, id))
        val fresh = watch.saveProgress(id, viewer, VideoProgressRequest(15, 120, 10.0, historyGeneration = 1, eventAtMs = at + 500))
        assertEquals(1L, fresh.historyGeneration)
        assertEquals(15, fresh.progressSec)
        assertEquals(1L, count("video_views", id))
        assertEquals(1L, videos.findById(id).orElseThrow().views)
    }

    @Test
    fun `two consecutive recommendation pages are serialized and empty responses are stable`() {
        val viewer = user()
        repeat(45) { clip() }
        val first = recommendations.recommendationPage(viewer, null, 0)
        val replies = concurrent(2) { recommendations.recommendationPage(viewer, first.sessionId, 1) }
        assertEquals(replies[0].items.map { it.id }, replies[1].items.map { it.id })
        assertEquals(replies[0].hasMore, replies[1].hasMore)
        assertTrue(first.items.map { it.id }.intersect(replies[0].items.map { it.id }.toSet()).isEmpty())
        val second = recommendations.recommendationPage(viewer, first.sessionId, 2)
        assertTrue(second.items.map { it.id }.intersect(replies[0].items.map { it.id }.toSet()).isEmpty())
        var pageNumber = 3
        var empty = recommendations.recommendationPage(viewer, first.sessionId, pageNumber)
        while (empty.items.isNotEmpty() && pageNumber < 20) {
            pageNumber++
            empty = recommendations.recommendationPage(viewer, first.sessionId, pageNumber)
        }
        assertFalse(empty.hasMore)
        assertTrue(empty.items.isEmpty())
        clip()
        val repeat = recommendations.recommendationPage(viewer, first.sessionId, pageNumber)
        assertTrue(repeat.items.isEmpty())
        assertFalse(repeat.hasMore)
    }

    @Test
    fun `HTTP overlapping sessions return successful state and obsolete progress is a conflict`() {
        val viewer = users.saveAndFlush(User(username = "y4-http-$suffix", passwordHash = BCryptPasswordEncoder(4).encode("synthetic-pass")!!))
        userIds += viewer.id
        val tokens = List(2) { auth.login(viewer.username, "synthetic-pass").token }
        val id = clip()
        val at = Instant.now().toEpochMilli() - 3_000
        concurrent(2) { n ->
            mvc.post("/api/videos/$id/like?active=true&eventAtMs=$at") {
                header("Authorization", "Bearer ${tokens[n]}")
            }.andExpect { status { isOk() } }.andReturn().response.status
        }
        assertEquals(1L, count("video_likes", id))
        concurrent(2) { n ->
            mvc.post("/api/videos/$id/progress") {
                header("Authorization", "Bearer ${tokens[n]}")
                contentType = MediaType.APPLICATION_JSON
                content = """{"positionSec":${if(n==0) 80 else 20},"durationSec":120,"watchedSec":${if(n==0) 40 else 10},"historyGeneration":0,"eventAtMs":${at+100+n}}"""
            }.andExpect { status { isOk() } }.andReturn().response.status
        }
        assertEquals(20, progress.findByUserIdAndVideoId(viewer.id, id)!!.positionSec)
        assertEquals(80, progress.findByUserIdAndVideoId(viewer.id, id)!!.maxPositionSec)
        mvc.delete("/api/videos/$id/history?historyGeneration=0") {
            header("Authorization", "Bearer ${tokens[0]}")
        }.andExpect { status { isOk() } }
        mvc.post("/api/videos/$id/progress") {
            header("Authorization", "Bearer ${tokens[1]}")
            contentType = MediaType.APPLICATION_JSON
            content = """{"positionSec":70,"offlineResume":true,"historyGeneration":0,"eventAtMs":$at}"""
        }.andExpect { status { isConflict() } }
        assertNull(progress.findByUserIdAndVideoId(viewer.id, id))
    }

}
