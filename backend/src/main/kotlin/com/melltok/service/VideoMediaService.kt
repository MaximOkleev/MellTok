package com.melltok.service

import com.melltok.dto.*
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.stereotype.Service
import java.nio.file.Path

@Service
class VideoMediaService(
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val files: VideoFileService
) {
    fun getAdminVideoById(videoId: Long, user: User): VideoDto = mapper.toDto(videos.requireAdminMedia(videoId), user)

    fun file(videoId: Long): Path = files.resolveCatalog(videos.requirePublicMedia(videoId))

    fun preview(videoId: Long): Path {
        val video = videos.requirePublicMedia(videoId)
        return files.resolveCatalogImage(video, video.previewFileName)
    }

    fun thumbnailSheet(videoId: Long): Path {
        val video = videos.requirePublicMedia(videoId)
        return files.resolveCatalogImage(video, video.thumbnailSheetFileName)
    }

    fun adminFile(videoId: Long): Path = files.resolveCatalog(videos.requireAdminMedia(videoId))

    fun adminPreview(videoId: Long): Path {
        val video = videos.requireAdminMedia(videoId)
        return files.resolveCatalogImage(video, video.previewFileName)
    }

    fun adminThumbnailSheet(videoId: Long): Path {
        val video = videos.requireAdminMedia(videoId)
        return files.resolveCatalogImage(video, video.thumbnailSheetFileName)
    }
}
