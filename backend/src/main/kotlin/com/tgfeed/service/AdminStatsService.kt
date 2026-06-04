package com.tgfeed.service

import com.tgfeed.dto.AdminStatsDto
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.repository.UserRepository
import com.tgfeed.repository.VideoFavoriteRepository
import com.tgfeed.repository.VideoLikeRepository
import com.tgfeed.repository.VideoRepository
import com.tgfeed.repository.VideoReportRepository
import com.tgfeed.repository.VideoViewRepository
import org.springframework.stereotype.Service

@Service
class AdminStatsService(
    private val videoRepository: VideoRepository,
    private val userRepository: UserRepository,
    private val videoLikeRepository: VideoLikeRepository,
    private val videoViewRepository: VideoViewRepository,
    private val videoFavoriteRepository: VideoFavoriteRepository,
    private val videoReportRepository: VideoReportRepository
) {
    fun stats(): AdminStatsDto {
        return AdminStatsDto(
            videos = videoRepository.count(),
            users = userRepository.count(),
            views = videoViewRepository.count(),
            likes = videoLikeRepository.count(),
            favorites = videoFavoriteRepository.count(),
            reports = videoReportRepository.countByStatus(VideoReportStatus.OPEN)
        )
    }
}
