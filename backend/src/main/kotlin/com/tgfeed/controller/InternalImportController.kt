package com.tgfeed.controller

import com.tgfeed.dto.ImportRunReportRequest
import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.ImportVideoResponse
import com.tgfeed.exception.ForbiddenException
import com.tgfeed.model.ImportRun
import com.tgfeed.repository.ImportRunRepository
import com.tgfeed.service.VideoService
import jakarta.validation.Valid
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.bind.annotation.*
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@RestController
@RequestMapping("/internal")
class InternalImportController(
    private val videoService: VideoService,
    private val importRuns: ImportRunRepository,
    @Value("\${importer.token}") private val importToken: String
) {
    @PostMapping
    fun importVideo(
        @RequestHeader("X-Import-Token", required = false) token: String?,
        @Valid @RequestBody request: ImportVideoRequest
    ): ImportVideoResponse {
        verify(token)
        val result = videoService.importVideo(request)
        return ImportVideoResponse(saved = result.first, video = result.second)
    }

    @PostMapping("/import-runs")
    fun importRun(
        @RequestHeader("X-Import-Token", required = false) token: String?,
        @Valid @RequestBody request: ImportRunReportRequest
    ): Map<String, Any> {
        verify(token)
        val saved = importRuns.save(
            ImportRun(
                mode = request.mode.take(30),
                downloaded = request.downloaded,
                registered = request.registered,
                skipped = request.skipped,
                errors = request.errors,
                previewed = request.previewed
            )
        )
        return mapOf("saved" to true, "id" to saved.id)
    }

    private fun verify(token: String?) {
        val supplied = token.orEmpty().toByteArray(StandardCharsets.UTF_8)
        val expected = importToken.toByteArray(StandardCharsets.UTF_8)
        if (!MessageDigest.isEqual(supplied, expected)) throw ForbiddenException("Invalid import token")
    }
}
