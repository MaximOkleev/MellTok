package com.melltok.dto

import io.swagger.v3.oas.annotations.media.Schema

data class AdminAiStatusDto(
    val model: String,
    val available: Boolean,
    @field:Schema(nullable = true)
    val error: String?,
    val clipReady: Boolean,
    val indexed: Int,
    val total: Int,
    val errors: Int,
    @field:Schema(nullable = true, description = "Последняя синхронизация индекса в секундах Unix")
    val lastSyncAt: Double?,
    val unknown: Long,
    val totalVideos: Long,
    val failed: Long,
    val retryable: Long,
    val running: Long
)
