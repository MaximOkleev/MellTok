package com.tgfeed.service

import com.tgfeed.model.PreferenceType
import com.tgfeed.model.User
import com.tgfeed.model.UserPreference
import com.tgfeed.model.Video
import com.tgfeed.model.VideoProgress
import com.tgfeed.repository.UserPreferenceRepository
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class PreferenceService(private val repository: UserPreferenceRepository) {
    fun positive(userId: Long, type: PreferenceType, limit: Int = 5): List<String> =
        repository.findPositiveByType(userId, type).take(limit).map { it.value }

    fun negative(userId: Long): List<UserPreference> = repository.findNegativePreferencesByUserId(userId)

    @Transactional
    fun view(user: User, video: Video, repeat: Boolean) {
        adjustVideo(user.id, video, if (repeat) 3 else 1, if (repeat) 2 else 1)
    }

    @Transactional
    fun like(user: User, video: Video) = adjustVideo(user.id, video, 3, 1)

    @Transactional
    fun favorite(user: User, video: Video, added: Boolean) =
        adjustVideo(user.id, video, if (added) 5 else -5, if (added) 2 else -2)

    @Transactional
    fun notInterested(user: User, video: Video) = adjustVideo(user.id, video, -10, -10)

    @Transactional
    fun report(user: User, video: Video, reason: String) {
        val clean = reason.lowercase()
        when {
            "не та категория" in clean -> adjustCategory(user.id, video, -10)
            "не тот тег" in clean -> adjustTags(user.id, video, -10)
            "неподходящее" in clean || "спам" in clean -> adjustVideo(user.id, video, -15, -15)
        }
    }

    @Transactional
    fun rewardProgress(user: User, video: Video, progress: VideoProgress, percent: Int) {
        if (percent >= 25 && !progress.rewarded25) {
            adjustVideo(user.id, video, 1, 1)
            progress.rewarded25 = true
        }
        if (percent >= 50 && !progress.rewarded50) {
            adjustVideo(user.id, video, 2, 1)
            progress.rewarded50 = true
        }
        if (percent >= 90 && !progress.rewarded90) {
            adjustVideo(user.id, video, 4, 2)
            progress.rewarded90 = true
        }
        if (percent < 10 && progress.maxPositionSec in 1..4 && !progress.quickExitPenalized) {
            adjustVideo(user.id, video, -2, -1)
            progress.quickExitPenalized = true
        }
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    fun decay(): Int = repository.decayScores(Instant.now())

    private fun adjustVideo(userId: Long, video: Video, categoryDelta: Int, tagDelta: Int) {
        adjustCategory(userId, video, categoryDelta)
        adjustTags(userId, video, tagDelta)
    }

    private fun adjustCategory(userId: Long, video: Video, delta: Int) {
        val category = video.category?.trim()?.takeIf { it.isNotBlank() } ?: return
        adjust(userId, PreferenceType.CATEGORY, category, delta)
    }

    private fun adjustTags(userId: Long, video: Video, delta: Int) {
        video.tags.orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()
            .forEach { adjust(userId, PreferenceType.TAG, it, delta) }
    }

    private fun adjust(userId: Long, type: PreferenceType, value: String, delta: Int) {
        if (delta == 0) return
        val clean = value.trim().lowercase()
        val preference = repository.findByUserIdAndTypeAndValueIgnoreCase(userId, type, clean)
            ?: UserPreference(userId = userId, type = type, value = clean)
        preference.score = (preference.score + delta).coerceIn(-100, 100)
        preference.updatedAt = Instant.now()
        repository.save(preference)
    }
}
