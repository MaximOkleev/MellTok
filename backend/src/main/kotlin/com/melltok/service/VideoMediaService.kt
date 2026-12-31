package com.melltok.service

import com.melltok.dto.*
import com.melltok.model.*
import com.melltok.repository.*
import org.springframework.stereotype.Service

@Service
class VideoMediaService(
    private val videos: VideoRepository,
    private val mapper: VideoMapperService,
    private val files: VideoFileService
) {
    fun getAdminVideoById(videoId: Long, user: User): VideoDto = mapper.toDto(videos.requireAdminMedia(videoId), user)

    fun file(videoId: Long): MediaRead = files.openCatalog(videos.requirePublicMedia(videoId))

    fun preview(videoId: Long): ByteArray {
        val video = videos.requirePublicMedia(videoId)
        return files.readCatalogImage(video, video.previewFileName)
    }

    fun thumbnailSheet(videoId: Long): ByteArray {
        val video = videos.requirePublicMedia(videoId)
        return files.readCatalogImage(video, video.thumbnailSheetFileName)
    }

    fun adminFile(videoId: Long): MediaRead = files.openCatalog(videos.requireAdminMedia(videoId))

    fun adminPreview(videoId: Long): ByteArray {
        val video = videos.requireAdminMedia(videoId)
        return files.readCatalogImage(video, video.previewFileName)
    }

    fun adminThumbnailSheet(videoId: Long): ByteArray {
        val video = videos.requireAdminMedia(videoId)
        return files.readCatalogImage(video, video.thumbnailSheetFileName)
    }
}
