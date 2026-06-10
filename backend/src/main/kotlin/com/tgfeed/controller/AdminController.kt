package com.tgfeed.controller

import com.tgfeed.dto.TelegramImportRequest
import com.tgfeed.service.AuthService
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.client.RestTemplate

@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val authService: AuthService,
    private val restTemplate: RestTemplate,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${importer.token:change-this-import-token}") private val importToken: String
) {

    @GetMapping("/import/telegram/health")
    fun telegramHealth(
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)

            val response = restTemplate.getForObject(
                "${importerUrl.trimEnd('/')}/health",
                Map::class.java
            ) ?: emptyMap<String, Any>()

            ResponseEntity.ok(response)

        } catch (e: Exception) {
            ResponseEntity.status(500)
                .body(mapOf("error" to (e.message ?: "Importer health failed")))
        }
    }

    @PostMapping(value = ["/telegram/import", "/import/telegram"])
    fun runImport(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody(required = false) request: TelegramImportRequest?
    ): ResponseEntity<Any> {
        return try {
            authService.requireAdmin(authorization)

            val headers = HttpHeaders()
            headers.contentType = MediaType.APPLICATION_JSON
            headers.set("X-Import-Token", importToken)

            val body = mapOf(
                "limit" to (request?.limit ?: 20),
                "mode" to (request?.mode ?: "incremental")
            )

            val response = restTemplate.exchange(
                "${importerUrl.trimEnd('/')}/import",
                HttpMethod.POST,
                HttpEntity(body, headers),
                Map::class.java
            )

            ResponseEntity.ok(response.body)

        } catch (e: Exception) {
            ResponseEntity.status(500)
                .body(mapOf("error" to (e.message ?: "Importer failed")))
        }
    }
}