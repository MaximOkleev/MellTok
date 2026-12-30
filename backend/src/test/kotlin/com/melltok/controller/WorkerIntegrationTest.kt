package com.melltok.controller

import tools.jackson.databind.ObjectMapper
import com.melltok.model.*
import com.melltok.repository.*
import com.melltok.service.*
import com.melltok.worker.digest
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

@SpringBootTest(properties = ["ai.worker.registry=build/test-worker-registry", "app.video-dir=build/test-worker-media"])
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WorkerIntegrationTest @Autowired constructor(
    private val diagnostics: AdminAiStatusService,
    private val control: AiQueueControl,
    private val mvc: MockMvc, private val json: ObjectMapper, private val queue: VideoAiJobService,
    private val jobs: VideoAiJobRepository, private val videos: VideoRepository, private val files: VideoFileService,
    private val workers: VideoAiRemoteWorkerRepository, private val users: UserRepository
) {
    private val registry = Path.of("build/test-worker-registry")
    private val file = files.baseDir.resolve("worker-" + UUID.randomUUID() + ".mp4")
    private val data = "synthetic".toByteArray()
    private val id = "test-" + UUID.randomUUID()
    private val key = digest(UUID.randomUUID().toString().toByteArray())
    private val auth = "Worker $id.$key"
    private val other = "other-" + UUID.randomUUID()
    private var videoId = 0L
    private lateinit var job: String
    private lateinit var admin: User

    @BeforeEach
    fun setup() {
        Files.writeString(registry, id + " " + digest("$id.$key".toByteArray()) + "\n" +
            other + " " + digest("$other.$key".toByteArray()))
        Files.write(file, data)
        videoId = videos.saveAndFlush(Video(storedFileName = file.fileName.toString(),
            sizeBytes = data.size.toLong(), fileHash = digest(data))).id!!
        admin = users.save(User(username = id, passwordHash = "unused", role = UserRole.ADMIN))
        job = queue.enqueue(listOf(videoId), false, admin).id
    }

    @AfterEach
    fun cleanup() {
        jobs.deleteById(job)
        users.deleteById(admin.id)
        videos.deleteById(videoId)
        workers.deleteAllById(listOf(id, other))
        Files.deleteIfExists(file)
        Files.deleteIfExists(registry)
    }

    private fun call(path: String, body: String = "{}", expected: Int = 200, header: String? = auth,
                     public: Boolean = false, mediaError: Boolean = false): ByteArray {
        val req = post("/internal/worker/v1/$path").contentType("application/json").content(body)
        if (header != null) req.header("Authorization", header)
        if (public) req.header("X-MellTok-Public", "1")
        val response = mvc.perform(req).andReturn().response
        assertEquals(expected, response.status, path)
        assertEquals(if (mediaError) "MEDIA_INVALID" else null, response.getHeader("X-Worker-Error"))
        return response.contentAsByteArray
    }

    private fun claim(): String {
        val response = json.readTree(call("claim"))
        assertFalse(response.toString().contains(file.fileName.toString()))
        assertEquals(job, response["ticket"]["jobId"].asText())
        return response["ticket"].toString()
    }

    private fun complete(ticket: String) =
        """{"ticket":$ticket,"result":"READY","confidence":0.9,"category":"Игры","modelVersion":"test:1","tags":["тест"]}"""

    @Test
    fun checkDoesNotClaimAndSkippedIsDistinctFromEmpty() {
        call("check", expected = 401, header = null)
        assertEquals("ONLINE", json.readTree(call("check"))["status"].asText())
        assertEquals(0, jobs.findById(job).get().attempts)
        videos.saveAndFlush(videos.findById(videoId).get().apply { fileHash = null })
        fun take() = mvc.perform(post("/internal/worker/v1/claim").contentType("application/json")
            .header("Authorization", auth).content("{}")).andReturn().response
        val skipped = take()
        assertEquals(204, skipped.status)
        assertEquals("1", skipped.getHeader("X-Worker-Skipped"))
        org.junit.jupiter.api.Assertions.assertNull(take().getHeader("X-Worker-Skipped"))
    }

    @Test
    fun workerReportAndPause() {
        fun report(version: String) = mvc.perform(post("/internal/worker/v1/check").contentType("application/json")
            .header("Authorization", auth).header("X-Worker-Version", version).header("X-Model-Available", "false")
            .content("{}")).andReturn().response.status
        assertEquals(400, report("192.0.2.1"))
        assertEquals(200, report("1.2.0"))
        val state = diagnostics.queue()
        assertEquals(true, state.online)
        assertEquals(false, state.modelAvailable)
        assertEquals("1.2.0", state.workerVersion)
        try {
            control.setPaused(true)
            val paused = mvc.perform(post("/internal/worker/v1/claim").contentType("application/json")
                .header("Authorization", auth).content("{}")).andReturn().response
            assertEquals(204, paused.status)
            assertEquals("1", paused.getHeader("X-Worker-Paused"))
        } finally {
            control.setPaused(false)
        }
        claim()
    }

    @Test
    fun access() {
        call("claim", expected = 401, header = null)
        call("claim", expected = 401, header = "Bearer $key")
        call("claim", expected = 401, header = "Worker unknown.$key")
        call("claim", expected = 404, public = true)
        call("claim?token=ignored", expected = 404)
        call("claim", """{"workerId":"local"}""", 400)
        call("claim", " ".repeat(8193), 400)
        val ticket = claim()
        Files.writeString(registry, "")
        call("download", ticket, 401)
        call("complete", complete(ticket), 401)
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MELLTOK_DISPOSABLE_POSTGRES", matches = "true")
    fun competingWorkersHaveOnlyOneLease() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val barrier = java.util.concurrent.CyclicBarrier(2)
        try {
            val attempts = listOf(auth, "Worker $other.$key").map { identity ->
                pool.submit<Int> {
                    barrier.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    mvc.perform(post("/internal/worker/v1/claim").contentType("application/json")
                        .header("Authorization", identity).content("{}")).andReturn().response.status
                }
            }
            assertEquals(listOf(200, 204), attempts.map { it.get(15, java.util.concurrent.TimeUnit.SECONDS) }.sorted())
            assertEquals(1, jobs.findById(job).get().attempts)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun bindingAndExpiry() {
        val ticket = claim()
        assertEquals(ticket, claim())
        call("heartbeat", ticket)
        call("status", ticket)
        val wrong = json.readTree(ticket).deepCopy() as tools.jackson.databind.node.ObjectNode
        for (route in listOf("download", "heartbeat", "status")) {
            call(route, ticket, 409, "Worker $other.$key")
            call(route, wrong.put("videoId", videoId + 1).toString(), 409)
            call(route, ticket.replace(job, UUID.randomUUID().toString()), 409)
            call(route, ticket.replace(digest(data), "a".repeat(64)), 409)
        }
        call("complete", complete(ticket), 409, "Worker $other.$key")
        call("complete", complete(wrong.toString()), 409)
        jobs.saveAndFlush(jobs.findById(job).get().apply { leaseUntil = Instant.now().minusSeconds(1) })
        call("heartbeat", ticket, 409)
        call("download", ticket, 409)
        call("complete", complete(ticket), 409)
        assertNotEquals(ticket, claim())
        call("complete", complete(ticket), 409)
    }

    @Test
    fun bytesAndReceipt() {
        val ticket = claim()
        val dto = complete(ticket)
        for (invalid in listOf(dto.replace("0.9", "1.1"), dto.replace("0.9", "\"0.9\""),
            dto.replace("Игры", "invalid"), dto.replace("тест", "<bad>"), dto + "{}",
            dto.replace("\"тест\"", "null"), dto.replace("\"тест\"", "42"),
            dto.replace("\"ticket\"", "\"previewFileName\":\"test\",\"ticket\""),
            dto.replace("\"attempt\"", "\"attempt\":1,\"attempt\""))) call("complete", invalid, 400)
        Files.write(file, ByteArray(data.size))
        call("download", ticket, 409, mediaError = true)
        call("complete", dto, 409, mediaError = true)
        Files.write(file, data)
        repeat(2) { assertArrayEquals(data, call("download", ticket)) }
        assertEquals("APPLIED", json.readTree(call("complete", dto))["status"].asText())
        assertEquals("ALREADY_APPLIED", json.readTree(call("complete", dto))["status"].asText())
        call("complete", dto.replace("0.9", "0.8"), 409)
        call("download", ticket, 409)
        assertEquals("Игры", videos.findById(videoId).get().category)
        call("claim", expected = 204)
    }

    @Test
    fun contentReviewIsAdvisoryAndLeaseBound() {
        videos.saveAndFlush(videos.findById(videoId).get().apply {
            status = VideoStatus.QUARANTINED
            uploadReview = "PENDING"
            uploadWidth = 160
            uploadHeight = 240
            visualSignature = "0".repeat(90)
        })
        val assignment = json.readTree(call("claim"))
        assertTrue(assignment["reviewRequired"].asBoolean())
        val ticket = assignment["ticket"].toString()
        val dto = complete(ticket).dropLast(1) + ",\"contentReview\":\"VIOLENCE\"}"
        call("complete", dto.replace("VIOLENCE", "UNRECOGNIZED"), 400)
        call("complete", dto, 409, "Worker $other.$key")
        assertEquals("APPLIED", json.readTree(call("complete", dto))["status"].asText())
        assertEquals("ALREADY_APPLIED", json.readTree(call("complete", dto))["status"].asText())
        val video = videos.findById(videoId).get()
        assertEquals("VIOLENCE", video.uploadReview)
        assertEquals(VideoStatus.QUARANTINED, video.status)
        org.junit.jupiter.api.Assertions.assertNull(video.uploadApprovedAt)
    }

    @Test
    fun replacedMediaAndManualEdits() {
        val ticket = claim()
        val video = videos.findById(videoId).get()
        video.categorySource = MetadataSource.MANUAL
        video.category = "Спорт"
        video.fileHash = "b".repeat(64)
        videos.saveAndFlush(video)
        call("download", ticket, 409)
        call("complete", complete(ticket), 409)
        video.fileHash = digest(data)
        videos.saveAndFlush(video)
        call("complete", complete(ticket))
        assertEquals("Спорт", videos.findById(videoId).get().category)
    }

    @Test
    fun failures() {
        val ticket = claim()
        val dto = """{"ticket":$ticket,"error":"MODEL_ERROR"}"""
        call("fail", dto.replace("MODEL_ERROR", "raw message"), 400)
        call("fail", dto)
        assertEquals("MODEL_ERROR", diagnostics.queue().lastError)
        assertEquals("ALREADY_APPLIED", json.readTree(call("fail", dto))["status"].asText())
        val next = claim()
        assertNotEquals(ticket, next)
        call("fail", dto.replace(ticket, next).replace("MODEL_ERROR", "MEDIA_INVALID"))
        assertEquals(VideoAiStatus.FAILED, videos.findById(videoId).get().aiStatus)
        assertEquals("MEDIA_INVALID", diagnostics.queue().lastError)
    }
}
