package com.tgfeed.service

import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.UpdateVideoMetaRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.model.User
import com.tgfeed.model.Video
import com.tgfeed.model.VideoFavorite
import com.tgfeed.model.VideoLike
import com.tgfeed.model.VideoReport
import com.tgfeed.model.VideoView
import com.tgfeed.repository.VideoFavoriteRepository
import com.tgfeed.repository.VideoLikeRepository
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
    private val videoFavoriteRepository: VideoFavoriteRepository,
    private val videoReportRepository: VideoReportRepository,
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

            val caption = map["caption"]?.toString()?.trim()
            val category = map["category"]?.toString()?.trim()
            val tags = map["tags"]?.toString()?.trim()

            if (!caption.isNullOrBlank()) video.caption = caption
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

    fun byCategory(category: String, limit: Int, user: User?): List<VideoDto> {
        return videoRepository.videosByCategory(category.trim(), limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun popular(limit: Int, user: User?): List<VideoDto> {
        return videoRepository.popularVideos(limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    fun byTag(tag: String, limit: Int, user: User?): List<VideoDto> {
        return videoRepository.videosByTag(tag.trim(), limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun favorites(limit: Int, user: User): List<VideoDto> {
        val ids = videoFavoriteRepository.findAllByUserIdOrderByCreatedAtDesc(user.id)
            .map { it.videoId }
            .take(limit.coerceIn(1, 200))

        if (ids.isEmpty()) return emptyList()

        return videoRepository.videosByIds(ids, limit.coerceIn(1, 200))
            .map { toDto(it, user) }
    }

    fun recommended(limit: Int, user: User): List<VideoDto> {
        val likedIds = videoLikeRepository.likedVideoIds(user.id)
        val viewedIds = videoViewRepository.viewedVideoIds(user.id)
        val favoriteIds = videoFavoriteRepository.findAllByUserIdOrderByCreatedAtDesc(user.id).map { it.videoId }

        val seedIds = (likedIds + favoriteIds).distinct()

        if (seedIds.isEmpty()) {
            return videoRepository.popularVideos(limit.coerceIn(1, 50))
                .map { toDto(it, user) }
        }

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

        val result = mutableListOf<Video>()

        if (categories.isNotEmpty()) {
            result.addAll(videoRepository.popularVideosByCategories(categories, limit.coerceIn(1, 50)))
        }

        tags.forEach { tag ->
            result.addAll(videoRepository.videosByTag(tag, limit.coerceIn(1, 50)))
        }

        if (result.size < limit) {
            result.addAll(videoRepository.popularVideos(limit.coerceIn(1, 50)))
        }

        val blocked = viewedIds.toSet()

        return result
            .distinctBy { it.id }
            .filter { (it.id ?: -1L) !in blocked }
            .take(limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    @Transactional
    fun favorite(videoId: Long, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        if (videoFavoriteRepository.existsByUserIdAndVideoId(user.id, videoRealId)) {
            videoFavoriteRepository.deleteByUserIdAndVideoId(user.id, videoRealId)
        } else {
            videoFavoriteRepository.save(VideoFavorite(userId = user.id, videoId = videoRealId))
        }

        return toDto(videoRepository.save(video), user)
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

        return mapOf("status" to "reported")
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
        }

        return toDto(videoRepository.save(video), user)
    }

    @Transactional
    fun view(videoId: Long, user: User): VideoDto {
        val video = videoRepository.findById(videoId).orElseThrow {
            IllegalArgumentException("Video not found")
        }

        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        if (!videoViewRepository.existsByUserIdAndVideoId(user.id, videoRealId)) {
            videoViewRepository.save(VideoView(userId = user.id, videoId = videoRealId))
            video.views += 1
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

        return VideoDto(
            id = videoRealId,
            url = "/api/videos/$videoRealId/file",
            previewUrl = video.previewFileName?.let { "/api/videos/$videoRealId/preview" },
            telegramMessageId = video.telegramMessageId,
            caption = video.caption,
            views = video.views,
            likes = video.likes,
            likedByMe = likedByMe,
            viewedByMe = viewedByMe,
            favoriteByMe = favoriteByMe,
            durationSec = video.durationSec,
            category = video.category,
            tags = video.tags,
            createdAt = video.createdAt
        )
    }
}
