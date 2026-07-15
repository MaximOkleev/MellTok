package com.tgfeed.service

import com.tgfeed.dto.*
import com.tgfeed.repository.VideoRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.client.RestTemplate
import java.nio.file.Files

@Service
class SystemDiagnosticsService(
    private val jdbcTemplate: JdbcTemplate,
    private val videos: VideoRepository,
    private val files: VideoFileService,
    private val restTemplate: RestTemplate,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${ollama.url:http://host.docker.internal:11434}") private val ollamaUrl: String,
    @Value("\${app.max-storage-bytes:0}") private val maxStorageBytes: Long
) {
    fun diagnostics(): SystemDiagnosticsDto {
        val database = runCatching { jdbcTemplate.queryForObject("select 1", Int::class.java) }
            .fold(
                onSuccess = { DependencyHealthDto(if (it == 1) "UP" else "DEGRADED") },
                onFailure = { DependencyHealthDto("DOWN", it.javaClass.simpleName) }
            )
        val importer = health("${importerUrl.trimEnd('/')}/health")
        val ollama = health("${ollamaUrl.trimEnd('/')}/api/tags")
        return SystemDiagnosticsDto(
            backend = DependencyHealthDto("UP"),
            database = database,
            importer = importer,
            ollama = ollama,
            storage = storage()
        )
    }

    private fun health(url: String): DependencyHealthDto = runCatching {
        restTemplate.getForEntity(url, String::class.java)
    }.fold(
        onSuccess = { DependencyHealthDto(if (it.statusCode.is2xxSuccessful) "UP" else "DEGRADED") },
        onFailure = { DependencyHealthDto("DOWN", it.javaClass.simpleName) }
    )

    private fun storage(): StorageHealthDto {
        val fileStore = Files.getFileStore(files.baseDir)
        val records = videos.storageRecords()
        val referenced = records.flatMap { listOfNotNull(it.storedFileName, it.previewFileName) }.toSet()
        val physical = Files.list(files.baseDir).use { stream ->
            stream.filter { Files.isRegularFile(it) && !it.fileName.toString().startsWith('.') }
                .map { it.fileName.toString() }.toList().toSet()
        }
        return StorageHealthDto(
            directory = files.baseDir.toString(),
            usableBytes = fileStore.usableSpace,
            totalBytes = fileStore.totalSpace,
            configuredMaxBytes = maxStorageBytes,
            fileCount = physical.size.toLong(),
            databaseVideoCount = records.size.toLong(),
            orphanFiles = (physical - referenced).size.toLong(),
            missingFiles = records.count { it.storedFileName !in physical }.toLong()
        )
    }
}
