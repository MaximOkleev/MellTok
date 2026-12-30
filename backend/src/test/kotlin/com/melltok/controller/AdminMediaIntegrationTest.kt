package com.melltok.controller

import tools.jackson.databind.ObjectMapper
import com.melltok.model.UserRole
import com.melltok.model.User
import com.melltok.model.Video
import com.melltok.model.VideoReport
import com.melltok.model.VideoReportStatus
import com.melltok.model.VideoStatus
import com.melltok.repository.UserRepository
import com.melltok.repository.VideoReportRepository
import com.melltok.repository.VideoRepository
import com.melltok.service.AuthService
import com.melltok.service.VideoFileService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.hamcrest.Matchers.containsString
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminMediaIntegrationTest @Autowired constructor(
    private val mvc: MockMvc,
    private val objectMapper: ObjectMapper,
    private val auth: AuthService,
    private val users: UserRepository,
    private val videos: VideoRepository,
    private val reports: VideoReportRepository,
    private val files: VideoFileService,
    private val management: com.melltok.service.VideoManagementService,
    private val entityManager: jakarta.persistence.EntityManager
) {
    private val createdFiles = mutableListOf<Path>()

    @AfterEach
    fun cleanupFiles() = createdFiles.forEach(Files::deleteIfExists)

    @Test
    fun `quarantined media stays private and supports admin range streaming`() {
        val token = adminToken("media-admin")
        val videoFile = createFile("mp4", "0123456789".toByteArray())
        val previewFile = createFile("jpg", byteArrayOf(1, 2, 3))
        val video = videos.saveAndFlush(
            Video(storedFileName = videoFile.fileName.toString(), previewFileName = previewFile.fileName.toString(), status = VideoStatus.QUARANTINED)
        )
        val id = requireNotNull(video.id)

        mvc.get("/api/videos/$id/file").andExpect { status { isNotFound() } }
        mvc.post("/api/admin/videos/$id/media-access").andExpect { status { isUnauthorized() } }
        val ordinary = auth.register("media-user", "strong-pass-1")
        mvc.post("/api/admin/videos/$id/media-access") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${ordinary.token}")
        }.andExpect { status { isForbidden() } }

        val access = mvc.post("/api/admin/videos/$id/media-access") {
            header(HttpHeaders.AUTHORIZATION, token)
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("QUARANTINED") }
        }.andReturn()
        val payload = objectMapper.readTree(access.response.contentAsString)
        val fileUrl = payload["url"].asText()
        val previewUrl = payload["previewUrl"].asText()
        assertTrue(!fileUrl.contains("Bearer") && !fileUrl.contains(token.removePrefix("Bearer ")))

        mvc.get(fileUrl) {
            header(HttpHeaders.RANGE, "bytes=2-5")
        }.andExpect {
            status { isPartialContent() }
            header { string(HttpHeaders.CONTENT_RANGE, "bytes 2-5/10") }
            header { string(HttpHeaders.CACHE_CONTROL, containsString("no-store")) }
            content { bytes("2345".toByteArray()) }
        }
        mvc.get(previewUrl).andExpect {
            status { isOk() }
            header { string(HttpHeaders.CACHE_CONTROL, containsString("no-store")) }
            header { string("Referrer-Policy", "no-referrer") }
        }
        mvc.get("/api/admin/media/$id/file?grant=invalid").andExpect { status { isUnauthorized() } }
        auth.logout(token)
        mvc.get(fileUrl).andExpect { status { isUnauthorized() } }
        mvc.get(previewUrl).andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `restore returns video and rejects all open reports`() {
        val token = adminToken("restore-admin")
        val video = videos.saveAndFlush(Video(status = VideoStatus.QUARANTINED))
        val id = requireNotNull(video.id)
        val first = reports.save(VideoReport(userId = users.findByUsername("restore-admin")!!.id, videoId = id, reason = "one"))
        val other = users.save(User(username = "report-author", passwordHash = "unused"))
        reports.save(VideoReport(userId = other.id, videoId = id, reason = "two"))

        mvc.post("/api/admin/reports/${first.id}/restore") {
            header(HttpHeaders.AUTHORIZATION, token)
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("active") }
            jsonPath("$.resolvedReports") { value(2) }
        }

        assertEquals(VideoStatus.ACTIVE, videos.findById(id).orElseThrow().status)
        val resolved = reports.findAllByVideoIdAndStatus(id, VideoReportStatus.REJECTED)
        assertEquals(2, resolved.size)
        assertTrue(resolved.all { it.resolution == "Видео возвращено в ленту" && it.resolvedAt != null })
    }

    @Test
    fun `manual upload approval is exclusive to reviewed and intact media`() {
        val token = adminToken("upload-review-admin")
        val media = createFile("mp4", "synthetic".toByteArray())
        val video = videos.saveAndFlush(Video(storedFileName = media.fileName.toString(),
            status = VideoStatus.QUARANTINED, fileHash = files.sha256(media), uploadReview = "PENDING",
            visualSignature = "0".repeat(90), uploadWidth = 160, uploadHeight = 240))
        val id = requireNotNull(video.id)
        val route = "/api/admin/videos/$id/upload-approval"
        val ordinary = auth.register("upload-review-viewer", "strong-pass-1")
        fun approve(body: String, authorization: String = token) = mvc.post(route) {
            header(HttpHeaders.AUTHORIZATION, authorization)
            contentType = org.springframework.http.MediaType.APPLICATION_JSON
            content = body
        }
        approve("""{"reviewed":true,"acceptWarnings":true}""", "Bearer ${ordinary.token}").andExpect { status { isForbidden() } }
        approve("""{"reviewed":false,"acceptWarnings":true}""").andExpect { status { isBadRequest() } }
        approve("""{"reviewed":true}""").andExpect { status { isConflict() } }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/admin/videos/$id/status")
            .header(HttpHeaders.AUTHORIZATION, token).contentType("application/json").content("""{"status":"ACTIVE"}"""))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict)
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/admin/videos/bulk-meta")
            .header(HttpHeaders.AUTHORIZATION, token).contentType("application/json").content("""{"ids":[$id],"status":"ACTIVE"}"""))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict)
        mvc.get("/api/videos/$id/file").andExpect { status { isNotFound() } }
    }

    @Test
    fun `explicit manual decision acknowledges pending AI warning and publishes`() {
        val token = adminToken("upload-approve-admin")
        val media = createFile("mp4", "synthetic approved".toByteArray())
        val video = videos.saveAndFlush(Video(storedFileName = media.fileName.toString(),
            status = VideoStatus.QUARANTINED, fileHash = files.sha256(media), uploadReview = "PENDING",
            visualSignature = "0".repeat(90), uploadWidth = 160, uploadHeight = 240))
        val id = requireNotNull(video.id)
        mvc.post("/api/admin/videos/$id/upload-approval") {
            header(HttpHeaders.AUTHORIZATION, token)
            contentType = org.springframework.http.MediaType.APPLICATION_JSON
            content = """{"reviewed":true,"acceptWarnings":true}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ACTIVE") }
            jsonPath("$.uploadReview") { value("UNCERTAIN") }
            jsonPath("$.uploadApprovedAt") { exists() }
        }
        mvc.get("/api/videos/$id/file").andExpect { status { isOk() } }
    }

    @Test
    fun `new cloud media needs explicit publication rights in addition to review`() {
        val token = adminToken("rights-admin")
        val media = createFile("mp4", "synthetic rights".toByteArray())
        val video = videos.saveAndFlush(Video(storedFileName = media.fileName.toString(),
            status = VideoStatus.QUARANTINED, fileHash = files.sha256(media), uploadReview = "PENDING",
            publicationRights = "UNKNOWN", sourceAuthor = "Reported creator",
            visualSignature = "0".repeat(90), uploadWidth = 160, uploadHeight = 240))
        val id = requireNotNull(video.id)
        mvc.post("/api/admin/videos/$id/upload-approval") {
            header(HttpHeaders.AUTHORIZATION, token)
            contentType = org.springframework.http.MediaType.APPLICATION_JSON
            content = """{"reviewed":true,"acceptWarnings":true}"""
        }.andExpect { status { isConflict() } }
        mvc.get("/api/videos/$id/file").andExpect { status { isNotFound() } }
        mvc.post("/api/admin/videos/$id/upload-approval") {
            header(HttpHeaders.AUTHORIZATION, token)
            contentType = org.springframework.http.MediaType.APPLICATION_JSON
            content = """{"reviewed":true,"acceptWarnings":true,"publicationAuthorized":true}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.publicationRights") { value("AUTHORIZED") }
            jsonPath("$.sourceAuthor") { value("Reported creator") }
        }
        mvc.get("/api/videos/$id").andExpect {
            status { isOk() }
            jsonPath("$.publicationRights") { doesNotExist() }
            jsonPath("$.sourceAuthor") { doesNotExist() }
        }
    }

    @Test
    fun `verified duplicate records exact source identity only once`() {
        val content = "synthetic duplicate receipt".toByteArray()
        val original = createFile("mp4", content)
        val duplicate = createFile("mp4", content)
        val hash = files.sha256(original)
        val id = requireNotNull(videos.saveAndFlush(Video(telegramMessageId=49001,
            storedFileName=original.fileName.toString(), sourceChatId="fixture", fileHash=hash,
            sizeBytes=content.size.toLong())).id)
        val request = com.melltok.dto.ImportVideoRequest(telegramMessageId=49002,
            storedFileName=duplicate.fileName.toString(), sourceChatId="fixture",
            fileHash=hash, sizeBytes=content.size.toLong())
        repeat(2) { assertEquals(original.fileName.toString(),management.importVideo(request).duplicateOfFile) }
        entityManager.flush()
        val rows=entityManager.createQuery("select r from TelegramMediaReceipt r where r.videoId=:id",
            com.melltok.model.TelegramMediaReceipt::class.java).setParameter("id",id).resultList
        assertEquals(1,rows.size)
        assertEquals(49002L,rows.single().messageId)
        assertEquals(hash,rows.single().fileHash)
        assertEquals(content.size.toLong(),rows.single().sizeBytes)
        assertEquals(null,rows.single().deletedAt)
    }

    private fun adminToken(username: String): String {
        val response = auth.register(username, "strong-pass-1")
        val user = users.findByUsername(username)!!
        user.role = UserRole.ADMIN
        users.saveAndFlush(user)
        return "Bearer ${response.token}"
    }

    private fun createFile(extension: String, content: ByteArray): Path {
        val path = files.baseDir.resolve("admin-media-${UUID.randomUUID()}.$extension")
        Files.write(path, content)
        createdFiles.add(path)
        return path
    }
}
