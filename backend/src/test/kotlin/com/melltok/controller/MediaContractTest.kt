package com.melltok.controller

import com.melltok.model.Video
import com.melltok.repository.VideoRepository
import com.melltok.service.VideoFileService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.head
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MediaContractTest @Autowired constructor(
    private val mvc: MockMvc, private val json: ObjectMapper,
    private val files: VideoFileService, private val videos: VideoRepository
) {
    private fun contract() = json.readTree(mvc.get("/api-docs").andReturn().response.contentAsByteArray)
    private fun paths() = contract()["paths"]

    @Test
    fun `CSRF response matches the referenced error schema`() {
        val doc = contract()
        val forbidden = doc["paths"]["/api/auth/login"]["post"]["responses"]["403"]
        val link = forbidden["content"]["application/json"]["schema"]["\$ref"].asText()
        assertEquals("#/components/schemas/ApiErrorResponse", link)
        val fields = doc["components"]["schemas"]["ApiErrorResponse"]["properties"]
        for (path in listOf("/api/auth/login", "/api/auth/register")) {
            val result = mvc.post(path).andReturn().response
            assertEquals(403, result.status)
            val actual = json.readTree(result.contentAsByteArray)
            for (name in listOf("message", "code", "status", "timestamp", "path")) {
                assertTrue(fields.has(name) && actual.has(name))
            }
            assertEquals("FORBIDDEN", actual["code"].asText())
        }
    }

    @Test
    fun `anonymous auth entry points do not require a prior session`() {
        val paths = paths()
        for (name in listOf("login", "register", "access-mode")) {
            val method = if (name == "access-mode") "get" else "post"
            val op = paths["/api/auth/$name"][method]
            assertTrue(op["security"].isArray && op["security"].isEmpty)
            if (method == "post") assertTrue(op["parameters"].any {
                it["name"].asText() == "X-MellTok-Request" && it["required"].asBoolean()
            })
        }
        val me = paths["/api/auth/me"]["get"]["security"]
        assertTrue(me.any { it.has("cookieAuth") } && me.any { it.has("bearerAuth") })
        assertTrue(paths["/api/videos/{id}/progress"]["post"]["responses"].has("409"))
    }

    @Test
    fun `media contract describes partial and empty responses on both routes`() {
        val paths = paths()
        for (base in listOf("/api/videos", "/api/admin/media")) {
            val op = paths["$base/{id}/file"]["get"]
            val ranges = op["parameters"].filter { it["name"].asText().equals("Range", true) }
            assertFalse(op["parameters"].any { it["name"].asText() == "!Range" })
            assertEquals(1, ranges.size)
            assertFalse(ranges.first().path("required").asBoolean())
            val responses = op["responses"]
            for (code in listOf("200", "206")) {
                assertEquals("binary", responses[code]["content"]["video/mp4"]["schema"]["format"].asText())
                assertTrue(responses[code]["headers"].has("Accept-Ranges"))
            }
            for (code in listOf("206", "416")) assertTrue(responses[code]["headers"].has("Content-Range"))
            assertFalse(responses["416"].has("content"))
        }
        val file = Files.createTempFile(files.baseDir, "contract-", ".mp4")
        try {
            Files.writeString(file, "0123456789")
            val id = videos.saveAndFlush(Video(storedFileName = file.fileName.toString(),
                fileHash = files.sha256(file), sizeBytes = 10)).id
            val url = "/api/videos/$id/file"
            mvc.get(url) { header("Range","bytes=2-5") }.andExpect {
                status { isPartialContent() }
                header { string("Content-Range","bytes 2-5/10") }
                header { string("Accept-Ranges","bytes") }
                content { bytes("2345".toByteArray()) }
            }
            mvc.head(url).andExpect {
                status { isOk() }
                header { string("Content-Length","10") }
                content { bytes(byteArrayOf()) }
            }
            mvc.head(url) { header("Range", "bytes=2-5") }.andExpect {
                status { isOk() }
                header { string("Content-Length","10") }
                header { doesNotExist("Content-Range") }
                content { bytes(byteArrayOf()) }
            }
            mvc.get(url) { header("Range","bytes=20-30") }.andExpect {
                status { isEqualTo(416) }
                header { string("Content-Range","bytes */10") }
                content { bytes(byteArrayOf()) }
            }
        } finally { Files.deleteIfExists(file) }
    }
}
