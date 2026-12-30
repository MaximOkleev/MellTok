package com.melltok.service

import com.melltok.dto.*
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.stereotype.Service
import io.micrometer.core.instrument.MeterRegistry
import java.util.UUID
import java.util.concurrent.TimeUnit

@Service
class VideoQueryService(
    private val videos: VideoRepository,
    private val searchEvents: SearchQueryEventRepository,
    private val contentSearch: ContentSearch,
    private val mapper: VideoMapperService,
    private val metrics: MeterRegistry? = null
) {
    // One id per user action, reused only by transport retries. No search text in the cache.
    private val recent = LinkedHashMap<Pair<Long?, UUID>, Long>()
    private val retryWindow = TimeUnit.MINUTES.toNanos(10)

    private fun reserve(key: Pair<Long?, UUID>): Boolean = synchronized(recent) {
        val now = System.nanoTime()
        while (recent.isNotEmpty() && now - recent.values.first() >= retryWindow) recent.remove(recent.keys.first())
        if (key in recent) return@synchronized false
        if (recent.size >= 4096) recent.remove(recent.keys.first())
        recent[key] = now
        true
    }

    fun search(
        query: String,
        category: String?,
        tag: String?,
        sort: String,
        page: Int,
        size: Int,
        user: User?,
        strict: Boolean = false,
        metadataOnly: Boolean = false,
        searchId: UUID? = null
    ): VideoPageDto {
        val cleanQuery = query.trim().lowercase().replace(Regex("\\s+"), " ")
        val safePage = page.coerceAtLeast(0)
        val safeSize = size.coerceIn(1, 50)
        require(safePage.toLong() * safeSize <= Int.MAX_VALUE) { "Pagination offset exceeds the JPA limit" }
        val relevance = cleanQuery.isNotEmpty() && sort.equals("relevance", true)
        val filtered = publicSpecification(category, tag).and(searchVisibilityAndRating(user, sort))
        val content = cleanQuery.takeIf { it.isNotEmpty() }?.let { contentSearch.matches(it, strict, metadataOnly) }
        val matches = content?.moments.orEmpty()
        val specification = if (cleanQuery.isEmpty()) filtered else
            filtered.and(contentMatches(cleanQuery, matches.keys, relevance, content?.hashes.orEmpty()))
        val order = if (relevance || sort.equals("rating", true)) Sort.unsorted() else searchSort(sort)
        val pageable = PageRequest.of(safePage, safeSize, order)
        val result = videos.findAll(specification, pageable)
        val visible = result.content
        val mapped = mapper.toDtos(visible, user)
        val dtos = if (matches.isEmpty()) mapped else mapped.mapIndexed { index, dto ->
            val row = visible[index]
            val expectedHash = content?.hashes?.get(row.storedFileName)
            if (expectedHash != null && row.fileHash != expectedHash) return@mapIndexed dto
            val moment = matches[row.storedFileName] ?: return@mapIndexed dto
            // Telegram imports truncate fractional durations. The player knows the exact end.
            if (dto.durationSec != null && (dto.durationSec <= 0 || moment.timeSec >= dto.durationSec + 1.0)) {
                return@mapIndexed dto
            }
            dto.copy(matchTimeSec = moment.timeSec, matchSource = moment.source)
        }
        // A page is a delivery, not a new search. Count returned cards separately from matches.
        metrics?.counter("search_cards_returned")?.increment(dtos.size.toDouble())
        val key = searchId?.let { user?.id to it }
        if (safePage == 0 && (key == null || reserve(key))) {
            try {
                searchEvents.save(SearchQueryEvent(
                    userId = user?.id,
                    query = cleanQuery.take(255),
                    category = category?.trim()?.take(50),
                    tag = tag?.trim()?.take(50),
                    resultCount = result.totalElements.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                ))
            } catch (e: Exception) {
                if (key != null) synchronized(recent) { recent.remove(key) }
                throw e
            }
        }
        return VideoPageDto(dtos, safePage, safeSize, result.totalElements, result.hasNext(), searchCoverage = content?.coverage)
    }

    fun getById(videoId: Long, user: User?): VideoDto = mapper.toDto(videos.requireActiveVideo(videoId), user)

    fun latest(limit: Int, user: User?, afterId: Long? = null): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val visible = publicSpecification(null, null).and(searchVisibilityAndRating(user, "latest"))
        val candidates = if (afterId == null) visible else visible.and { root, _, cb ->
            cb.lessThan(root.get<Long>("id"), afterId)
        }
        val selected = videos.findBy<Video, List<Video>>(candidates) { it.sortBy(Sort.by(Sort.Direction.DESC, "id")).limit(safe).all() }
        return mapper.toDtos(selected, user)
    }

    private fun searchSort(value: String): Sort = (when (value.lowercase()) {
        "views" -> Sort.by(Sort.Direction.DESC, "views")
        "likes" -> Sort.by(Sort.Direction.DESC, "likes")
        "oldest" -> Sort.by(Sort.Direction.ASC, "createdAt")
        else -> Sort.by(Sort.Direction.DESC, "createdAt")
    }).and(Sort.by(Sort.Direction.DESC, "id"))

    fun feed(limit: Int, user: User?): List<VideoDto> {
        val spec = publicSpecification(null, null).and(searchVisibilityAndRating(user, "latest"))
        return mapper.toDtos(videos.sample(spec, safeLimit(limit, 50)), user)
    }

    fun popular(limit: Int, user: User?): List<VideoDto> =
        mapper.toDtos(videos.popularVideos(user?.id ?: 0L, safeLimit(limit, 50)), user)

    fun byCategory(category: String, limit: Int, user: User?): List<VideoDto> =
        recent(category, null, limit, user)

    fun byTag(tag: String, limit: Int, user: User?): List<VideoDto> =
        recent(null, tag, limit, user)

    private fun recent(category: String?, tag: String?, limit: Int, user: User?): List<VideoDto> {
        val visible = publicSpecification(category, tag).and(searchVisibilityAndRating(user, "latest"))
        val selected = videos.findBy<Video, List<Video>>(visible) {
            it.sortBy(searchSort("latest")).limit(safeLimit(limit, 50)).all()
        }
        return mapper.toDtos(selected, user)
    }
}
