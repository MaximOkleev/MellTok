package com.melltok.controller

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper

@SpringBootTest
@AutoConfigureMockMvc
class BindingErrorsTest @Autowired constructor(private val mvc: MockMvc, private val json: ObjectMapper) {
    @ParameterizedTest
    @ValueSource(strings = ["search?page=bad-value", "search?page=9999999999999", "category",
        "search?page=-1", "search?size=0", "search?size=51", "search?page=2147483647&size=50",
        "search?strict=bad-value", "999999999999999999999", "feed?limit=0"])
    fun `invalid parameters always use the client error envelope`(suffix: String) {
        val response = mvc.get("/api/videos/$suffix").andReturn().response
        checkError(response.status, response.contentAsString)
    }

    @Test
    fun `malformed uuid and malformed json do not serialize conversion exceptions`() {
        val uuid = mvc.post("/api/videos/recommended/page?sessionId=bad-value&page=1").andReturn().response
        checkError(uuid.status, uuid.contentAsString)
        val body = mvc.post("/api/auth/login") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"bad-value","password":"""
        }.andReturn().response
        checkError(body.status, body.contentAsString)
    }

    private fun checkError(status: Int, body: String) {
        assertEquals(400, status)
        val data = json.readTree(body)
        assertEquals("BAD_REQUEST", data["code"].asText())
        assertEquals(status, data["status"].asInt())
        assertTrue(data["message"].asText().isNotBlank())
        assertTrue(data.has("timestamp"))
        assertFalse(listOf("bad-value", "Exception", "java.", "org.springframework", "stackTrace").any(body::contains))
    }
}
