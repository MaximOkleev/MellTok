package com.tgfeed.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate

@Service
class ScheduledImportService(
    private val restTemplate: RestTemplate,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${importer.token:change-this-import-token}") private val importToken: String
) {
    @Scheduled(fixedDelayString = "\${import.schedule.delay-ms:3600000}")
    fun importIncremental() {
        val headers = HttpHeaders()
        headers.set("X-Import-Token", importToken)

        runCatching {
            restTemplate.exchange(
                "${importerUrl.trimEnd('/')}/import/scheduled",
                HttpMethod.POST,
                HttpEntity(null, headers),
                String::class.java
            )
        }.onSuccess {
            println("Scheduled Telegram import finished: ${it.body}")
        }.onFailure {
            println("Scheduled Telegram import failed: ${it.message}")
        }
    }
}