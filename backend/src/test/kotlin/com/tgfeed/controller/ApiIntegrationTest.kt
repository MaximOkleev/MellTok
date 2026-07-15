package com.tgfeed.controller

import com.fasterxml.jackson.databind.ObjectMapper
import com.tgfeed.repository.UserRepository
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
    fun `validation and missing video use correct statuses`() {
        mvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"x","password":"short"}"""
        }.andExpect { status { isBadRequest() } }

        mvc.get("/api/videos/999999/file").andExpect { status { isNotFound() } }
    }
}
