package com.melltok.dto

data class DependencyHealthDto(
    val status: String,
    val message: String? = null
)

data class StorageHealthDto(
    val directory: String,
    val usableBytes: Long,
    val totalBytes: Long,
    val configuredMaxBytes: Long,
    val usedBytes: Long,
    val reservedBytes: Long,
    val minFreeBytes: Long,
    val availableBytes: Long,
    val pauseReason: String?,
    val fileCount: Long,
    val databaseVideoCount: Long,
    val orphanFiles: Long,
    val missingFiles: Long
)

data class ObservabilityStatsDto(
    val avgImportSeconds: Double,
    val avgFfmpegSeconds: Double,
    val avgAiSeconds: Double,
    val frequentErrors: List<AdminStatItemDto>,
    val diskFillBytesPerDay: Long,
    val storageExhaustionDate: String?
)

data class SystemDiagnosticsDto(
    val backup: DependencyHealthDto,
    val integrity: DependencyHealthDto,
    val backend: DependencyHealthDto,
    val database: DependencyHealthDto,
    val importer: DependencyHealthDto,
    val ollama: DependencyHealthDto,
    val storage: StorageHealthDto,
    val observability: ObservabilityStatsDto
)
