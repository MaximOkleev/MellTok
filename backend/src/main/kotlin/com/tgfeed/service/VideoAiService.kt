package com.tgfeed.service

import com.tgfeed.exception.ExternalServiceException
import com.tgfeed.model.User
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate
import java.util.concurrent.TimeUnit

@Service
class VideoAiService(
    private val states: VideoAiStateService,
    private val mapper: VideoMapperService,
    private val restTemplate: RestTemplate,
    private val registry: MeterRegistry,
    @param:Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @param:Value("\${importer.token:}") private val importToken: String
) {
    fun analyzeVideos(videoIds: List<Long>, user: User, reprocess: Boolean = false): Map<String, Any> {
        val targets = states.start(videoIds)
        if (targets.isEmpty()) return mapOf("status" to "empty", "updated" to 0, "videos" to emptyList<Any>())
        val ids = targets.map { it.id }
        val endpoint = if (reprocess) "/reprocess-existing" else "/analyze-existing"
        val completion = try {
            val started = System.nanoTime()
            val response = try {
                restTemplate.postForObject(
                    "${importerUrl.trimEnd('/')}$endpoint",
                    HttpEntity(mapOf("videos" to targets.map(::payload)), headers()),
                    Map::class.java
                ) ?: emptyMap<Any, Any>()
            } finally {
                registry.timer("ai_analysis_seconds", "endpoint", endpoint.removePrefix("/"))
                    .record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
            }
            val results = (response["videos"] as? List<*>).orEmpty().mapNotNull(::parseResult)
            states.complete(ids, results)
        } catch (e: Exception) {
            runCatching { states.fail(ids, e.message ?: e.javaClass.simpleName) }
                .onFailure { failure -> logger.error("Could not persist failed AI processing state for videos {}", ids, failure) }
            throw ExternalServiceException("AI processing failed")
        }
        return mapOf(
            "status" to "analyzed",
            "updated" to completion.updated,
            "videos" to mapper.toDtos(completion.videos, user)
        )
    }

    fun reprocess(videoId: Long, user: User): Map<String, Any> = analyzeVideos(listOf(videoId), user, true)

    private fun payload(target: VideoAiTarget): Map<String, Any?> = mapOf(
        "id" to target.id,
        "telegramMessageId" to target.telegramMessageId,
        "storedFileName" to target.storedFileName,
        "previewFileName" to target.previewFileName,
        "thumbnailSheetFileName" to target.thumbnailSheetFileName
    )

    private fun parseResult(raw: Any?): VideoAiResult? {
        val item = raw as? Map<*, *> ?: return null
        val id = (item["id"] as? Number)?.toLong() ?: return null
        return VideoAiResult(
            id = id,
            category = item["category"]?.toString(),
            tags = item["tags"]?.toString(),
            confidence = (item["confidence"] as? Number)?.toDouble(),
            previewFileName = item["previewFileName"]?.toString(),
            thumbnailSheetFileName = item["thumbnailSheetFileName"]?.toString(),
            durationSec = (item["durationSec"] as? Number)?.toInt()
        )
    }

    private fun headers() = HttpHeaders().apply {
        contentType = MediaType.APPLICATION_JSON
        set("X-Import-Token", importToken)
    }

    private companion object {
        val logger = LoggerFactory.getLogger(VideoAiService::class.java)
    }
}
