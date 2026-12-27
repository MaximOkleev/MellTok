package com.melltok.service

import com.melltok.model.PreferenceType
import com.melltok.model.RecommendationReason
import com.melltok.model.Video
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RecommendationMixerTest {
    @Test
    fun `independent repository reads can return detached copies of the same video`() {
        val clips = (1L..25L).map { Video(id = it, category = "topic$it") }
        val recent = clips.reversed().map { Video(id = it.id) }
        val random = clips.map { Video(id = it.id) }
        val result = RecommendationMixer.mix(20, clips, recent, random, emptyMap(),
            listOf(Video(id = 100, category = "topic2")), emptySet(), emptyMap())
        assertEquals(20, result.map { it.video.id }.distinct().size)
        assertTrue(result.all { it.video in clips })
    }

    @Test
    fun `full pools give the target mix without duplicates`() {
        val candidates = (1L..60L).map { Video(id = it, category = "c$it", tags = if (it <= 20) "shared" else null) }
        val weights = (21L..40L).associate { (PreferenceType.CATEGORY to "c$it") to 8.0 }
        val result = RecommendationMixer.mix(20, candidates, candidates.reversed(), candidates.drop(40),
            weights, listOf(Video(id = 100, tags = "shared")), emptySet(), emptyMap())
        assertEquals(20, result.map { it.video.id }.distinct().size)
        assertEquals(mapOf(Source.INTEREST to 9, Source.SIMILAR to 4, Source.RECENT to 3,
            Source.POPULAR to 2, Source.DISCOVERY to 2), result.groupingBy { it.source }.eachCount())
        assertEquals(mapOf(RecommendationReason.LEARNED to 9, RecommendationReason.SIMILAR to 4,
            RecommendationReason.RECENT to 3, RecommendationReason.POPULAR to 2, RecommendationReason.DISCOVERY to 2),
            result.groupingBy { it.reason }.eachCount())
    }

    @Test
    fun `stronger affinity wins and another topic breaks a streak`() {
        val clips = listOf(Video(id = 1, category = "weak"), Video(id = 2, category = "strong"),
            Video(id = 3, category = "STRONG"))
        val weights = mapOf((PreferenceType.CATEGORY to "strong") to 12.0, (PreferenceType.CATEGORY to "weak") to 1.0)
        val result = RecommendationMixer.mix(5, clips, clips, clips, weights, emptyList(), emptySet(), mapOf(1L to 30.0))
        assertEquals(listOf(2L, 1L, 3L), result.map { it.video.id })
    }

    @Test
    fun `cold start interleaves fresh and discovery picks`() {
        val clips = (1L..5L).map { Video(id = it) }
        val result = RecommendationMixer.mix(5, clips, clips, clips, emptyMap(), emptyList(), emptySet(), emptyMap())
        assertEquals(listOf(Source.POPULAR, Source.RECENT, Source.DISCOVERY, Source.POPULAR, Source.RECENT),
            result.map { it.source })
    }
}
