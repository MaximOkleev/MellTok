package com.melltok.service

import com.melltok.model.PreferenceType
import com.melltok.model.Video
import kotlin.math.tanh
import com.melltok.service.Source.*

internal enum class Source { INTEREST, SIMILAR, RECENT, POPULAR, DISCOVERY }
internal data class Pick(val video: Video, val source: Source)

private data class Topics(val category: String?, val tags: Set<String>) {
    constructor(video: Video) : this(video.category?.trim()?.lowercase()?.ifBlank { null }, videoTags(video).toSet())

    fun similarity(other: Topics): Double {
        val overlap = tags.count { it in other.tags }
        val union = tags.size + other.tags.size - overlap
        val tagScore = if (union == 0) 0.0 else overlap.toDouble() / union
        return 0.7 * tagScore + if (category != null && category == other.category) 0.3 else 0.0
    }
}

internal object RecommendationMixer {
    // Interleave sources even when the viewer only watches the first few clips.
    private val regular = run {
        listOf(INTEREST, SIMILAR, RECENT, INTEREST, POPULAR, INTEREST, DISCOVERY, SIMILAR, INTEREST, RECENT,
            INTEREST, SIMILAR, INTEREST, POPULAR, INTEREST, DISCOVERY, RECENT, INTEREST, SIMILAR, INTEREST)
    }
    private val cold = run { listOf(POPULAR, RECENT, DISCOVERY, POPULAR, RECENT) }

    fun mix(
        limit: Int, candidates: List<Video>, recent: List<Video>, random: List<Video>,
        weights: Map<Pair<PreferenceType, String>, Double>, liked: List<Video>,
        skipped: Set<Long>, quality: Map<Long, Double>
    ): List<Pick> {
        val topics = candidates.associateWith(::Topics)
        val seeds = liked.map(::Topics)
        val likedIds = liked.map { it.id }.toSet()
        val affinity = topics.mapValues { (_, topic) ->
            fun strength(type: PreferenceType, key: String) = tanh((weights[type to key] ?: 0.0) / 8.0)
            val category = topic.category?.let { strength(PreferenceType.CATEGORY, it) } ?: 0.0
            val tags = topic.tags.map { strength(PreferenceType.TAG, it) }.sortedDescending().take(3)
            0.55 * category + 0.45 * tags.sum().coerceIn(-1.0, 1.0)
        }
        val similarity = topics.mapValues { (video, topic) ->
            if (video.id in likedIds) 0.0 else seeds.maxOfOrNull(topic::similarity) ?: 0.0
        }
        fun ranked(signal: Map<Video, Double>) = candidates.filter { signal.getValue(it) > 0.0 }
            .sortedByDescending { signal.getValue(it) * 70 + (quality[it.id] ?: 0.0) * 0.3 }
        val popular = candidates.sortedWith(compareByDescending<Video> { quality[it.id] ?: 0.0 }
            .thenByDescending { it.views + it.likes * 3 }.thenByDescending { it.id })
        val pools = mapOf(
            Source.INTEREST to ranked(affinity),
            Source.SIMILAR to ranked(similarity),
            Source.POPULAR to popular,
            Source.RECENT to recent,
            Source.DISCOVERY to random.sortedBy { affinity.getValue(it) > 0 || similarity.getValue(it) > 0 }
        )
        val pattern = if (pools.getValue(Source.INTEREST).isEmpty() && pools.getValue(Source.SIMILAR).isEmpty()) cold else regular
        val picks = mutableListOf<Pick>()
        val used = mutableSetOf<Long>()
        fun diverse(video: Video): Boolean {
            val topic = topics.getValue(video)
            val last = picks.lastOrNull()?.let { topics.getValue(it.video) } ?: return true
            if (topic.category != null && last.category == topic.category) return false
            return topic.tags.none { it in last.tags }
        }
        repeat(limit) { index ->
            val target = pattern[index % pattern.size]
            val order = listOf(target, Source.INTEREST, Source.POPULAR).distinct()
            fun choose(allowSkips: Boolean, requireDiversity: Boolean): Pick? {
                for (source in order) {
                    val video = pools.getValue(source).firstOrNull {
                        it.id !in used && (allowSkips || it.id !in skipped) && (!requireDiversity || diverse(it))
                    }
                    if (video != null) return Pick(video, source)
                }
                return null
            }
            val pick = choose(false, true) ?: choose(false, false) ?: choose(true, true) ?: choose(true, false)
                ?: return picks
            used.add(requireNotNull(pick.video.id))
            picks += pick
        }
        return picks
    }
}
