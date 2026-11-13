package com.melltok.service

import com.melltok.repository.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UserDataService(
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val progress: VideoProgressRepository,
    private val hidden: HiddenVideoRepository,
    private val preferences: UserPreferenceRepository,
    private val impressions: VideoImpressionRepository,
    private val searchEvents: SearchQueryEventRepository
) {
    @Transactional
    fun deleteUserData(userId: Long) {
        likes.deleteAllByUserId(userId)
        views.deleteAllByUserId(userId)
        viewEvents.deleteAllByUserId(userId)
        favorites.deleteAllByUserId(userId)
        reports.deleteAllByUserId(userId)
        progress.deleteAllByUserId(userId)
        hidden.deleteAllByUserId(userId)
        preferences.deleteAllByUserId(userId)
        impressions.deleteAllByUserId(userId)
        searchEvents.deleteAllByUserId(userId)
    }
}
