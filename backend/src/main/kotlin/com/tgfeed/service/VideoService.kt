package com.tgfeed.service

import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.UpdateVideoMetaRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.dto.VideoProgressRequest
import com.tgfeed.model.User
import com.tgfeed.model.Video
import com.tgfeed.model.VideoFavorite
import com.tgfeed.model.VideoLike
import com.tgfeed.model.VideoProgress
import com.tgfeed.model.VideoReport
import com.tgfeed.model.VideoReportStatus
import com.tgfeed.model.VideoView
import com.tgfeed.repository.UserPreferenceRepository
import com.tgfeed.repository.VideoFavoriteRepository
import com.tgfeed.repository.VideoLikeRepository
import com.tgfeed.repository.VideoProgressRepository
import com.tgfeed.repository.VideoRepository
import com.tgfeed.repository.VideoReportRepository
import com.tgfeed.repository.VideoViewRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.client.RestTemplate
import java.nio.file.Files
import java.nio.file.Path

@Service
class VideoService(
    private val videoRepository: VideoRepository,
    private val videoLikeRepository: VideoLikeRepository,
    private val videoViewRepository: VideoViewRepository,
    private val videoProgressRepository: VideoProgressRepository,
    private val videoFavoriteRepository: VideoFavoriteRepository,
    private val videoReportRepository: VideoReportRepository,
    private val userPreferenceRepository: UserPreferenceRepository,
    private val restTemplate: RestTemplate,
    @Value("\${app.video-dir:/videos}") private val videoDir: String,
    @Value("\${IMPORTER_URL:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${IMPORT_TOKEN:dev-import-token}") private val importToken: String
) {
    fun search(query: String, limit: Int, user: User?): List<VideoDto> {
        val clean = query.trim()
        if (clean.isBlank()) return feed(limit, user)

        return videoRepository.searchVideos(clean, limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    @Transactional
    fun updateMeta(videoId: Long, request: UpdateVideoMetaRequest, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        video.caption = request.caption
        video.category = request.category
        video.tags = request.tags

        return toDto(videoRepository.save(video), user)
    }

    @Transactional
    fun deleteVideo(videoId: Long) {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        deleteFiles(video)
        videoRepository.delete(video)
    }

    @Transactional
    fun deleteVideos(videoIds: List<Long>): Int {
        val uniqueIds = videoIds.distinct()
        var deleted = 0

        uniqueIds.forEach { id ->
            val video = videoRepository.findById(id).orElse(null) ?: return@forEach
            deleteFiles(video)
            videoRepository.delete(video)
            deleted++
        }

        return deleted
    }

    @Transactional
    fun bulkUpdateMeta(videoIds: List<Long>, category: String?, tagToAdd: String?): Int {
        val uniqueIds = videoIds.distinct()
        var updated = 0

        uniqueIds.forEach { id ->
            val video = videoRepository.findById(id).orElse(null) ?: return@forEach

            if (!category.isNullOrBlank()) {
                video.category = category.trim()
            }

            if (!tagToAdd.isNullOrBlank()) {
                val currentTags = video.tags
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() }
                    ?.toMutableList()
                    ?: mutableListOf()

                val cleanTag = tagToAdd.trim()

                if (currentTags.none { it.equals(cleanTag, ignoreCase = true) }) {
                    currentTags.add(cleanTag)
                }

                video.tags = currentTags.joinToString(", ")
            }

            videoRepository.save(video)
            updated++
        }

        return updated
    }

    @Transactional
    fun analyzeVideos(videoIds: List<Long>, user: User): Map<String, Any> {
        val uniqueIds = videoIds.distinct().take(100)
        if (uniqueIds.isEmpty()) {
            return mapOf("status" to "empty", "updated" to 0, "videos" to emptyList<VideoDto>())
        }

        val videos = uniqueIds.mapNotNull { id ->
            videoRepository.findById(id).orElse(null)
        }

        if (videos.isEmpty()) {
            return mapOf("status" to "not_found", "updated" to 0, "videos" to emptyList<VideoDto>())
        }

        val payload = mapOf(
            "videos" to videos.map { video ->
                mapOf(
                    "id" to (video.id ?: 0L),
                    "telegramMessageId" to video.telegramMessageId,
                    "storedFileName" to video.storedFileName,
                    "previewFileName" to video.previewFileName
                )
            }
        )

        val headers = HttpHeaders()
        headers.contentType = MediaType.APPLICATION_JSON
        headers.set("X-Import-Token", importToken)

        val response = restTemplate.postForObject(
            "${importerUrl.trimEnd('/')}/analyze-existing",
            HttpEntity(payload, headers),
            Map::class.java
        ) ?: emptyMap<Any, Any>()

        val items = response["videos"] as? List<*> ?: emptyList<Any>()
        val updatedDtos = mutableListOf<VideoDto>()

        items.forEach { item ->
            val map = item as? Map<*, *> ?: return@forEach
            val id = (map["id"] as? Number)?.toLong() ?: return@forEach

            val video = videoRepository.findById(id).orElse(null) ?: return@forEach

            val category = map["category"]?.toString()?.trim()
            val tags = map["tags"]?.toString()?.trim()

            // Название больше не перезаписываем через AI, чтобы не портить нормальные подписи.
            if (!category.isNullOrBlank()) video.category = category
            if (!tags.isNullOrBlank()) video.tags = tags

            updatedDtos.add(toDto(videoRepository.save(video), user))
        }

        return mapOf(
            "status" to "analyzed",
            "updated" to updatedDtos.size,
            "videos" to updatedDtos
        )
    }

    fun feed(limit: Int, user: User?): List<VideoDto> {
        return videoRepository.randomVideos(limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    fun latest(limit: Int, user: User?): List<VideoDto> {
        return videoRepository.latestVideos(limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun popular(limit: Int, user: User?): List<VideoDto> {
        return videoRepository.popularVideos(limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    fun byCategory(category: String, limit: Int, user: User?): List<VideoDto> {
        return videoRepository.videosByCategory(category.trim(), limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun byTag(tag: String, limit: Int, user: User?): List<VideoDto> {
        return videoRepository.videosByTag(tag.trim(), limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun favorites(limit: Int, user: User): List<VideoDto> {
        val safeLimit = limit.coerceIn(1, 200)

        val ids = videoFavoriteRepository.findAllByUserIdOrderByCreatedAtDesc(user.id)
            .map { it.videoId }
            .take(safeLimit)

        if (ids.isEmpty()) return emptyList()

        val videosById = videoRepository.videosByIds(ids, safeLimit)
            .associateBy { it.id }

        return ids
            .mapNotNull { videosById[it] }
            .map { toDto(it, user) }
    }

    fun history(limit: Int, user: User): List<VideoDto> {
        val safeLimit = limit.coerceIn(1, 200)

        val ids = videoViewRepository.historyVideoIds(user.id)
            .distinct()
            .take(safeLimit)

        if (ids.isEmpty()) return emptyList()

        val videosById = videoRepository.videosByIds(ids, safeLimit)
            .associateBy { it.id }

        return ids
            .mapNotNull { videosById[it] }
            .map { toDto(it, user) }
    }

    fun continueWatching(limit: Int, user: User): List<VideoDto> {
        val safeLimit = limit.coerceIn(1, 200)

        val ids = videoProgressRepository.continueWatchingVideoIds(user.id)
            .distinct()
            .take(safeLimit)

        if (ids.isEmpty()) return emptyList()

        val videosById = videoRepository.videosByIds(ids, safeLimit)
            .associateBy { it.id }

        return ids
            .mapNotNull { videosById[it] }
            .map { toDto(it, user) }
    }

    fun recommended(limit: Int, user: User): List<VideoDto> {
        val safeLimit = limit.coerceIn(1, 50)

        val preferredCategories = userPreferenceRepository.findTopCategoriesByUserId(user.id)
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)

        val viewedIds = videoViewRepository.viewedVideoIds(user.id)
        val blockedViewedIds = viewedIds.toSet()

        val result = mutableListOf<Video>()

        preferredCategories.forEach { category ->
            if (result.size < safeLimit) {
                result.addAll(videoRepository.popularVideosByCategories(listOf(category), safeLimit))
            }
        }

        val likedIds = videoLikeRepository.likedVideoIds(user.id)
        val favoriteIds = videoFavoriteRepository.findAllByUserIdOrderByCreatedAtDesc(user.id).map { it.videoId }
        val seedIds = (likedIds + favoriteIds).distinct()

        if (seedIds.isNotEmpty()) {
            val seedVideos = videoRepository.videosByIds(seedIds, 100)

            val tags = seedVideos
                .flatMap { (it.tags ?: "").split(",") }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(5)

            val categories = seedVideos
                .mapNotNull { it.category?.trim()?.lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(4)

            categories.forEach { category ->
                if (result.size < safeLimit) {
                    result.addAll(videoRepository.popularVideosByCategories(listOf(category), safeLimit))
                }
            }

            tags.forEach { tag ->
                if (result.size < safeLimit) {
                    result.addAll(videoRepository.videosByTag(tag, safeLimit))
                }
            }
        }

        if (result.size < safeLimit) {
            result.addAll(videoRepository.popularVideos(safeLimit))
        }

        val negativePreferences = userPreferenceRepository.findNegativePreferencesByUserId(user.id)

        val blockedCategories = negativePreferences
            .filter { !it.startsWith("tag:") }
            .map { it.lowercase() }
            .toSet()

        val blockedTags = negativePreferences
            .filter { it.startsWith("tag:") }
            .map { it.removePrefix("tag:").lowercase() }
            .toSet()

        return result
            .distinctBy { it.id }
            .filter { (it.id ?: -1L) !in blockedViewedIds }
            .filter { video ->
                val category = video.category?.trim()?.lowercase()
                category == null || category !in blockedCategories
            }
            .filter { video ->
                val tags = (video.tags ?: "")
                    .split(",")
                    .map { it.trim().lowercase() }
                    .filter { it.isNotBlank() }

                tags.none { it in blockedTags }
            }
            .take(safeLimit)
            .map { toDto(it, user) }
    }

    @Transactional
    fun importVideo(request: ImportVideoRequest): Pair<Boolean, VideoDto> {
        val existing = request.telegramMessageId?.let {
            videoRepository.findByTelegramMessageId(it)
        }

        if (existing != null) {
            return Pair(false, toDto(existing, null))
        }

        val path = Path.of(videoDir, request.storedFileName)
        if (!Files.exists(path)) {
            throw IllegalArgumentException("Video file not found: $path")
        }

        val video = videoRepository.save(
            Video(
                telegramMessageId = request.telegramMessageId,
                storedFileName = request.storedFileName,
                previewFileName = request.previewFileName,
                originalFileName = request.originalFileName,
                sourceChatId = request.sourceChatId,
                sizeBytes = request.sizeBytes,
                durationSec = request.durationSec,
                category = request.category,
                tags = request.tags,
                caption = request.caption
            )
        )

        return Pair(true, toDto(video, null))
    }

    @Transactional
    fun like(videoId: Long, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        if (!videoLikeRepository.existsByUserIdAndVideoId(user.id, videoRealId)) {
            videoLikeRepository.save(VideoLike(userId = user.id, videoId = videoRealId))
            video.likes += 1
            adjustPreference(user, video, 3)
            adjustTagPreferences(user, video, 1)
        }

        return toDto(videoRepository.save(video), user)
    }

    @Transactional
    fun favorite(videoId: Long, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        if (videoFavoriteRepository.existsByUserIdAndVideoId(user.id, videoRealId)) {
            videoFavoriteRepository.deleteByUserIdAndVideoId(user.id, videoRealId)
            adjustPreference(user, video, -5)
        } else {
            videoFavoriteRepository.save(VideoFavorite(userId = user.id, videoId = videoRealId))
            adjustPreference(user, video, 5)
            adjustTagPreferences(user, video, 2)
        }

        return toDto(videoRepository.save(video), user)
    }

    @Transactional
    fun notInterested(videoId: Long, user: User): Map<String, Any> {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        adjustPreference(user, video, -10)
        adjustTagPreferences(user, video, -3)

        return mapOf(
            "status" to "not_interested",
            "videoId" to videoRealId
        )
    }

    @Transactional
    fun report(videoId: Long, user: User, reason: String): Map<String, Any> {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")
        val cleanReason = reason.trim().ifBlank { "Другое" }.take(200)

        videoReportRepository.save(
            VideoReport(
                userId = user.id,
                videoId = videoRealId,
                reason = cleanReason
            )
        )

        adjustPreference(user, video, -10)
        adjustTagPreferences(user, video, -3)

        return mapOf("status" to "reported")
    }

    @Transactional
    fun saveProgress(videoId: Long, user: User, request: VideoProgressRequest): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        val safePosition = request.positionSec.coerceAtLeast(0)
        val knownDuration = request.durationSec
            ?.takeIf { it > 0 }
            ?: video.durationSec

        val completed = knownDuration != null && knownDuration > 0 &&
            safePosition >= (knownDuration * 0.9).toInt()

        val progress = videoProgressRepository.findByUserIdAndVideoId(user.id, videoRealId)

        if (progress == null) {
            videoProgressRepository.save(
                VideoProgress(
                    userId = user.id,
                    videoId = videoRealId,
                    positionSec = safePosition,
                    durationSec = knownDuration,
                    completed = completed
                )
            )
        } else {
            progress.positionSec = safePosition
            progress.durationSec = knownDuration
            progress.completed = completed
            progress.updatedAt = java.time.Instant.now()
            videoProgressRepository.save(progress)
        }

        if (video.durationSec == null && knownDuration != null && knownDuration > 0) {
            video.durationSec = knownDuration
        }

        return toDto(videoRepository.save(video), user)
    }

    @Transactional
    fun view(videoId: Long, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        val existingView = videoViewRepository.findByUserIdAndVideoId(user.id, videoRealId)

        if (existingView == null) {
            videoViewRepository.save(VideoView(userId = user.id, videoId = videoRealId))
            video.views += 1
            adjustPreference(user, video, 1)
        } else {
            existingView.createdAt = java.time.Instant.now()
            videoViewRepository.save(existingView)
        }

        return toDto(videoRepository.save(video), user)
    }

    fun file(videoId: Long): Path {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val path = Path.of(videoDir, video.storedFileName)
        if (!Files.exists(path)) {
            throw IllegalArgumentException("Video file not found: $path")
        }

        return path
    }

    fun preview(videoId: Long): Path {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val previewName = video.previewFileName
            ?: throw IllegalArgumentException("Preview not found")

        val path = Path.of(videoDir, previewName)
        if (!Files.exists(path)) {
            throw IllegalArgumentException("Preview file not found: $path")
        }

        return path
    }

    private fun deleteFiles(video: Video) {
        val videoPath = Path.of(videoDir, video.storedFileName)
        if (Files.exists(videoPath)) {
            Files.delete(videoPath)
        }

        val previewName = video.previewFileName
        if (previewName != null) {
            val previewPath = Path.of(videoDir, previewName)
            if (Files.exists(previewPath)) {
                Files.delete(previewPath)
            }
        }
    }

    private fun adjustTagPreferences(user: User, video: Video, delta: Int) {
        val tags = (video.tags ?: "")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        tags.forEach { tag ->
            adjustPreferenceKey(user, "tag:${tag.lowercase()}", delta)
        }
    }

    private fun adjustPreference(user: User, video: Video, delta: Int) {
        val category = video.category?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return

        adjustPreferenceKey(user, category, delta)
    }

    private fun adjustPreferenceKey(user: User, key: String, delta: Int) {
        val cleanKey = key.trim()
            .takeIf { it.isNotBlank() }
            ?: return

        val preference = userPreferenceRepository.findByUserIdAndCategoryIgnoreCase(user.id, cleanKey)

        if (preference == null) {
            userPreferenceRepository.save(
                com.tgfeed.model.UserPreference(
                    userId = user.id,
                    category = cleanKey,
                    score = delta
                )
            )
            return
        }

        preference.score += delta
        preference.updatedAt = java.time.Instant.now()
        userPreferenceRepository.save(preference)
    }

    private fun toDto(video: Video, user: User?): VideoDto {
        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        val likedByMe = user?.let {
            videoLikeRepository.existsByUserIdAndVideoId(it.id, videoRealId)
        } ?: false

        val viewedByMe = user?.let {
            videoViewRepository.existsByUserIdAndVideoId(it.id, videoRealId)
        } ?: false

        val favoriteByMe = user?.let {
            videoFavoriteRepository.existsByUserIdAndVideoId(it.id, videoRealId)
        } ?: false

        val progress = user?.let {
            videoProgressRepository.findByUserIdAndVideoId(it.id, videoRealId)
        }

        val progressSec = progress?.positionSec
        val progressDuration = progress?.durationSec ?: video.durationSec
        val progressPercent = if (progressSec != null && progressDuration != null && progressDuration > 0) {
            ((progressSec.toDouble() / progressDuration.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
        } else {
            null
        }

        val favoritesCount = videoFavoriteRepository.countByVideoId(videoRealId)
        val reportsCount = videoReportRepository.countByVideoIdAndStatus(videoRealId, VideoReportStatus.OPEN)
        val rating = video.views + video.likes * 3 + favoritesCount * 5 - reportsCount * 10

        return VideoDto(
            id = videoRealId,
            url = "/api/videos/$videoRealId/file",
            previewUrl = video.previewFileName?.let { "/api/videos/$videoRealId/preview" },
            telegramMessageId = video.telegramMessageId,
            caption = video.caption,
            views = video.views,
            likes = video.likes,
            favoritesCount = favoritesCount,
            reportsCount = reportsCount,
            rating = rating,
            likedByMe = likedByMe,
            viewedByMe = viewedByMe,
            favoriteByMe = favoriteByMe,
            progressSec = progressSec,
            progressPercent = progressPercent,
            durationSec = video.durationSec,
            category = video.category,
            tags = video.tags,
            createdAt = video.createdAt
        )
    }
}
