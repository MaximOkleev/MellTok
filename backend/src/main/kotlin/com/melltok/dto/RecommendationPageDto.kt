package com.melltok.dto

import java.util.UUID

data class RecommendationPageDto(
    val items: List<VideoDto>,
    val sessionId: UUID,
    val page: Int,
    val hasMore: Boolean
)
