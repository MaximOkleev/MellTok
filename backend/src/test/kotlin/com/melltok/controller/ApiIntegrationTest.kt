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

@SpringBootTest
@AutoConfigureMockMvc
class ApiIntegrationTest @Autowired constructor(
    private val mvc: MockMvc,
    private val objectMapper: ObjectMapper,
    private val users: UserRepository
) {
    @BeforeEach
    fun clean() = users.deleteAll()

    @Test
    fun `unicode password exceeding bcrypt bytes is rejected before saving user`() {
        mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(mapOf("username" to "long-password", "password" to "я".repeat(40)))
        }.andExpect { status { isBadRequest() } }
        assertEquals(0, users.count())
    }

    @Test
    fun `missing token is unauthorized and ordinary user is forbidden`() {
        mvc.get("/api/admin/stats").andExpect { status { isUnauthorized() } }

        val registration = mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"user-one","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        val token = objectMapper.readTree(registration.response.contentAsString)["token"].asText()

        mvc.get("/api/admin/stats") {
            header("Authorization", "Bearer $token")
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
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"swagger-user","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        val token = objectMapper.readTree(registration.response.contentAsString)["token"].asText()

        mvc.get("/api/videos/favorites") {
            header("Authorization", "Bearer $token")
        }.andExpect { status { isOk() } }
        mvc.post("/api/videos/recommended/page") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
            jsonPath("$.page") { value(0) }
            jsonPath("$.sessionId") { isString() }
            jsonPath("$.items") { isArray() }
        }
        mvc.post("/api/videos/recommended/page?page=1") {
            header("Authorization", "Bearer $token")
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `current user endpoint returns authenticated profile`() {
        mvc.get("/api/auth/me").andExpect { status { isUnauthorized() } }

        val registration = mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"current-user","password":"strong-pass-1"}"""
        }.andExpect { status { isOk() } }.andReturn()
        val token = objectMapper.readTree(registration.response.contentAsString)["token"].asText()

        mvc.get("/api/auth/me") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
            jsonPath("$.username") { value("current-user") }
            jsonPath("$.role") { value("USER") }
        }
    }

    @Test
    fun `validation and missing video use correct statuses`() {
        mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"x","password":"short"}"""
        }.andExpect { status { isBadRequest() } }

        mvc.get("/api/videos/999999/file").andExpect { status { isNotFound() } }
    }
}
