package com.tgfeed.service

import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.VideoDto
import com.tgfeed.model.Video
import com.tgfeed.model.VideoView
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
    private val videoViewRepository: VideoViewRepository,
    @Value("\${app.base-url:http://localhost:8080}") private val baseUrl: String,
    @Value("\${app.video-dir:/data/videos}") private val videoDir: String
) {
    fun feed(limit: Int): List<VideoDto> {
        val safeLimit = limit.coerceIn(1, 100)
        return videoRepository.randomVideos(safeLimit).map { it.toDto() }
    }

    fun getVideo(id: Long): Video = videoRepository.findById(id)
        .orElseThrow { NoSuchElementException("Video not found") }

    fun getVideoPath(video: Video): Path = Path.of(videoDir, video.storedFileName)

    fun existsOnDisk(video: Video): Boolean = Files.exists(getVideoPath(video))

    @Transactional
    fun importVideo(request: ImportVideoRequest): Pair<Boolean, VideoDto> {
        val existing = request.telegramMessageId?.let { videoRepository.findByTelegramMessageId(it) }
        if (existing != null) {
            return false to existing.toDto()
        }

        val video = Video(
            telegramMessageId = request.telegramMessageId,
            storedFileName = request.storedFileName,
            originalFileName = request.originalFileName,
            sourceChatId = request.sourceChatId,
            sizeBytes = request.sizeBytes,
            durationSec = request.durationSec,
            caption = request.caption
        )

        return true to videoRepository.save(video).toDto()
    }

    @Transactional
    fun markViewed(videoId: Long, userKey: String?) {
        val normalizedUser = userKey?.takeIf { it.isNotBlank() } ?: "anonymous"
        val video = getVideo(videoId)

        if (!videoViewRepository.existsByUserKeyAndVideoId(normalizedUser, videoId)) {
            videoViewRepository.save(VideoView(userKey = normalizedUser, videoId = videoId))
        }

        video.views += 1
        videoRepository.save(video)
    }

    @Transactional
    fun like(videoId: Long) {
        val video = getVideo(videoId)
        video.likes += 1
        videoRepository.save(video)
    }

    private fun Video.toDto(): VideoDto = VideoDto(
        id = id ?: 0,
        url = "${baseUrl.trimEnd('/')}/api/videos/${id}/stream",
        telegramMessageId = telegramMessageId,
        caption = caption,
        views = views,
        likes = likes,
        durationSec = durationSec,
        createdAt = createdAt
    )
}
