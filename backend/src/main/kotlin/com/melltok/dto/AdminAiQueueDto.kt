package com.melltok.dto

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

data class AdminAiQueueDto(
    val paused: Boolean,
    val unprocessed: Long,
    val waiting: Long,
    val running: Long,
    val ready: Long,
    val unknown: Long,
    val modelFailures: Long,
    val fileFailures: Long,
    val otherFailures: Long,
    val retryable: Long,
    val batchTotal: Long,
    val batchDone: Long,
    @field:Schema(nullable = true) val lastError: String?,
    @field:Schema(nullable = true) val lastSeenAt: Instant?,
    val online: Boolean,
    @field:Schema(nullable = true) val workerVersion: String?,
    @field:Schema(nullable = true) val modelAvailable: Boolean?
)
