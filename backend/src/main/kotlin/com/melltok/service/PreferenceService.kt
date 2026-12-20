package com.melltok.service

import com.melltok.model.HiddenVideo
import com.melltok.model.PreferenceType
import com.melltok.model.User
import com.melltok.model.UserPreference
import com.melltok.model.Video
import com.melltok.model.VideoProgress
import com.melltok.repository.UserPreferenceRepository
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.exp

@Service
class PreferenceService(private val repository: UserPreferenceRepository) {

    @Transactional
    fun view(user: User, video: Video, repeat: Boolean) {
        adjustVideo(user.id, video, if (repeat) 3 else 1, if (repeat) 2 else 1, if (repeat) 21.0 else 7.0)
    }

    @Transactional
    fun like(user: User, video: Video, added: Boolean = true) =
        adjustVideo(user.id, video, if (added) 3 else -3, if (added) 1 else -1, 45.0)

    @Transactional
    fun favorite(user: User, video: Video, added: Boolean) =
        adjustVideo(user.id, video, if (added) 5 else -5, if (added) 2 else -2, if (added) 90.0 else 30.0)

    // Keep hides separate from permanent scores so undo preserves intervening likes and edits.
    fun recommendationWeights(userId: Long, hides: List<HiddenVideo>): Map<Pair<PreferenceType, String>, Double> {
        val now = Instant.now()
        val weights = repository.findAllByUserIdOrderByScoreDesc(userId)
            .associate { (it.type to it.value.lowercase()) to effectiveWeight(it, now) }.toMutableMap()
        for (hide in hides) {
            val days = Duration.between(hide.createdAt, now).toMillis().coerceAtLeast(0) / 86_400_000.0
            val penalty = 10.0 * exp(-days / 30.0)
            fun apply(type: PreferenceType, value: String) {
                if (value.isBlank()) return
                val key = type to value.trim().lowercase()
                weights[key] = (weights[key] ?: 0.0) - penalty
            }
            apply(PreferenceType.CATEGORY, hide.hiddenCategory.orEmpty())
            hide.hiddenTags.orEmpty().split(',').distinct().forEach { apply(PreferenceType.TAG, it) }
        }
        return weights
    }

    @Transactional
    fun report(user: User, video: Video, reason: String) {
        val clean = reason.lowercase()
        when {
            "не та категория" in clean -> adjustCategory(user.id, video, -10, 45.0)
            "не тот тег" in clean -> adjustTags(user.id, video, -10, 45.0)
            "неподходящее" in clean || "спам" in clean -> adjustVideo(user.id, video, -15, -15, 60.0)
        }
    }

    @Transactional
    fun seedOnboarding(user: User, interests: List<String>): Int {
        val cleaned = interests.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(12)
        cleaned.forEach { interest ->
            adjust(user.id, PreferenceType.CATEGORY, interest, 6, 30.0)
            adjust(user.id, PreferenceType.TAG, interest, 3, 21.0)
        }
        return cleaned.size
    }

    @Transactional
    fun rewardProgress(user: User, video: Video, progress: VideoProgress, percent: Int) {
        if (percent >= 25 && !progress.rewarded25) {
            adjustVideo(user.id, video, 1, 1, 14.0)
            progress.rewarded25 = true
        }
        if (percent >= 50 && !progress.rewarded50) {
            adjustVideo(user.id, video, 2, 1, 21.0)
            progress.rewarded50 = true
        }
        if (percent >= 90 && !progress.rewarded90) {
            adjustVideo(user.id, video, 4, 2, 45.0)
            progress.rewarded90 = true
        }
        if (percent < 10 && progress.maxPositionSec in 1..4 && !progress.quickExitPenalized) {
            adjustVideo(user.id, video, -2, -1, 7.0)
            progress.quickExitPenalized = true
        }
    }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    fun decay(): Int {
        val now = Instant.now()
        val stale = repository.findAll()
            .filter { abs(effectiveWeight(it, now)) < 0.1 && it.score != 0 }
        stale.forEach {
            it.score = 0
            it.updatedAt = now
        }
        repository.saveAll(stale)
        return stale.size
    }

    private fun adjustVideo(userId: Long, video: Video, categoryDelta: Int, tagDelta: Int, decayPeriodDays: Double) {
        adjustCategory(userId, video, categoryDelta, decayPeriodDays)
        adjustTags(userId, video, tagDelta, decayPeriodDays)
    }

    private fun adjustCategory(userId: Long, video: Video, delta: Int, decayPeriodDays: Double) {
        val category = video.category?.trim()?.takeIf { it.isNotBlank() } ?: return
        adjust(userId, PreferenceType.CATEGORY, category, delta, decayPeriodDays)
    }

    private fun adjustTags(userId: Long, video: Video, delta: Int, decayPeriodDays: Double) {
        video.tags.orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()
            .forEach { adjust(userId, PreferenceType.TAG, it, delta, decayPeriodDays) }
    }

    private fun adjust(userId: Long, type: PreferenceType, value: String, delta: Int, decayPeriodDays: Double) {
        if (delta == 0) return
        val clean = value.trim().lowercase()
        val preference = repository.findByUserIdAndTypeAndValueIgnoreCase(userId, type, clean)
            ?: UserPreference(userId = userId, type = type, value = clean)
        preference.score = (preference.score + delta).coerceIn(-100, 100)
        preference.decayPeriodDays = blendedDecayPeriod(preference.decayPeriodDays, decayPeriodDays, delta)
        preference.updatedAt = Instant.now()
        repository.save(preference)
    }

    private fun effectiveWeight(preference: UserPreference, now: Instant = Instant.now()): Double {
        val daysPassed = Duration.between(preference.updatedAt, now).toMillis().coerceAtLeast(0).toDouble() /
            Duration.ofDays(1).toMillis()
        val decayPeriod = preference.decayPeriodDays.coerceAtLeast(1.0)
        return preference.score * exp(-daysPassed / decayPeriod)
    }

    private fun blendedDecayPeriod(current: Double, incoming: Double, delta: Int): Double {
        val influence = abs(delta).coerceIn(1, 10) / 10.0
        return (current * (1.0 - influence) + incoming * influence).coerceIn(3.0, 120.0)
    }
}
