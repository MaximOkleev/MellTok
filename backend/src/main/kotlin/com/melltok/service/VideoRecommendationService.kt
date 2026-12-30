package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import io.micrometer.core.instrument.MeterRegistry
import jakarta.persistence.criteria.Predicate
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.stereotype.Service
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

@Service
class VideoRecommendationService(
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val pages: RecommendationPageRepository,
    private val hidden: HiddenVideoRepository,
    private val likes: VideoLikeRepository,
    private val progress: VideoProgressRepository,
    private val impressions: VideoImpressionRepository,
    private val deliveries: RecommendationDeliveryRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val quality: VideoQualityService,
    private val registry: MeterRegistry
) {
    // The original endpoint remains available to clients using a short exclusion list.
    fun recommended(limit: Int, user: User, excludeIds: Set<Long> = emptySet()): List<VideoDto> =
        rankRecommendations(user, safeLimit(limit, 50), null, excludeIds).let {
            mapper.toDtos(it.videos, user, it.scores).withReasons(it.reasons)
        }

    private fun List<VideoDto>.withReasons(reasons: Map<Long, RecommendationReason?>) =
        map { it.copy(recommendationReason = reasons[it.id]?.label) }

    @Transactional
    fun recommendationPage(user: User, sessionId: UUID?, page: Int): RecommendationPageDto {
        if (page < 0 || (sessionId == null) != (page == 0)) throw ValidationException("Invalid recommendation cursor")
        val viewer = users.lockViewer(user)
        val session = sessionId ?: UUID.randomUUID()
        val limit = 20
        val existing = pages.findByUserIdAndSessionIdAndPageNumber(viewer.id, session, page)
        val issued = deliveries.findByUserIdAndSessionIdAndPageNumberOrderById(viewer.id, session, page)
        if (existing != null || issued.isNotEmpty()) {
            val reasons = issued.associate { it.videoId to it.reason }
            val items = if (issued.isEmpty()) emptyList() else orderedUserVideos(issued.map { it.videoId }, limit, viewer).withReasons(reasons)
            return RecommendationPageDto(items, session, page, existing?.hasMore ?: issued.first().hasMore)
        }
        val (selected, more, signals, reasons) = rankRecommendations(viewer, limit, session, emptySet())
        deliveries.saveAll(selected.map { RecommendationDelivery(
            userId = viewer.id, sessionId = session, pageNumber = page, videoId = requireNotNull(it.id), hasMore = more,
            reason = reasons.getValue(requireNotNull(it.id))
        ) })
        pages.save(RecommendationPage(userId = viewer.id, sessionId = session, pageNumber = page, hasMore = more))
        return RecommendationPageDto(mapper.toDtos(selected, viewer, signals).withReasons(reasons), session, page, more)
    }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    fun expireRecommendationDeliveries() {
        val cutoff = Instant.now().minus(1, ChronoUnit.DAYS)
        deliveries.expire(cutoff)
        pages.expire(cutoff)
    }

    private data class RankedPage(
        val videos: List<Video>, val more: Boolean, val scores: Map<Long, VideoQualitySignals>,
        val reasons: Map<Long, RecommendationReason>
    )

    private fun rankRecommendations(user: User, limit: Int, session: UUID?, excludeIds: Set<Long>): RankedPage {
        val started = System.nanoTime()
        // Old reactions remain visible in the library, but no longer train the new profile.
        val since = user.preferencesResetAt ?: Instant.EPOCH
        val profile = preferences.recommendationProfile(user.id, hidden.findAllByUserIdAndCreatedAtAfter(user.id, since))
        val weights = profile.weights
        fun interests(type: PreferenceType, count: Int) = weights.entries
            .filter { it.key.first == type && it.value > 0.25 }.sortedByDescending { it.value }
            .take(count).map { it.key.second }
        val liked = likes.recentLikedVideos(user.id, since, org.springframework.data.domain.PageRequest.of(0, 20))
        val horizon = maxOf(since, Instant.now().minus(7, ChronoUnit.DAYS))
        val window = org.springframework.data.domain.PageRequest.of(0, 100)
        val feedback = impressions.recentOutcomes(user.id, horizon, window).distinctBy { it.videoId }
        val skips = feedback.filter { it.outcome == "skip" }.map { it.videoId }
        val skipped = progress.recentSkips(user.id, horizon, window).toSet() + skips
        val fatigue = if (skips.size < 2) emptySet() else {
            val outcomes = feedback.associate { it.videoId to it.outcome }
            RecommendationMixer.repeatedSkips(videos.findAllById(outcomes.keys), outcomes)
        }
        val categories = profile.selected + (interests(PreferenceType.CATEGORY, 5) +
            liked.mapNotNull { MetadataNormalizer.interestKey(it.category) }).distinct().take(8)
        val tags = profile.selected + (interests(PreferenceType.TAG, 6) +
            liked.flatMap(::videoTags).mapNotNull(MetadataNormalizer::interestKey)).distinct().take(12)

        // Apply exclusions before limiting every candidate pool, including the long tail.
        val allowed = publicSpecification(null, null).and(searchVisibilityAndRating(user, "latest"))
            .and { root, query, cb ->
                requireNotNull(query)
                val id = root.get<Long>("id")
                val predicates = mutableListOf<Predicate>()
                val watched = query.subquery(Long::class.javaObjectType)
                val view = watched.from(VideoView::class.java)
                watched.select(view.get("id")).where(cb.equal(view.get<Long>("userId"), user.id), cb.equal(view.get<Long>("videoId"), id))
                predicates += cb.not(cb.exists(watched))
                if (session != null) {
                    val sent = query.subquery(Long::class.javaObjectType)
                    val row = sent.from(RecommendationDelivery::class.java)
                    sent.select(row.get("id")).where(cb.equal(row.get<Long>("userId"), user.id),
                        cb.equal(row.get<UUID>("sessionId"), session), cb.equal(row.get<Long>("videoId"), id))
                    predicates += cb.not(cb.exists(sent))
                }
                if (excludeIds.isNotEmpty()) predicates += cb.not(id.`in`(excludeIds))
                cb.and(*predicates.toTypedArray())
            }
        val disliked = weights.filterValues { it < -1.0 }.keys
        val eligible = if (disliked.isEmpty()) allowed else allowed.and { root, _, cb ->
            cb.not(cb.or(*disliked.map { (type, value) -> matchesInterest(root, cb, type, value) }.toTypedArray()))
        }
        val preferred = Specification<Video> { root, _, cb ->
            val matches = categories.map { matchesInterest(root, cb, PreferenceType.CATEGORY, it) } +
                tags.map { matchesInterest(root, cb, PreferenceType.TAG, it) }
            cb.or(*matches.toTypedArray())
        }
        val poolSize = limit * 4
        fun pool(spec: Specification<Video>, size: Int) = videos.findBy<Video, List<Video>>(spec) { it.limit(size).all() }
        val byRating = searchVisibilityAndRating(null, "rating")
        val popular = pool(eligible.and(byRating), poolSize)
        val personal = if (tags.isEmpty() && categories.isEmpty()) emptyList()
            else pool(eligible.and(preferred).and(byRating), poolSize)
        // A popular learned topic may monopolize the bounded pool. Retrieve missing choices
        // in one additional query, always applying the same visibility and history filters.
        val missing = profile.selected - personal.flatMap {
            (videoTags(it) + listOfNotNull(it.category)).mapNotNull(MetadataNormalizer::interestKey)
        }.toSet()
        val extra = if (personal.size < poolSize || missing.isEmpty()) emptyList() else pool(
            eligible.and { root, _, cb ->
                cb.or(*missing.flatMap { value ->
                    PreferenceType.entries.map { matchesInterest(root, cb, it, value) }
                }.toTypedArray())
            }.and(byRating), limit
        )
        val recent = videos.findBy<Video, List<Video>>(eligible) { it.sortBy(Sort.by(Sort.Direction.DESC, "id")).limit(poolSize / 2).all() }
        val random = videos.sample(eligible, poolSize / 2)
        val candidates = (personal + extra + popular + recent + random).distinctBy { it.id }
        val signals = quality.scores(candidates)
        val scores = signals.mapValues { it.value.qualityScore }
        val picks = RecommendationMixer.mix(limit, candidates, recent, random, weights, liked, skipped, scores, profile.selected, fatigue)
        picks.groupingBy { it.source }.eachCount().forEach { (source, count) ->
            registry.counter("recommendation_selected", "source", source.name.lowercase()).increment(count.toDouble())
        }
        val selected = picks.map { it.video }.toMutableList()
        val reasons = picks.associateTo(mutableMapOf()) { requireNotNull(it.video.id) to it.reason }
        var more = popular.size > limit
        // Only relax topic penalties. Probe one extra row even on an exactly full page.
        if (!more && disliked.isNotEmpty()) {
            val ids = selected.mapNotNull { it.id }
            val remaining = if (ids.isEmpty()) allowed else allowed.and { root, _, cb ->
                cb.not(root.get<Long>("id").`in`(ids))
            }
            val needed = limit - selected.size
            val fallback = pool(remaining.and(byRating), needed + 1)
            more = fallback.size > needed
            for (video in fallback.take(needed)) {
                selected += video
                reasons[requireNotNull(video.id)] = RecommendationReason.FALLBACK
            }
            if (selected.size > picks.size) {
                registry.counter("recommendation_selected", "source", "fallback")
                    .increment((selected.size - picks.size).toDouble())
            }
        }
        registry.timer("recommendation_generation_seconds").record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        return RankedPage(selected, more, signals, reasons)
    }

    private fun matchesInterest(
        root: jakarta.persistence.criteria.Root<Video>, cb: jakarta.persistence.criteria.CriteriaBuilder,
        type: PreferenceType, value: String
    ): Predicate {
        val aliases = if (value == "места") listOf(value, "путешествия") else listOf(value)
        if (type == PreferenceType.CATEGORY) return cb.lower(cb.trim(cb.coalesce(root.get("category"), ""))).`in`(aliases)
        return cb.or(*aliases.map { hasTag(root, cb, it) }.toTypedArray())
    }

    private fun orderedUserVideos(ids: List<Long>, limit: Int, user: User): List<VideoDto> {
        val visible = publicSpecification(null, null).and(searchVisibilityAndRating(user, "latest"))
        val byId = videos.findAll(visible.and { root, _, _ -> root.get<Long>("id").`in`(ids) }).associateBy { it.id }
        return mapper.toDtos(ids.mapNotNull(byId::get).take(limit), user)
    }
}
