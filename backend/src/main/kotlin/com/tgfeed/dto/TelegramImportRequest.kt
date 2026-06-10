package com.tgfeed.dto

data class TelegramImportRequest(
    val limit: Int? = 20,
    val mode: String? = "incremental"
)
