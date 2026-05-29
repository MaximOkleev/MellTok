package com.tgfeed.service

import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.model.User
import com.tgfeed.model.Video
import com.tgfeed.model.VideoLike
import com.tgfeed.model.VideoView
import com.tgfeed.repository.VideoLikeRepository
import com.tgfeed.repository.VideoRepository
import com.tgfeed.repository.VideoViewRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.nio.file.Path

@Service
class VideoService(
    private val videoRepository: VideoRepository,
    private val videoLikeRepository: VideoLikeRepository,
    private val videoViewRepository: VideoViewRepository,
    @Value("\${app.video-dir:/videos}") private val videoDir: String
) {
    fun search(query: String, limit: Int, user: User?): List<VideoDto> {
        val clean = query.trim()
        if (clean.isBlank()) return feed(limit, user)

        return videoRepository.searchVideos(clean, limit.coerceIn(1, 50))
            .map { toDto(it, user) }
    }

    @Transactional
    fun updateMeta(videoId: Long, request: com.tgfeed.dto.UpdateVideoMetaRequest, user: User): VideoDto {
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

        videoRepository.delete(video)

        val path = Path.of(videoDir, video.storedFileName)
        if (Files.exists(path)) {
            Files.delete(path)
        }
    }

    fun feed(limit: Int, user: User?): List<VideoDto> {
        return videoRepository.randomVideos(limit.coerceIn(1, 50))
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
                originalFileName = request.originalFileName,
                sourceChatId = request.sourceChatId,
                sizeBytes = request.sizeBytes,
                durationSec = request.durationSec,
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

    private fun toDto(video: Video, user: User?): VideoDto {
        val videoRealId = video.id ?: throw IllegalArgumentException("Video id is null")

        val likedByMe = user?.let {
            videoLikeRepository.existsByUserIdAndVideoId(it.id, videoRealId)
        } ?: false

        val viewedByMe = user?.let {
            videoViewRepository.existsByUserIdAndVideoId(it.id, videoRealId)
        } ?: false

        return VideoDto(
            id = videoRealId,
            url = "/api/videos/$videoRealId/file",
            telegramMessageId = video.telegramMessageId,
            caption = video.caption,
            views = video.views,
            likes = video.likes,
            likedByMe = likedByMe,
            viewedByMe = viewedByMe,
            durationSec = video.durationSec,
            createdAt = video.createdAt,
            category = video.category,
            tags = video.tags,
        )
    }
}