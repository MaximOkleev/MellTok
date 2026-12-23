package com.melltok.service

import com.melltok.dto.VideoDto
import com.melltok.exception.ValidationException
import com.melltok.model.User
import com.melltok.model.Video
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

data class LibraryPage(val items: List<VideoDto>, val nextCursor: String?)

private enum class Library(val entity: String, val timestamp: String) {
    FAVORITES("VideoFavorite", "createdAt"),
    HISTORY("VideoView", "createdAt"),
    CONTINUE("VideoProgress", "lastOpenedAt")
}

@Service
@Transactional(readOnly = true)
class VideoLibraryService(private val em: EntityManager, private val mapper: VideoMapperService) {
    fun favorites(limit: Int, user: User) = page("favorites", limit, null, user).items
    fun history(limit: Int, user: User) = page("history", limit, null, user).items
    fun continueWatching(limit: Int, user: User) = page("continue", limit, null, user).items

    fun page(section: String, limit: Int, cursor: String?, user: User): LibraryPage {
        val library = Library.entries.firstOrNull { it.name.equals(section, true) }
            ?: throw ValidationException("Unknown library section")
        val size = safeLimit(limit, 100)
        val position = cursor?.let { parseCursor(it) }
        // Only enum constants are interpolated. The boundary survives deletion of the previous row.
        val time = "e.${library.timestamp}"
        val unfinished = if (library == Library.CONTINUE) "and e.completed = false and e.positionSec >= 5" else ""
        val boundary = if (position == null) "" else "and ($time, e.videoId) < (:before, :id)"
        val query = em.createQuery("""
            select v as video, $time as eventTime
            from ${library.entity} e join Video v on v.id = e.videoId
            where e.userId = :userId and v.status = ACTIVE and v.processingStatus = READY
              $unfinished
              $boundary
              and not exists (select h.id from HiddenVideo h where h.userId = :userId and h.videoId = v.id)
              and not exists (select r.id from VideoReport r where r.userId = :userId and r.videoId = v.id and r.status = OPEN)
            order by $time desc, e.videoId desc
        """, Tuple::class.java).setParameter("userId", user.id).setMaxResults(size + 1)
        if (position != null) query.setParameter("before", position.first).setParameter("id", position.second)
        val rows = query.resultList
        val videos = rows.take(size).map { it.get("video", Video::class.java) }
        val next = if (rows.size > size) {
            val at = rows[size - 1].get("eventTime", Instant::class.java)
            "$at|${videos.last().id}"
        } else null
        return LibraryPage(mapper.toDtos(videos, user), next)
    }

    private fun parseCursor(cursor: String): Pair<Instant, Long> {
        val id = cursor.substringAfter('|', "").toLongOrNull()
        val at = runCatching { Instant.parse(cursor.substringBefore('|')) }.getOrNull()
        if (id == null || id <= 0 || at == null || at.epochSecond !in 0L..253402300799L) {
            throw ValidationException("Invalid library cursor")
        }
        return at to id
    }
}
