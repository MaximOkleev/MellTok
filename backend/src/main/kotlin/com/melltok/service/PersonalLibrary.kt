package com.melltok.service

import com.melltok.dto.VideoDto
import com.melltok.exception.*
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class CollectionDto(val id: Long, val name: String, val count: Long, val included: Boolean)
data class CollectionPage(val name: String, val items: List<VideoDto>, val nextCursor: Long?)

@Service
@Transactional
class PersonalLibrary(
    private val users: UserRepository,
    private val collections: CollectionRepository,
    private val items: CollectionItemRepository,
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService
) {
    private fun lock(user: User) {
        users.lockAccount(user.id) ?: throw NotFoundException("User not found")
    }

    private fun owned(user: User, id: Long) = collections.findByUserIdAndId(user.id, id)
        ?: throw NotFoundException("Collection not found")

    fun list(user: User, videoId: Long?) = collections.summaries(user.id, videoId ?: -1).map {
        CollectionDto(it.id, it.name, it.total, it.included > 0)
    }

    fun save(user: User, id: Long?, input: String, videoId: Long?): Long {
        lock(user)
        val name = input.trim().replace(Regex("""\s+"""), " ")
        if (name.length !in 1..80 || name.any { it.isISOControl() }) throw ValidationException("Invalid name")
        val key = name.lowercase()
        val row = id?.let { owned(user, it) } ?: VideoCollection(userId = user.id, name = name, nameKey = key)
        val duplicate = collections.findByUserIdAndNameKey(user.id, key)
        if (duplicate != null && duplicate.id != id) throw ConflictException("Collection already exists")
        row.name = name
        row.nameKey = key
        collections.save(row)
        if (id == null && videoId != null) add(row.id, videoId)
        return row.id
    }

    private fun add(id: Long, videoId: Long) {
        videos.requireActiveVideo(videoId)
        if (!items.existsByCollectionIdAndVideoId(id, videoId)) {
            items.save(CollectionItem(collectionId = id, videoId = videoId))
        }
    }

    fun membership(user: User, id: Long, videoId: Long, include: Boolean) {
        lock(user)
        owned(user, id)
        if (include) add(id, videoId) else items.deleteByCollectionIdAndVideoId(id, videoId)
    }

    fun remove(user: User, id: Long) {
        lock(user)
        val row = owned(user, id)
        items.deleteAllByCollectionId(id)
        collections.delete(row)
    }

    fun page(user: User, id: Long, before: Long?): CollectionPage {
        val row = owned(user, id)
        val entries = items.visible(id, user.id, before ?: Long.MAX_VALUE, PageRequest.of(0, 21))
        val selected = entries.take(20)
        val byId = videos.findAllById(selected.map { it.videoId }).associateBy { it.id }
        return CollectionPage(row.name, mapper.toDtos(selected.mapNotNull { byId[it.videoId] }, user),
            if (entries.size > 20) selected.last().id else null)
    }

    fun interests(user: User, replacement: List<String>? = null): List<String> {
        if (replacement != null) {
            lock(user)
            preferences.seedOnboarding(user, replacement)
        }
        return preferences.selectedInterests(user)
    }
}
