package com.tgfeed.dto

data class AdminStatsDto(
    val videos: Long,
    val users: Long,
    val views: Long,
    val likes: Long,
    val favorites: Long,
    val reports: Long
)