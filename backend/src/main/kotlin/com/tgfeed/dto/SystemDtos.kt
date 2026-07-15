package com.tgfeed.dto

data class DependencyHealthDto(
    val status: String,
    val message: String? = null
)

data class StorageHealthDto(
    val directory: String,
    val usableBytes: Long,
    val totalBytes: Long,
    val configuredMaxBytes: Long,
    val fileCount: Long,
    val databaseVideoCount: Long,
    val orphanFiles: Long,
    val missingFiles: Long
)

data class SystemDiagnosticsDto(
    val backend: DependencyHealthDto,
    val database: DependencyHealthDto,
    val importer: DependencyHealthDto,
    val ollama: DependencyHealthDto,
    val storage: StorageHealthDto
)
