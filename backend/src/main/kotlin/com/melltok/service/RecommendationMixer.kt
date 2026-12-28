package com.melltok.service

import com.melltok.model.PreferenceType
import com.melltok.model.RecommendationReason
import com.melltok.model.Video
import kotlin.math.tanh
import com.melltok.service.Source.*

internal enum class Source { INTEREST, SIMILAR, RECENT, POPULAR, DISCOVERY }
internal data class Pick(val video: Video, val source: Source, val reason: RecommendationReason)

private data class Topics(val category: String?, val tags: Set<String>) {
    constructor(video: Video) : this(
        MetadataNormalizer.interestKey(video.category),
        videoTags(video).mapNotNull(MetadataNormalizer::interestKey).toSet()
    )

    val scenes = tags - setOfNotNull(category, "мем", "реакция")

    fun similarity(other: Topics): Double {
        val overlap = scenes.count { it in other.scenes }
        val union = scenes.size + other.scenes.size - overlap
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

    // Each distinct clip votes once. Do not penalize the genre as a whole.
    fun repeatedSkips(clips: List<Video>, outcomes: Map<Long, String?>): Set<String> {
        val votes = mutableMapOf<String, Int>()
        for (clip in clips.distinctBy { it.id }) {
            val delta = when (outcomes[clip.id]) {
                "skip" -> 1
                "watch", "complete" -> -1
                else -> continue
            }
            Topics(clip).scenes.forEach { votes[it] = (votes[it] ?: 0) + delta }
        }
        return votes.filterValues { it >= 2 }.keys
    }

    fun mix(
        limit: Int, candidates: List<Video>, recent: List<Video>, random: List<Video>,
        weights: Map<Pair<PreferenceType, String>, Double>, liked: List<Video>,
        skipped: Set<Long>, quality: Map<Long, Double>, selected: Set<String> = emptySet(), fatigue: Set<String> = emptySet()
    ): List<Pick> {
        // Each pool can be read in a different persistence context. Canonicalize
        // repeated ids before looking up signals keyed by the candidate instance.
        val byId = candidates.associateBy { it.id }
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
        // A topic may be a secondary tag (e.g. a football meme), not only the genre.
        // Keep learned affinity, recent clips and discovery in the rest of the mix.
        val interests = ranked(affinity)
        fun matches(video: Video): Set<String> = topics.getValue(video).let { topic ->
            (topic.tags + listOfNotNull(topic.category)).intersect(selected)
        }
        fun pick(video: Video, source: Source) = Pick(video, source, when (source) {
            INTEREST -> if (matches(video).isNotEmpty()) RecommendationReason.SELECTED else RecommendationReason.LEARNED
            SIMILAR -> RecommendationReason.SIMILAR
            RECENT -> RecommendationReason.RECENT
            POPULAR -> RecommendationReason.POPULAR
            DISCOVERY -> RecommendationReason.DISCOVERY
        })
        val explicit = interests.filter { it.id !in skipped && matches(it).isNotEmpty() }
        val uncovered = selected.toMutableSet()
        val tired = fatigue - selected
        fun repeated(video: Video) = topics.getValue(video).scenes.any { it in tired }
        val featured = explicit.filter { uncovered.removeAll(matches(it)) }.toMutableList()
        // A single clip can cover both choices. Keep the second slot on-topic too.
        if (featured.size == 1 && matches(featured.first()).size > 1 && explicit.size > 1) {
            featured += explicit[1]
        }
        val pools = mapOf(
            Source.INTEREST to (featured + explicit + interests).distinctBy { it.id },
            Source.SIMILAR to ranked(similarity),
            Source.POPULAR to popular,
            Source.RECENT to recent.mapNotNull { byId[it.id] },
            Source.DISCOVERY to random.mapNotNull { byId[it.id] }.sortedBy { affinity.getValue(it) > 0 || similarity.getValue(it) > 0 }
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
        fun newScene(video: Video): Boolean {
            val scenes = topics.getValue(video).scenes
            return scenes.isNotEmpty() && picks.takeLast(2).none { pick ->
                topics.getValue(pick.video).scenes.any { it in scenes }
            }
        }
        repeat(limit) { index ->
            val target = pattern[index % pattern.size]
            val order = listOf(target, Source.INTEREST, Source.POPULAR).distinct()
            fun choose(allowSkips: Boolean, accept: (Video) -> Boolean): Pick? {
                for (source in order) {
                    val video = pools.getValue(source).firstOrNull {
                        it.id !in used && (allowSkips || it.id !in skipped) && accept(it)
                    }
                    if (video != null) return pick(video, source)
                }
                return null
            }
            // Different chosen categories may share generic tags. Keep both in the opening pair.
            val pick = if (index < minOf(2, featured.size)) pick(featured[index], INTEREST) else
                choose(false) { !repeated(it) && diverse(it) }
                    ?: choose(false) { !repeated(it) && newScene(it) }
                    ?: choose(false) { !repeated(it) }
                    ?: choose(false, ::diverse) ?: choose(false) { true }
                    ?: choose(true, ::diverse) ?: choose(true) { true }
                    ?: return picks
            used.add(requireNotNull(pick.video.id))
            picks += pick
        }
        return picks
    }
}
