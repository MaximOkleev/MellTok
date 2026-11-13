package com.melltok.dto

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern

data class TelegramImportRequest(
    @field:Min(1)
    @field:Max(5000)
    val limit: Int? = 20,
    @field:Pattern(regexp = "incremental|full")
    val mode: String? = "incremental"
)
