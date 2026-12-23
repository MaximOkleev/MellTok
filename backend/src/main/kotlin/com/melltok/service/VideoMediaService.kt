package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.NotFoundException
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

    fun file(videoId: Long): Path = files.resolveExisting(videos.requirePublicMedia(videoId).storedFileName)

    fun preview(videoId: Long): Path {
        val name = videos.requirePublicMedia(videoId).previewFileName ?: throw NotFoundException("Preview not found")
        return files.resolveExisting(name)
    }

    fun thumbnailSheet(videoId: Long): Path {
        val name = videos.requirePublicMedia(videoId).thumbnailSheetFileName ?: throw NotFoundException("Thumbnail sheet not found")
        return files.resolveExisting(name)
    }

    fun adminFile(videoId: Long): Path = files.resolveExisting(videos.requireAdminMedia(videoId).storedFileName)

    fun adminPreview(videoId: Long): Path {
        val name = videos.requireAdminMedia(videoId).previewFileName ?: throw NotFoundException("Preview not found")
        return files.resolveExisting(name)
    }

    fun adminThumbnailSheet(videoId: Long): Path {
        val name = videos.requireAdminMedia(videoId).thumbnailSheetFileName ?: throw NotFoundException("Thumbnail sheet not found")
        return files.resolveExisting(name)
    }
}
