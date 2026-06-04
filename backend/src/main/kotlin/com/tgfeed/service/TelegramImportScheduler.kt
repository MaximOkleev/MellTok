package com.tgfeed.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

@Service
class TelegramImportScheduler(
    private val restTemplate: RestTemplate,
    @Value("\${IMPORTER_URL:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${IMPORT_TOKEN:dev-import-token}") private val importToken: String,
    @Value("\${AUTO_IMPORT_ENABLED:false}") private val autoImportEnabled: Boolean
) {
    private val running = AtomicBoolean(false)

    @Volatile
    var lastStatus: String = "never"

    @Volatile
    var lastRunAt: Instant? = null

    @Scheduled(fixedDelayString = "\${AUTO_IMPORT_DELAY_MS:600000}")
    fun scheduledImport() {
        if (!autoImportEnabled) return
        if (!running.compareAndSet(false, true)) return

        try {
            lastRunAt = Instant.now()

            val headers = HttpHeaders()
            headers.contentType = MediaType.APPLICATION_JSON
            headers.set("X-Import-Token", importToken)

            val payload = mapOf(
                "limit" to 20,
                "mode" to "incremental"
            )

            val result = restTemplate.postForObject(
                "${importerUrl.trimEnd('/')}/import/scheduled",
                HttpEntity(payload, headers),
                String::class.java
            )

            lastStatus = result ?: "ok"
        } catch (e: Exception) {
            lastStatus = "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            running.set(false)
        }
    }
}
