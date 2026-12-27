package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.model.*
import com.melltok.repository.*
import jakarta.persistence.Tuple
import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import org.hibernate.query.criteria.JpaRoot
import org.hibernate.query.criteria.JpaSubQuery
import org.hibernate.query.sqm.tree.SqmJoinType
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import java.time.Instant

internal fun publicSpecification(category: String?, tag: String?): Specification<Video> =
    Specification { root, _, cb ->
        val predicates = mutableListOf<Predicate>(
            cb.equal(root.get<VideoStatus>("status"), VideoStatus.ACTIVE),
            cb.equal(root.get<VideoProcessingStatus>("processingStatus"), VideoProcessingStatus.READY)
        )
        category?.trim()?.takeIf { it.isNotBlank() }?.let {
            predicates += cb.equal(cb.lower(root.get("category")), it.lowercase())
        }
        tag?.trim()?.takeIf { it.isNotBlank() }?.let {
            predicates += hasTag(root, cb, it.lowercase())
        }
        cb.and(*predicates.toTypedArray())
    }

internal fun hasTag(root: Root<Video>, cb: CriteriaBuilder, key: String): Predicate =
    if (',' in key) cb.disjunction() else cb.isTrue(
        cb.function("melltok_has_tag", Boolean::class.javaObjectType, root.get<String>("tags"), cb.literal(key))
    )

internal fun searchVisibilityAndRating(user: User?, sort: String): Specification<Video> = Specification { root, query, cb ->
    requireNotNull(query) { "Search requires a select query" }
    val predicates = mutableListOf<Predicate>()
    if (user != null) {
        val hiddenQuery = query.subquery(Long::class.javaObjectType)
        val hiddenRow = hiddenQuery.from(HiddenVideo::class.java)
        hiddenQuery.select(hiddenRow.get("id")).where(
            cb.equal(hiddenRow.get<Long>("videoId"), root.get<Long>("id")),
            cb.equal(hiddenRow.get<Long>("userId"), user.id)
        )
        val reportQuery = query.subquery(Long::class.javaObjectType)
        val reportRow = reportQuery.from(VideoReport::class.java)
        reportQuery.select(reportRow.get("id")).where(
            cb.equal(reportRow.get<Long>("videoId"), root.get<Long>("id")),
            cb.equal(reportRow.get<Long>("userId"), user.id),
            cb.equal(reportRow.get<VideoReportStatus>("status"), VideoReportStatus.OPEN)
        )
        predicates += cb.not(cb.exists(hiddenQuery))
        predicates += cb.not(cb.exists(reportQuery))
    }
    // Count queries need the same visibility predicates, but no ordering.
    if (sort.equals("rating", true) && query.resultType != Long::class.javaObjectType && query.resultType != Long::class.javaPrimitiveType) {
        // A grouped LEFT JOIN runs once per signal, not once per candidate.
        // Each derived table has at most one row per video, preserving page boundaries.
        fun total(type: Class<*>, openOnly: Boolean = false): jakarta.persistence.criteria.Expression<Long> {
            val aggregate = query.subquery(Tuple::class.java) as JpaSubQuery<Tuple>
            val row = aggregate.from(type)
            val videoId = row.get<Long>("videoId")
            aggregate.multiselect(videoId.alias("videoId"), cb.count(row).alias("total"))
            if (openOnly) aggregate.where(cb.equal(row.get<VideoReportStatus>("status"), VideoReportStatus.OPEN))
            aggregate.groupBy(videoId)
            val joined = (root as JpaRoot<Video>).join(aggregate, SqmJoinType.LEFT)
            joined.on(cb.equal(joined.get<Long>("videoId"), root.get<Long>("id")))
            return cb.coalesce(joined.get("total"), 0L)
        }
        val favoriteCount = total(VideoFavorite::class.java)
        val reportCount = total(VideoReport::class.java, openOnly = true)
        // Keep the database ordering consistent with VideoScoring.rating.
        val rating = cb.diff(
            cb.sum(cb.sum(root.get<Long>("views"), cb.prod(root.get<Long>("likes"), 3L)), cb.prod(favoriteCount, 5L)),
            cb.prod(reportCount, 10L)
        )
        query.orderBy(cb.desc(rating), cb.desc(root.get<Instant>("createdAt")), cb.desc(root.get<Long>("id")))
    }
    cb.and(*predicates.toTypedArray())
}

internal fun VideoRepository.requireVideo(id: Long): Video = findById(id).orElseThrow { NotFoundException("Video not found") }

internal fun VideoRepository.requireActiveVideo(id: Long): Video = requireVideo(id).also {
    if (it.status != VideoStatus.ACTIVE || it.processingStatus != VideoProcessingStatus.READY) {
        throw NotFoundException("Video is not available")
    }
}

internal fun VideoRepository.requirePublicMedia(id: Long): Video = requireVideo(id).also {
    if (it.status != VideoStatus.ACTIVE || it.processingStatus != VideoProcessingStatus.READY) {
        throw NotFoundException("Video not found")
    }
}

internal fun VideoRepository.requireAdminMedia(id: Long): Video = requireVideo(id).also {
    if (it.status == VideoStatus.DELETED) throw NotFoundException("Video not found")
}

internal fun safeLimit(limit: Int, max: Int): Int = limit.coerceIn(1, max)

// Seek into an indexed, pre-shuffled order. Wrap once to fill a page near the end.
internal fun VideoRepository.sample(eligible: Specification<Video>, limit: Int): List<Video> {
    val pivot = kotlin.random.Random.nextDouble()
    fun slice(after: Boolean, size: Int): List<Video> {
        val range = eligible.and { root, _, cb ->
            val key = root.get<Double>("shuffleKey")
            if (after) cb.ge(key, pivot) else cb.lt(key, pivot)
        }
        return findBy<Video, List<Video>>(range) { it.sortBy(Sort.by("shuffleKey", "id")).limit(size).all() }
    }
    val first = slice(true, limit)
    val rows = if (first.size == limit) first else first + slice(false, limit - first.size)
    return rows.shuffled()
}

internal fun videoTags(video: Video): List<String> = video.tags.orEmpty().split(',')
        .map { it.trim().lowercase() }.filter { it.isNotBlank() }
