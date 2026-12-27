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
import kotlin.math.roundToInt

data class RecommendationProfile(
    val weights: Map<Pair<PreferenceType, String>, Double>,
    val selected: Set<String>
)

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

    fun recommendationWeights(userId: Long, hides: List<HiddenVideo>) = recommendationProfile(userId, hides).weights

    // Keep hides separate from permanent scores so undo preserves intervening likes and edits.
    fun recommendationProfile(userId: Long, hides: List<HiddenVideo>): RecommendationProfile {
        val now = Instant.now()
        val weights = mutableMapOf<Pair<PreferenceType, String>, Double>()
        val selected = mutableSetOf<String>()
        for (row in repository.findAllByUserIdOrderByScoreDesc(userId)) {
            val value = MetadataNormalizer.interestKey(row.value) ?: continue
            val key = row.type to value
            weights[key] = (weights[key] ?: 0.0) + effectiveWeight(row, now)
            if (row.selected && row.type == PreferenceType.CATEGORY) selected += value
        }
        // A legacy alias and its canonical row can coexist. Only grant the explicit bonus once.
        for (value in selected) {
            val category = PreferenceType.CATEGORY to value
            val tag = PreferenceType.TAG to value
            weights[category] = (weights[category] ?: 0.0) + 6.0
            weights[tag] = (weights[tag] ?: 0.0) + 3.0
        }
        for (hide in hides) {
            val days = Duration.between(hide.createdAt, now).toMillis().coerceAtLeast(0) / 86_400_000.0
            val penalty = 10.0 * exp(-days / 30.0)
            fun apply(type: PreferenceType, value: String) {
                val key = type to value
                weights[key] = (weights[key] ?: 0.0) - penalty
            }
            MetadataNormalizer.interestKey(hide.hiddenCategory)?.let { apply(PreferenceType.CATEGORY, it) }
            hide.hiddenTags.orEmpty().split(',').mapNotNull(MetadataNormalizer::interestKey)
                .distinct().forEach { apply(PreferenceType.TAG, it) }
        }
        return RecommendationProfile(weights, selected.filterTo(mutableSetOf()) {
            weights.getValue(PreferenceType.CATEGORY to it) > 0.25
        })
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

    fun selectedInterests(user: User): List<String> =
        repository.findAllByUserIdAndType(user.id, PreferenceType.CATEGORY)
            .filter { it.selected }.mapNotNull { MetadataNormalizer.interestKey(it.value) }.distinct().sorted()

    @Transactional
    fun resetLearned(account: User) {
        val now = Instant.now()
        account.preferencesResetAt = now
        repository.deleteLearned(account.id)
        // Explicit choices share their rows with learned bonuses and penalties.
        for (row in repository.findAllByUserIdOrderByScoreDesc(account.id)) {
            row.score = 0
            row.decayPeriodDays = 21.0
            row.updatedAt = now
        }
    }

    @Transactional
    fun seedOnboarding(user: User, interests: List<String>): Int {
        val cleaned = interests.mapNotNull(MetadataNormalizer::interestKey).distinct()
        if (cleaned.size > 12 || interests.any { it.isBlank() || it.trim().length > 50 }) {
            throw com.melltok.exception.ValidationException("Invalid interests")
        }
        val existing = repository.findAllByUserIdOrderByScoreDesc(user.id)
        val byKey = existing.associateBy { it.type to it.value.lowercase() }
        existing.filter { it.selected && it.value.lowercase() !in cleaned }.forEach { it.selected = false }
        for (value in cleaned) {
            for (type in PreferenceType.entries) {
                val row = byKey[type to value] ?: UserPreference(userId = user.id, type = type, value = value)
                row.selected = true
                repository.save(row)
            }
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
        // A progress heartbeat is not evidence that the viewer left the category.
        // Only demote this clip, and clear the signal as soon as playback continues.
        progress.quickExitPenalized = !progress.completed && percent < 10 &&
            progress.maxPositionSec in 1..4 && (progress.watchedSec ?: progress.maxPositionSec.toDouble()) in 0.1..4.0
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
        val clean = MetadataNormalizer.interestKey(value) ?: return
        val preference = repository.findByUserIdAndTypeAndValueIgnoreCase(userId, type, clean)
            ?: UserPreference(userId = userId, type = type, value = clean)
        val now = Instant.now()
        preference.score = (effectiveWeight(preference, now).roundToInt() + delta).coerceIn(-100, 100)
        preference.decayPeriodDays = blendedDecayPeriod(preference.decayPeriodDays, decayPeriodDays, delta)
        preference.updatedAt = now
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
