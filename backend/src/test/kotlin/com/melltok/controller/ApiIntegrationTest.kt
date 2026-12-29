package com.melltok.controller

import com.fasterxml.jackson.databind.ObjectMapper
import com.melltok.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.delete

@SpringBootTest
@AutoConfigureMockMvc
class ApiIntegrationTest @Autowired constructor(
    private val mvc: MockMvc,
    private val objectMapper: ObjectMapper,
    private val users: UserRepository
) {
    @Test
    fun `cookie login protects writes and clears on logout`() {
        val body = """{"username":"cookie-user","password":"strong-pass-1"}"""
        mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect { status { isForbidden() } }
        mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect { status { isOk() } }
        val login = mvc.post("/api/auth/login") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect { status { isOk() } }.andReturn().response
        assertTrue(!objectMapper.readTree(login.contentAsString).has("token"))
        val session = requireNotNull(login.getCookie("melltok_session"))
        assertTrue(session.isHttpOnly && session.secure && session.maxAge > 0)
        assertEquals("/api", session.path)
        assertTrue(login.getHeader("Set-Cookie")!!.contains("SameSite=Lax"))
        mvc.get("/api/auth/me") {
            cookie(session)
            header("X-MellTok-User", "-1")
        }.andExpect { status { isUnauthorized() } }
        mvc.post("/api/auth/logout") { cookie(session) }.andExpect { status { isForbidden() } }
        mvc.post("/api/auth/logout") {
            cookie(session)
            header("Origin", "https://untrusted.invalid")
            header("X-MellTok-Request", "1")
        }.andExpect { status { isForbidden() } }
        val logout = mvc.post("/api/auth/logout") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isNoContent() } }.andReturn().response
        assertEquals(0, logout.getCookie("melltok_session")!!.maxAge)
        mvc.get("/api/auth/me") { cookie(session) }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/auth/me") {
            header("Authorization", "Bearer ${session.value}")
        }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `cookie sessions are independent and revocation is scoped to the owner`() {
        fun signIn(name: String, path: String, agent: String) = requireNotNull(mvc.post("/api/auth/$path") {
            header("X-MellTok-Request", "1")
            header("User-Agent", agent)
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"$name","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn().response.getCookie("melltok_session"))
        val first = signIn("multi-user", "register", "Chrome/111 Android private-hint")
        val second = signIn("multi-user", "login", "Firefox/111 Linux")
        val other = signIn("third-user", "register", "Unknown")
        val response = mvc.get("/api/auth/sessions") { cookie(first) }.andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
        }.andReturn().response.contentAsString
        assertTrue(first.value != second.value)
        assertTrue(!response.contains(first.value) && !response.contains(second.value) && !response.contains("private-hint"))
        val list = objectMapper.readTree(response)
        assertEquals(2, list.size())
        val current = list.single { it["current"].asBoolean() }
        val target = list.single { !it["current"].asBoolean() }["id"].asText()
        assertTrue(current["device"].asText().contains("Android"))
        mvc.delete("/api/auth/sessions/$target") { cookie(first) }.andExpect { status { isForbidden() } }
        mvc.delete("/api/auth/sessions/$target") {
            cookie(other)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isNotFound() } }
        mvc.delete("/api/auth/sessions/${current["id"].asText()}") {
            cookie(first)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isBadRequest() } }
        mvc.get("/api/auth/me") { cookie(second) }.andExpect { status { isOk() } }
        mvc.delete("/api/auth/sessions/$target") {
            cookie(first)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isNoContent() } }
        mvc.get("/api/auth/me") { cookie(second) }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/auth/me") { cookie(first) }.andExpect { status { isOk() } }
        val third = signIn("multi-user", "login", "Chrome/111 Android")
        mvc.post("/api/auth/logout") {
            cookie(first)
            header("X-MellTok-Request", "1")
            header("X-MellTok-User", "-1")
        }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/auth/me") { cookie(first) }.andExpect { status { isOk() } }
        mvc.post("/api/auth/logout") {
            cookie(first)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isNoContent() } }
        mvc.get("/api/auth/me") { cookie(first) }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/auth/me") { cookie(third) }.andExpect { status { isOk() } }
    }

    @BeforeEach
    fun clean() = users.deleteAll()

    @Test
    fun `learned interests reset requires an authenticated write and preserves selected topics`() {
        val url = "/api/me/interests/reset-learned"
        mvc.post(url) { header("X-MellTok-Request", "1") }.andExpect { status { isUnauthorized() } }
        val session = requireNotNull(mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"reset-user","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn().response.getCookie("melltok_session"))
        mvc.put("/api/me/interests") {
            cookie(session)
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"interests":["Игры"]}"""
        }.andExpect { status { isOk() } }
        mvc.post(url) { cookie(session) }.andExpect { status { isForbidden() } }
        mvc.post(url) {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$[0]") { value("игры") }
        }
        assertTrue(users.findByUsername("reset-user")!!.preferencesResetAt != null)
    }

    @Test
    fun `unicode password exceeding bcrypt bytes is rejected before saving user`() {
        mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(mapOf("username" to "long-password", "password" to "я".repeat(40)))
        }.andExpect { status { isBadRequest() } }
        assertEquals(0, users.count())
    }

    @Test
    fun `missing token is unauthorized and ordinary user is forbidden`() {
        mvc.get("/api/admin/stats").andExpect { status { isUnauthorized() } }

        val registration = mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"user-one","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        assertTrue(!objectMapper.readTree(registration.response.contentAsString).has("token"))
        val session = requireNotNull(registration.response.getCookie("melltok_session"))

        for (path in listOf("/api/admin/ai/status", "/api/admin/ai/queue")) {
            mvc.get(path) { cookie(session) }.andExpect { status { isForbidden() } }
        }
        for (path in listOf("unprocessed", "retry-failed")) {
            mvc.post("/api/admin/videos/ai-analyze/$path") {
                cookie(session)
                header("X-MellTok-Request", "1")
            }.andExpect { status { isForbidden() } }
        }
        mvc.put("/api/admin/ai/queue?paused=true") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isForbidden() } }
        mvc.get("/api/admin/stats") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `openapi exposes bearer authorization and protected endpoints require it`() {
        val docs = mvc.get("/api-docs").andExpect { status { isOk() } }.andReturn()
        val openApi = objectMapper.readTree(docs.response.contentAsString)

        val bearerAuth = openApi["components"]["securitySchemes"]["bearerAuth"]
        assertEquals("http", bearerAuth["type"].asText())
        assertEquals("bearer", bearerAuth["scheme"].asText())
        assertEquals("JWT", bearerAuth["bearerFormat"].asText())
        assertTrue(openApi["security"].any { it.has("bearerAuth") })
        assertTrue(openApi["paths"]["/api/videos/favorites"]["get"]["security"].any { it.has("bearerAuth") })

        mvc.get("/api/videos/favorites").andExpect { status { isUnauthorized() } }
        mvc.post("/api/videos/recommended/page").andExpect { status { isUnauthorized() } }

        val registration = mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"swagger-user","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        assertTrue(!objectMapper.readTree(registration.response.contentAsString).has("token"))
        val session = requireNotNull(registration.response.getCookie("melltok_session"))

        mvc.get("/api/videos/favorites") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isOk() } }
        mvc.post("/api/videos/recommended/page") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$.page") { value(0) }
            jsonPath("$.sessionId") { isString() }
            jsonPath("$.items") { isArray() }
        }
        mvc.post("/api/videos/recommended/page?page=1") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `current user endpoint returns authenticated profile`() {
        mvc.get("/api/auth/me").andExpect { status { isUnauthorized() } }

        val registration = mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"current-user","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        assertTrue(!objectMapper.readTree(registration.response.contentAsString).has("token"))
        val session = requireNotNull(registration.response.getCookie("melltok_session"))

        mvc.get("/api/auth/me") {
            cookie(session)
            header("X-MellTok-Request", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$.username") { value("current-user") }
            jsonPath("$.role") { value("USER") }
        }
    }

    @Test
    fun `validation and missing video use correct statuses`() {
        mvc.post("/api/auth/register") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"x","password":"short"}"""
        }.andExpect { status { isBadRequest() } }

        mvc.get("/api/videos/999999/file").andExpect { status { isNotFound() } }
    }
}
