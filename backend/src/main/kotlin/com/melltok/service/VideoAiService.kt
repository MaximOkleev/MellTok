package com.melltok.service

import com.melltok.exception.ExternalServiceException
import com.melltok.model.User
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
) : VideoAiExecutor {
    fun analyzeVideos(videoIds: List<Long>, user: User, reprocess: Boolean = false): Map<String, Any> {
        val completion = process(videoIds, reprocess)
        return mapOf(
            "status" to if (completion.videos.isEmpty()) "empty" else "analyzed",
            "updated" to completion.updated,
            "videos" to mapper.toDtos(completion.videos, user)
        )
    }

    fun process(videoIds: List<Long>, reprocess: Boolean = false): VideoAiCompletion {
        val targets = states.start(videoIds)
        if (targets.isEmpty()) return VideoAiCompletion(emptyList(), 0)
        val ids = targets.map { it.id }
        return try {
            states.complete(ids, analyzeTargets(targets, reprocess))
        } catch (e: Exception) {
            runCatching { states.fail(ids, "analysis_failed") }
                .onFailure { failure -> logger.error("Could not persist failed AI processing state for videos {}", ids, failure) }
            throw ExternalServiceException("AI processing failed")
        }
    }

    override fun analyzeTargets(targets: List<VideoAiTarget>, reprocess: Boolean): List<VideoAiResult> {
        // The slow path may wait for a local VLM per clip. Bound each HTTP call independently.
        return targets.chunked(4).flatMap { batch ->
            val ids = batch.map { it.id }.toSet()
            val results = if (batch.any { it.reviewRequired }) batch.flatMap { analyzeBatch(listOf(it), reprocess) }
                else analyzeBatch(batch, reprocess)
            results.filter { it.id in ids }
        }
    }

    private fun analyzeBatch(targets: List<VideoAiTarget>, reprocess: Boolean): List<VideoAiResult> {
        val endpoint = if (reprocess) "/reprocess-existing" else "/analyze-existing"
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
        return (response["videos"] as? List<*>).orEmpty().mapNotNull(::parseResult)
    }

    fun reprocess(videoId: Long, user: User): Map<String, Any> = analyzeVideos(listOf(videoId), user, true)

    private fun payload(target: VideoAiTarget): Map<String, Any?> = mapOf(
        "id" to target.id,
        "telegramMessageId" to target.telegramMessageId,
        "storedFileName" to target.storedFileName,
        "previewFileName" to target.previewFileName,
        "thumbnailSheetFileName" to target.thumbnailSheetFileName
    ) + if (target.reviewRequired) mapOf("reviewRequired" to true) else emptyMap()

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
            durationSec = (item["durationSec"] as? Number)?.toInt(),
            aiStatus = item["aiStatus"] as? String,
            aiError = item["aiError"] as? String,
            contentReview = (item["contentReview"] as? String)?.takeIf { it in reviewCodes }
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
