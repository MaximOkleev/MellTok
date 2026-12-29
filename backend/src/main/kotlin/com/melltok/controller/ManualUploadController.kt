package com.melltok.controller

import com.melltok.service.AuthService
import com.melltok.service.ManualUploadQueue
import com.melltok.service.UploadList
import com.melltok.service.UploadTicket
import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@RestController
@RequestMapping("/api/admin/videos/upload-queue")
class ManualUploadController(private val auth: AuthService, private val queue: ManualUploadQueue) {
    @GetMapping
    @Operation(summary = "Мои ручные загрузки", operationId = "getManualUploads")
    fun list(@RequestHeader("Authorization", required = false) authorization: String?): UploadList =
        queue.list(auth.requireAdmin(authorization))

    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Поставить видео в очередь проверки", operationId = "queueManualUpload")
    fun submit(
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestParam requestId: UUID,
        @RequestPart("file") file: MultipartFile,
        @RequestParam(required = false) caption: String?
    ): UploadTicket = queue.accept(auth.requireAdmin(authorization), requestId, file, caption)
}
