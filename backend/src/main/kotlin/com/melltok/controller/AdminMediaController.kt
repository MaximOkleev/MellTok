package com.melltok.controller

import com.melltok.service.AdminMediaGrantService
import com.melltok.service.VideoMediaService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.core.io.Resource
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Administration")
@RestController
@RequestMapping("/api/admin/media")
class AdminMediaController(
    private val videoMedia: VideoMediaService,
    private val grants: AdminMediaGrantService,
    private val responses: MediaResponseFactory,
    private val auth: com.melltok.service.AuthService,
    private val accessPolicy: com.melltok.config.AccessPolicy
) {
    @Operation(summary = "Получить административное превью видео", operationId = "getAdminVideoPreview")
    @GetMapping("/{id}/preview")
    fun preview(@PathVariable id: Long, @RequestParam(required = false) grant: String?,
                @RequestHeader("Authorization", required = false) authorization: String?): ResponseEntity<Resource> {
        grants.requireValid(grant, id, if (accessPolicy.closed) auth.requireAdminSession(authorization).id else null)
        return responses.image(videoMedia.adminPreview(id), privateContent = true)
    }

    @Operation(summary = "Получить административный лист миниатюр", operationId = "getAdminVideoThumbnailSheet")
    @GetMapping("/{id}/thumbnail-sheet")
    fun thumbnailSheet(@PathVariable id: Long, @RequestParam(required = false) grant: String?,
                @RequestHeader("Authorization", required = false) authorization: String?): ResponseEntity<Resource> {
        grants.requireValid(grant, id, if (accessPolicy.closed) auth.requireAdminSession(authorization).id else null)
        return responses.image(videoMedia.adminThumbnailSheet(id), privateContent = true)
    }

    @Operation(summary = "Получить административный видеофайл", operationId = "getAdminVideoFile")
    @GetMapping("/{id}/file", headers = ["!Range"])
    fun file(@PathVariable id: Long, @RequestParam(required = false) grant: String?,
                @RequestHeader("Authorization", required = false) authorization: String?): ResponseEntity<Resource> {
        grants.requireValid(grant, id, if (accessPolicy.closed) auth.requireAdminSession(authorization).id else null)
        return responses.file(videoMedia.adminFile(id), privateContent = true)
    }

    @Operation(summary = "Получить фрагмент административного видеофайла", operationId = "getAdminVideoFileRange")
    @GetMapping("/{id}/file", headers = ["Range"])
    fun fileRange(
        @PathVariable id: Long,
        @RequestParam(required = false) grant: String?,
        @RequestHeader(HttpHeaders.RANGE) rangeHeader: String,
        @RequestHeader("Authorization", required = false) authorization: String?
    ): ResponseEntity<Resource> {
        grants.requireValid(grant, id, if (accessPolicy.closed) auth.requireAdminSession(authorization).id else null)
        return responses.fileRange(videoMedia.adminFile(id), rangeHeader, privateContent = true)
    }
}
