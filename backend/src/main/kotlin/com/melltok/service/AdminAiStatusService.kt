package com.melltok.service

import com.melltok.dto.AdminAiStatusDto
import com.melltok.dto.AdminAiQueueDto
import com.melltok.repository.UNPROCESSED_AI
import java.time.Instant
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
    @param:Value("\${search.vision.url:}") private val visionUrl: String,
    @param:Value("\${ai.jobs.remote-lease-seconds:90}") private val leaseSeconds: Long = 90,
    @param:Value("\${search.vision.mode:auto}") private val searchMode: String = "auto"
) {
    // The analysis client can wait for 15 minutes. Keep diagnostics responsive during outages.
    internal val client = RestTemplate(SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(500)
        setReadTimeout(3000)
    })

    fun status(): AdminAiStatusDto {
        val ai = health(importerUrl, "/ai/health")
        val clip = if (searchMode.equals("metadata", true)) emptyMap<String, Any>() else health(visionUrl, "/health")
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

    // Poll separately from importer/CLIP probes so a sleeping laptop cannot slow the admin panel.
    fun queue(): AdminAiQueueDto {
        val counts = jdbc.queryForMap("""
            select count(case when $UNPROCESSED_AI then 1 end) as unprocessed,
                   count(case when ai_status = 'READY' then 1 end) as ready,
                   count(case when ai_status = 'UNKNOWN' then 1 end) as unknown_count,
                   count(case when ai_status = 'FAILED' then 1 end) as failed,
                   count(case when $RETRYABLE_AI_FAILURE then 1 end) as model_failures,
                   count(case when $RETRYABLE_AI_FAILURE and not exists (
                       select 1 from video_ai_job_items i join video_ai_jobs j on j.id = i.job_id
                       where i.video_id = videos.id and j.status in ('QUEUED','PROCESSING')
                   ) then 1 end) as retryable,
                   count(case when ai_status = 'FAILED' and upper(ai_error) in
                        ('MEDIA_INVALID','FRAMES_UNAVAILABLE','STORAGE_QUOTA','STORAGE_DISK_RESERVE',
                         'FILE_NOT_FOUND','MEDIA_MISSING','FILE_MISSING') then 1 end) as file_failures
            from videos where status <> 'DELETED'
        """.trimIndent())
        fun count(key: String) = (counts.getValue(key) as Number).toLong()
        val active = jdbc.queryForMap("""
            select count(case when i.status = 'PENDING' then 1 end) as waiting,
                   count(case when i.status = 'RUNNING' then 1 end) as running
            from video_ai_jobs j join video_ai_job_items i on j.id = i.job_id
            where j.status in ('QUEUED','PROCESSING')
        """.trimIndent())
        // One click may span many jobs. Follow the oldest active batch, then the last finished one.
        val batch = jdbc.queryForMap("""
            select count(*) as total,
                   count(case when status not in ('PENDING','RUNNING') then 1 end) as done,
                   max(case when error_rank = 1 then error end) as reason
            from (
                select i.status, i.error, row_number() over (
                    order by case when i.error is null then 2 when i.status in ('PENDING','RUNNING') then 0 else 1 end,
                             i.changed_at desc nulls last, i.id desc
                ) as error_rank
                from video_ai_jobs j join video_ai_job_items i on j.id = i.job_id
                where coalesce(j.batch_id, j.id) = (
                    select coalesce(batch_id, id) from video_ai_jobs
                    order by case when status in ('QUEUED','PROCESSING') then created_at end asc nulls last,
                             updated_at desc, id limit 1
                )
            ) batch
        """.trimIndent())
        val worker = jdbc.query("""
            select last_seen_at, worker_version, model_available from video_ai_remote_workers
            order by last_seen_at desc limit 1
        """.trimIndent(), { row, _ -> Triple(row.getTimestamp(1).toInstant(), row.getString(2),
            row.getObject(3) as Boolean?) }).firstOrNull()
        val error = aiErrorCode(batch["reason"] as? String)?.uppercase()
        return AdminAiQueueDto(
            paused = jdbc.queryForObject("select paused from video_ai_queue_control where id = 1", Boolean::class.java) == true,
            unprocessed = count("unprocessed"), waiting = (active.getValue("waiting") as Number).toLong(),
            running = (active.getValue("running") as Number).toLong(), ready = count("ready"),
            unknown = count("unknown_count"), modelFailures = count("model_failures"),
            fileFailures = count("file_failures"), otherFailures = count("failed") - count("model_failures") - count("file_failures"),
            retryable = count("retryable"), batchTotal = (batch.getValue("total") as Number).toLong(),
            batchDone = (batch.getValue("done") as Number).toLong(), lastError = error,
            lastSeenAt = worker?.first, online = worker?.first?.isAfter(Instant.now().minusSeconds(leaseSeconds.coerceIn(5, 600))) == true,
            workerVersion = worker?.second, modelAvailable = worker?.third
        )
    }

    private fun health(base: String, path: String): Map<*, *> {
        if (base.isBlank()) return emptyMap<String, Any>()
        val headers = HttpHeaders().apply { if (path == "/ai/health") set("X-Import-Token", token) }
        return try {
            client.exchange(base.trimEnd('/') + path, HttpMethod.GET, HttpEntity<Void>(headers), Map::class.java)
                .body.orEmpty()
        } catch (_: RestClientException) {
            emptyMap<String, Any>()
        }
    }
}
