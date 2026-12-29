package com.melltok.service

import com.melltok.dto.AdminAiStatusDto
import com.melltok.repository.RETRYABLE_AI_FAILURE
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate

@Service
class AdminAiStatusService(
    private val jdbc: JdbcTemplate,
    @param:Value("\${importer.url}") private val importerUrl: String,
    @param:Value("\${importer.token}") private val token: String,
    @param:Value("\${search.vision.url:}") private val visionUrl: String
) {
    // The analysis client can wait for 15 minutes. Keep diagnostics responsive during outages.
    internal val client = RestTemplate(SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(500)
        setReadTimeout(3000)
    })

    fun status(): AdminAiStatusDto {
        val ai = health(importerUrl, "/ai/health")
        val clip = health(visionUrl, "/health")
        val available = ai["available"] == true
        val counts = jdbc.queryForMap("""
            select count(*) as total,
                   count(case when coalesce(trim(category), '') in ('', 'Другое') then 1 end) as unknown_count,
                   count(case when ai_status = 'FAILED' then 1 end) as failed,
                   count(case when $RETRYABLE_AI_FAILURE then 1 end) as retryable,
                   count(case when ai_status = 'RUNNING' then 1 end) as running
            from videos where status <> 'DELETED'
        """.trimIndent())
        fun count(key: String) = (counts.getValue(key) as Number).toLong()
        fun metric(key: String) = (clip[key] as? Number)?.toInt() ?: 0
        return AdminAiStatusDto(
            model = (ai["model"] as? String).orEmpty(), available = available,
            error = if (available) null else aiErrorCode(ai["error"] as? String) ?: "importer_unavailable",
            clipReady = clip["ready"] == true, indexed = metric("indexed"), total = metric("total"),
            errors = metric("errors"), lastSyncAt = (clip["lastSyncAt"] as? Number)?.toDouble(),
            unknown = count("unknown_count"), totalVideos = count("total"),
            failed = count("failed"), retryable = count("retryable"), running = count("running")
        )
    }

    private fun health(base: String, path: String): Map<*, *> {
        if (base.isBlank()) return emptyMap<String, Any>()
        val headers = HttpHeaders().apply { set("X-Import-Token", token) }
        return try {
            client.exchange(base.trimEnd('/') + path, HttpMethod.GET, HttpEntity<Void>(headers), Map::class.java)
                .body.orEmpty()
        } catch (_: RestClientException) {
            emptyMap<String, Any>()
        }
    }
}
