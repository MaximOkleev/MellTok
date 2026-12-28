package com.melltok.service

import com.melltok.dto.VideoDto
import com.melltok.exception.*
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort.Direction
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

private const val WATCH_LATER = "Посмотреть позже"
private val watchLaterKey = WATCH_LATER.lowercase()

data class CollectionDto(
    val id: Long, val name: String, val count: Long, val included: Boolean,
    val watchLater: Boolean, val resumeVideoId: Long?
)
data class CollectionPage(
    val name: String, val items: List<VideoDto>, val nextCursor: Long?,
    val watchLater: Boolean, val resumeVideoId: Long?
)

@Service
@Transactional
class PersonalLibrary(
    private val users: UserRepository,
    private val collections: CollectionRepository,
    private val items: CollectionItemRepository,
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val hidden: HiddenVideoRepository,
    private val preferences: PreferenceService
) {
    private fun lock(user: User) = users.lockAccount(user.id) ?: throw NotFoundException("User not found")

    private fun owned(user: User, id: Long) = collections.findByAccountIdAndId(user.id, id)
        ?: throw NotFoundException("Collection not found")

    fun list(user: User, videoId: Long?) = collections.summaries(user.id, videoId ?: -1).map {
        CollectionDto(it.id, it.name, it.total, it.included > 0, it.nameKey == watchLaterKey, it.resumeVideoId)
    }

    private fun editable(user: User, id: Long) = owned(user, id).also {
        if (it.nameKey == watchLaterKey) throw ValidationException("Watch later is a built-in collection")
    }

    fun save(user: User, id: Long?, input: String, videoId: Long?): Long {
        lock(user)
        val name = input.trim().replace(Regex("""\s+"""), " ")
        if (name.length !in 1..80 || name.any { it.isISOControl() }) throw ValidationException("Invalid name")
        val key = name.lowercase()
        val row = id?.let { editable(user, it) } ?: VideoCollection(account = user, name = name, nameKey = key)
        // Reserve the built-in name even before the first quick save.
        if (key == watchLaterKey) throw ConflictException("Collection already exists")
        val duplicate = collections.findByAccountIdAndNameKey(user.id, key)
        if (duplicate != null && duplicate.id != id) throw ConflictException("Collection already exists")
        row.name = name
        row.nameKey = key
        collections.save(row)
        if (id == null && videoId != null) add(row, videos.requireActiveVideo(videoId))
        return row.id
    }

    private fun add(row: VideoCollection, video: Video) {
        if (!items.existsByCollectionIdAndVideoId(row.id, requireNotNull(video.id))) {
            items.save(CollectionItem(collection = row, video = video))
        }
    }

    fun watchLater(user: User, videoId: Long): Long {
        lock(user)
        val video = videos.requireActiveVideo(videoId)
        // Reuse a collection with the same normalized name from older accounts.
        val row = collections.findByAccountIdAndNameKey(user.id, watchLaterKey)
            ?: collections.save(VideoCollection(account = user, name = WATCH_LATER, nameKey = watchLaterKey))
        add(row, video)
        return row.id
    }

    fun membership(user: User, id: Long, videoId: Long, include: Boolean) {
        lock(user)
        val row = owned(user, id)
        if (include) add(row, videos.requireActiveVideo(videoId)) else items.deleteByCollectionIdAndVideoId(id, videoId)
    }

    fun remove(user: User, id: Long) {
        lock(user)
        collections.delete(editable(user, id))
    }

    private fun member(user: User, id: Long, videoId: Long): CollectionItem {
        owned(user, id)
        return items.visibleItem(id, user.id, videoId) ?: throw NotFoundException("Collection item not found")
    }

    fun move(user: User, id: Long, videoId: Long, targetCollectionId: Long) {
        lock(user)
        val source = member(user, id, videoId)
        if (targetCollectionId == id) throw ValidationException("Select a different collection")
        val target = owned(user, targetCollectionId)
        add(target, source.video)
        items.delete(source)
    }

    fun reorder(user: User, id: Long, videoId: Long, direction: String) {
        lock(user)
        val item = member(user, id, videoId)
        val position = item.sortPosition
        val neighbor = when (direction) {
            "up" -> items.visible(id, user.id, position, Long.MAX_VALUE, PageRequest.of(0, 1, Direction.ASC, "sortPosition"))
            "down" -> items.visible(id, user.id, 0, position, PageRequest.of(0, 1, Direction.DESC, "sortPosition"))
            else -> throw ValidationException("Invalid direction")
        }.firstOrNull() ?: return
        item.sortPosition = neighbor.sortPosition
        neighbor.sortPosition = position
    }

    fun resume(user: User, id: Long, videoId: Long) {
        lock(user)
        val item = member(user, id, videoId)
        if (item.resumePoint) return
        items.findByCollectionIdAndResumePointTrue(id)?.let {
            it.resumePoint = false
            items.flush() // Release the partial unique index before assigning a new marker.
        }
        item.resumePoint = true
    }

    fun page(user: User, id: Long, before: Long?, resume: Boolean = false): CollectionPage {
        val row = owned(user, id)
        val marker = items.visibleResume(id, user.id)
        val cursor = before ?: marker?.takeIf { resume }?.let { it.sortPosition + 1 } ?: Long.MAX_VALUE
        val entries = items.visible(id, user.id, 0, cursor, PageRequest.of(0, 21, Direction.DESC, "sortPosition"))
        val selected = entries.take(20)
        return CollectionPage(row.name, mapper.toDtos(selected.map { it.video }, user),
            if (entries.size > 20) selected.last().sortPosition else null,
            row.nameKey == watchLaterKey, marker?.video?.id)
    }

    fun interests(user: User, replacement: List<String>? = null): List<String> {
        if (replacement != null) {
            lock(user)
            preferences.seedOnboarding(user, replacement)
        }
        return preferences.selectedInterests(user)
    }

    @Transactional(readOnly = true)
    fun learned(user: User): List<String> {
        val since = user.preferencesResetAt ?: java.time.Instant.EPOCH
        val profile = preferences.recommendationProfile(user.id, hidden.findAllByUserIdAndCreatedAtAfter(user.id, since))
        val selected = preferences.selectedInterests(user).toSet()
        return profile.weights.entries.filter { it.value > 0.25 && it.key.second !in selected }
            .sortedWith(compareByDescending<Map.Entry<Pair<PreferenceType, String>, Double>> { it.value }
                .thenBy { it.key.second })
            .map { it.key.second }.distinct().take(5)
    }

    fun resetLearnedInterests(user: User): List<String> {
        val account = lock(user)
        preferences.resetLearned(account)
        return preferences.selectedInterests(account)
    }
}
