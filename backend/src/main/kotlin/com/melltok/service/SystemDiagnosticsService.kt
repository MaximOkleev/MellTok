package com.melltok.service

import com.melltok.dto.*
import com.melltok.repository.ImportRunRepository
import com.melltok.repository.VideoRepository
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

@Service
class SystemDiagnosticsService(
    private val jdbcTemplate: JdbcTemplate,
    private val videos: VideoRepository,
    private val imports: ImportRunRepository,
    private val files: VideoFileService,
    private val restTemplate: RestTemplate,
    private val registry: MeterRegistry,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${ollama.url:http://host.docker.internal:11434}") private val ollamaUrl: String
) {
    fun diagnostics(): SystemDiagnosticsDto {
        val databaseStarted = System.nanoTime()
        val database = runCatching { jdbcTemplate.queryForObject("select 1", Int::class.java) }
            .fold(
                onSuccess = { DependencyHealthDto(if (it == 1) "UP" else "DEGRADED") },
                onFailure = { DependencyHealthDto("DOWN", it.javaClass.simpleName) }
            )
        registry.timer("database_query_seconds", "operation", "health_check")
            .record(System.nanoTime() - databaseStarted, TimeUnit.NANOSECONDS)
        val importer = optionalHealth(importerUrl, "/health")
        val ollama = optionalHealth(ollamaUrl, "/api/tags")
        val storage = storage()
        return SystemDiagnosticsDto(
            backup = maintenance("backup"),
            integrity = maintenance("integrity"),
            backend = DependencyHealthDto("UP"),
            database = database,
            importer = importer,
            ollama = ollama,
            storage = storage,
            observability = observability(storage)
        )
    }

    private fun maintenance(name: String): DependencyHealthDto = runCatching {
        val state = Properties()
        Files.newBufferedReader(Path.of("/maintenance", "$name.properties")).use { state.load(it) }
        val success = state.getProperty("success")?.takeIf { it.isNotBlank() }?.let(Instant::parse)
        val failure = state.getProperty("error").orEmpty()
        val status = when {
            failure.isNotBlank() -> "DOWN"
            success == null || success.isBefore(Instant.now().minus(26, ChronoUnit.HOURS)) -> "STALE"
            else -> "UP"
        }
        val message = listOfNotNull(success?.let { "Последний успех $it" },
            failure.ifBlank { null }, state.getProperty("details")?.ifBlank { null }).joinToString(" · ")
        DependencyHealthDto(status, message)
    }.getOrElse { DependencyHealthDto("UNKNOWN", "Нет отчёта. Проверьте расписание.") }

    private fun optionalHealth(base: String, path: String): DependencyHealthDto =
        if (base.isBlank()) DependencyHealthDto("DISABLED", "Не настроено в этом режиме")
        else health(base.trimEnd('/') + path)

    private fun health(url: String): DependencyHealthDto = runCatching {
        restTemplate.getForEntity(url, String::class.java)
    }.fold(
        onSuccess = { DependencyHealthDto(if (it.statusCode.is2xxSuccessful) "UP" else "DEGRADED") },
        onFailure = { DependencyHealthDto("DOWN", it.javaClass.simpleName) }
    )

    private fun storage(): StorageHealthDto {
        val capacity = files.capacity.status()
        val fileStore = Files.getFileStore(files.baseDir)
        registry.gauge("storage_free_bytes", fileStore.usableSpace.toDouble())
        val records = videos.storageRecords()
        val referenced = records.flatMap { listOfNotNull(it.storedFileName, it.previewFileName, it.thumbnailSheetFileName) }.toSet()
        val physical = Files.list(files.baseDir).use { stream ->
            stream.filter { Files.isRegularFile(it) && !it.fileName.toString().startsWith('.') }
                .map { it.fileName.toString() }.toList().toSet()
        }
        return StorageHealthDto(
            directory = files.baseDir.toString(),
            usableBytes = capacity.freeBytes,
            totalBytes = fileStore.totalSpace,
            configuredMaxBytes = capacity.quota,
            usedBytes = capacity.usedBytes,
            reservedBytes = capacity.reservedBytes,
            minFreeBytes = capacity.minFreeBytes,
            availableBytes = capacity.availableBytes,
            pauseReason = capacity.pauseReason,
            fileCount = physical.size.toLong(),
            databaseVideoCount = records.size.toLong(),
            orphanFiles = (physical - referenced).size.toLong(),
            missingFiles = records.count { it.storedFileName !in physical }.toLong()
        )
    }

    private fun observability(storage: StorageHealthDto): ObservabilityStatsDto {
        val diskFillBytesPerDay = diskFillBytesPerDay()
        return ObservabilityStatsDto(
            avgImportSeconds = timerMeanSeconds("import_job_seconds"),
            avgFfmpegSeconds = importerMetricMeanSeconds("ffmpeg_processing_seconds")
                ?: timerMeanSeconds("ffmpeg_processing_seconds"),
            avgAiSeconds = importerMetricMeanSeconds("ai_analysis_seconds")
                ?: timerMeanSeconds("ai_analysis_seconds"),
            frequentErrors = registry.find("http_errors_total").counters()
                .map { counter ->
                    val method = counter.id.getTag("method") ?: "?"
                    val status = counter.id.getTag("status") ?: "unknown"
                    AdminStatItemDto("$method $status", counter.count().toLong())
                }
                .sortedByDescending { it.total }
                .take(8),
            diskFillBytesPerDay = diskFillBytesPerDay,
            storageExhaustionDate = estimateExhaustionDate(storage, diskFillBytesPerDay)
        )
    }

    private fun timerMeanSeconds(name: String): Double =
        registry.find(name).timers().takeIf { it.isNotEmpty() }
            ?.map { it.mean(TimeUnit.SECONDS) }
            ?.average()
            ?.takeIf { it.isFinite() }
            ?: 0.0

    private fun importerMetricMeanSeconds(name: String): Double? {
        if (importerUrl.isBlank()) return null
        val body = runCatching {
            restTemplate.getForObject("${importerUrl.trimEnd('/')}/metrics", String::class.java)
        }.getOrNull() ?: return null
        val sum = prometheusValues(body, "${name}_sum").sum()
        val count = prometheusValues(body, "${name}_count").sum()
        return if (count > 0) sum / count else null
    }

    private fun prometheusValues(body: String, metric: String): List<Double> =
        body.lineSequence()
            .filter { it.startsWith(metric) }
            .mapNotNull { it.substringAfterLast(' ', "").toDoubleOrNull() }
            .toList()

    private fun diskFillBytesPerDay(): Long {
        val oldestImport = imports.findAll().minOfOrNull { it.createdAt } ?: return 0
        val days = ChronoUnit.DAYS.between(oldestImport, Instant.now()).coerceAtLeast(1)
        val records = videos.storageRecords()
        val bytes = records.sumOf { record ->
            listOfNotNull(record.storedFileName, record.previewFileName, record.thumbnailSheetFileName).sumOf { name ->
                runCatching { Files.size(files.resolveExisting(name)) }.getOrDefault(0L)
            }
        }
        return (bytes / days).coerceAtLeast(0)
    }

    private fun estimateExhaustionDate(storage: StorageHealthDto, bytesPerDay: Long): String? {
        if (bytesPerDay <= 0) return null
        val remaining = storage.availableBytes
        if (remaining <= 0) return LocalDate.now(ZoneOffset.UTC).toString()
        val days = (remaining / bytesPerDay).coerceAtLeast(1)
        return LocalDate.now(ZoneOffset.UTC).plusDays(days).toString()
    }
}
