package com.tgfeed.dto

data class AdminVideoReportDto(
    val id: Long,
    val videoId: Long,
    val userId: Long,
    val reason: String,
    val status: String,
    val createdAt: String,
    val videoCaption: String?,
    val videoPreviewUrl: String?,
    val videoCategory: String?,
    val videoTags: String?,
    val resolution: String?,
    val resolvedAt: String?,
    val reasonCounts: Map<String, Long>
)
