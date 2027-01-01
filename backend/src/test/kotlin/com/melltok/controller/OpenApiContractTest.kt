package com.melltok.controller

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.nio.file.Files
import java.nio.file.Path
import java.nio.charset.StandardCharsets

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiContractTest @Autowired constructor(private val mvc: MockMvc) {
    @Test
    fun `job endpoints are published in the API contract`() {
        val result = mvc.get("/api-docs").andExpect {
            status { isOk() }
            jsonPath("$.info.title") { value("MellTok API") }
            jsonPath("$.paths['/api/admin/videos/ai-jobs/{jobId}'].get.operationId") { value("getVideoAiJob") }
            jsonPath("$.paths['/api/admin/videos/ai-analyze'].post.responses['202']") { exists() }
            jsonPath("$.paths['/api/admin/videos/ai-analyze/retry-failed'].post.responses['202']") { exists() }
            jsonPath("$.paths['/api/admin/videos/{id}/upload-approval'].post.operationId") { value("approveManualUpload") }
            jsonPath("$.components.schemas.VideoPageDto.properties.searchCoverage") { exists() }
            jsonPath("$.paths['/api/auth/avatar'].post.operationId") { value("uploadAvatar") }
            jsonPath("$.paths['/api/auth/avatar'].get.operationId") { value("getAvatar") }
            jsonPath("$.paths['/api/auth/avatar'].delete.operationId") { value("removeAvatar") }
            jsonPath("$.paths['/api/auth/factor/disable'].post.operationId") { value("disableFactor") }
        }.andReturn()
        assertFalse(result.response.contentAsString.contains("/internal/worker"))
        Files.createDirectories(Path.of("build"))
        Files.writeString(Path.of("build/openapi.json"), result.response.getContentAsString(StandardCharsets.UTF_8))
    }
}
