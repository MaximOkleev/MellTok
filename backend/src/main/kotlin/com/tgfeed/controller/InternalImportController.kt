package com.tgfeed.controller

import com.tgfeed.dto.ImportRunReportRequest
import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.ImportVideoResponse
import com.tgfeed.exception.ForbiddenException
import com.tgfeed.model.ImportRun
import com.tgfeed.repository.ImportRunRepository
import com.tgfeed.service.VideoService
import io.micrometer.core.instrument.MeterRegistry
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.bind.annotation.*
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Tag(name = "Administration")
@RestController
@RequestMapping("/internal")
class InternalImportController(
    private val videoService: VideoService,
    private val importRuns: ImportRunRepository,
    private val registry: MeterRegistry,
    @Value("\${importer.token}") private val importToken: String
) {
    @Operation(summary = "Импортировать видео из внешнего importer", operationId = "importVideo")
    @PostMapping
    fun importVideo(
        @RequestHeader("X-Import-Token", required = false) token: String?,
        @Valid @RequestBody request: ImportVideoRequest
    ): ImportVideoResponse {
        verify(token)
        val started = System.nanoTime()
        val result = try {
            videoService.importVideo(request)
        } finally {
            registry.timer("import_video_seconds").record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        }
        return ImportVideoResponse(saved = result.first, video = result.second)
    }

    @Operation(summary = "Сохранить отчёт о запуске importer", operationId = "saveImportRun")
    @PostMapping("/import-runs")
    fun importRun(
        @RequestHeader("X-Import-Token", required = false) token: String?,
        @Valid @RequestBody request: ImportRunReportRequest
    ): Map<String, Any> {
        verify(token)
        registry.counter("import_jobs_total", "source", "importer", "mode", request.mode.take(30)).increment()
        if (request.errors > 0) {
            registry.counter("import_jobs_failed", "source", "importer", "mode", request.mode.take(30)).increment(request.errors.toDouble())
        }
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
