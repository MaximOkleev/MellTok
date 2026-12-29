package com.melltok.controller

import com.melltok.dto.TelegramImportRequest
import com.melltok.dto.AdminAiQueueDto
import com.melltok.dto.AdminAiStatusDto
import com.melltok.service.AiQueueControl
import com.melltok.service.AdminAiStatusService
import com.melltok.exception.ExternalServiceException
import com.melltok.model.ImportRun
import com.melltok.repository.ImportRunRepository
import com.melltok.service.AuthService
import io.micrometer.core.instrument.MeterRegistry
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.*
import org.springframework.web.bind.annotation.*
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate
import java.util.concurrent.TimeUnit

@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val authService: AuthService,
    private val ai: AdminAiStatusService,
    private val control: AiQueueControl,
    private val restTemplate: RestTemplate,
    private val importRuns: ImportRunRepository,
    private val registry: MeterRegistry,
    @Value("\${importer.url}") private val importerUrl: String,
    @Value("\${importer.token}") private val importToken: String
) {
    @Operation(summary = "Проверить модель, разметку и индекс видео", operationId = "getAdminAiStatus")
    @GetMapping("/ai/status")
    fun aiStatus(@RequestHeader("Authorization", required = false) authorization: String?): AdminAiStatusDto {
        authService.requireAdmin(authorization)
        return ai.status()
    }

    @Operation(summary = "Прогресс очереди и связь с обработчиком", operationId = "getAiQueue")
    @GetMapping("/ai/queue")
    fun queue(@RequestHeader("Authorization", required = false) authorization: String?): AdminAiQueueDto {
        authService.requireAdmin(authorization)
        return ai.queue()
    }

    @Operation(summary = "Приостановить или возобновить выдачу заданий", operationId = "setAiQueuePaused")
    @PutMapping("/ai/queue")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun pause(@RequestHeader("Authorization", required = false) authorization: String?, @RequestParam paused: Boolean) {
        authService.requireAdmin(authorization)
        control.setPaused(paused)
    }

    @Operation(summary = "Проверить состояние Telegram importer", operationId = "getTelegramImporterHealth")
    @GetMapping("/import/telegram/health")
    fun telegramHealth(@RequestHeader("Authorization", required = false) authorization: String?): Map<*, *> {
        authService.requireAdmin(authorization)
        return external("Importer health check failed") {
            restTemplate.getForObject("${importerUrl.trimEnd('/')}/health", Map::class.java) ?: emptyMap<String, Any>()
        }
    }

    @Operation(summary = "Запустить импорт из Telegram", operationId = "runTelegramImport")
    @PostMapping(value = ["/telegram/import", "/import/telegram"])
    fun runImport(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @Valid @RequestBody(required = false) request: TelegramImportRequest?
    ): Map<*, *> {
        authService.requireAdmin(authorization)
        val mode = request?.mode ?: "incremental"
        val started = System.nanoTime()
        val response = try {
            registry.counter("import_jobs_total", "source", "admin", "mode", mode).increment()
            external("Telegram import failed") {
                restTemplate.exchange(
                    "${importerUrl.trimEnd('/')}/import",
                    HttpMethod.POST,
                    HttpEntity(
                        mapOf("limit" to (request?.limit ?: 20), "mode" to mode),
                        HttpHeaders().apply {
                            contentType = MediaType.APPLICATION_JSON
                            set("X-Import-Token", importToken)
                        }
                    ),
                    Map::class.java
                ).body ?: emptyMap<String, Any>()
            }
        } catch (e: RuntimeException) {
            registry.counter("import_jobs_failed", "source", "admin", "mode", mode).increment()
            throw e
        } finally {
            registry.timer("import_job_seconds", "source", "admin", "mode", mode)
                .record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        }
        if (response["status"] == "busy") return response
        importRuns.save(
            ImportRun(
                mode = mode,
                downloaded = response.number("downloaded"),
                registered = response.number("registered", "imported"),
                skipped = response.number("skipped", "duplicates"),
                errors = response.number("errors"),
                previewed = response.number("previewed")
            )
        )
        return response
    }

    private fun Map<*, *>.number(vararg names: String): Int =
        names.firstNotNullOfOrNull { (this[it] as? Number)?.toInt() } ?: 0

    private fun <T> external(message: String, block: () -> T): T = try {
        if (importerUrl.isBlank()) throw ExternalServiceException("Telegram importer is disabled")
        block()
    } catch (_: RestClientException) {
        throw ExternalServiceException(message)
    }
}
