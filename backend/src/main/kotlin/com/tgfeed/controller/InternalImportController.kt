package com.tgfeed.controller

import com.tgfeed.dto.ImportVideoRequest
import com.tgfeed.dto.ImportVideoResponse
import com.tgfeed.service.VideoService
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/internal")
class InternalImportController(
    private val videoService: VideoService,
    @Value("\${importer.token:change-this-import-token}") private val importToken: String
) {
    @PostMapping
    fun importVideo(
        @RequestHeader("X-Import-Token", required = false) token: String?,
        @RequestBody request: ImportVideoRequest
    ): ResponseEntity<Any> {
        if (token != importToken) {
            return ResponseEntity.status(403).body(mapOf("error" to "Bad import token"))
        }

        return try {
            val result = videoService.importVideo(request)
            ResponseEntity.ok(ImportVideoResponse(saved = result.first, video = result.second))
        } catch (e: Exception) {
            e.printStackTrace()
            ResponseEntity.status(500).body(
                mapOf(
                    "error" to (e.message ?: "Internal import failed"),
                    "type" to e.javaClass.name,
                    "request" to request.toString()
                )
            )
        }
    }
}