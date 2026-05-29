package com.tgfeed.controller

import com.tgfeed.service.AuthService
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.client.RestTemplate

@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val authService: AuthService,
    private val restTemplate: RestTemplate,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${importer.token:change-this-import-token}") private val importToken: String
) {
    @PostMapping(value = ["/telegram/import", "/import/telegram"])
    fun runImport(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?
    ): ResponseEntity<Any> {
        return try {
            authService.requireToken(authorization)
            val headers = HttpHeaders()
            headers.set("X-Import-Token", importToken)
            val response = restTemplate.exchange(
                "${importerUrl.trimEnd('/')}/import",
                HttpMethod.POST,
                HttpEntity<String>(headers),
                String::class.java
            )
            ResponseEntity.status(response.statusCode).body(response.body ?: "{}")
        } catch (e: IllegalArgumentException) {
            ResponseEntity.status(401).body(mapOf("error" to (e.message ?: "Unauthorized")))
        } catch (e: Exception) {
            ResponseEntity.status(500).body(mapOf("error" to (e.message ?: "Importer failed")))
        }
    }
}
