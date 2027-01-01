package com.melltok.controller

import com.melltok.exception.*
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.servlet.HandlerMapping
import java.time.Instant

data class ApiErrorResponse(
    @field:Schema(description = "Машиночитаемый код ошибки", example = "VIDEO_NOT_FOUND")
    val code: String,
    @field:Schema(description = "Человекочитаемое описание ошибки", example = "Видео не найдено")
    val message: String,
    @field:Schema(description = "Время возникновения ошибки", type = "string", format = "date-time", example = "2026-07-17T10:35:00Z")
    val timestamp: Instant = Instant.now(),
    @field:Schema(description = "HTTP path запроса", nullable = true, example = "/api/videos/999")
    val path: String? = null,
    @field:Schema(description = "Подробности ошибки, например ошибки валидации по полям", nullable = true)
    val details: Map<String, String>? = null,
    @field:Schema(description = "HTTP status code. Устаревшее поле, оставлено для совместимости.", example = "404", deprecated = true)
    val status: Int? = null,
    @field:Schema(description = "Alias для code. Устаревшее поле, оставлено для совместимости.", example = "VIDEO_NOT_FOUND", deprecated = true)
    val error: String? = null
)

@RestControllerAdvice
class ApiExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(UnauthorizedException::class)
    fun unauthorized(e: UnauthorizedException, request: HttpServletRequest) = response(HttpStatus.UNAUTHORIZED, e, request)

    @ExceptionHandler(ForbiddenException::class)
    fun forbidden(e: ForbiddenException, request: HttpServletRequest) = response(HttpStatus.FORBIDDEN, e, request)

    @ExceptionHandler(NotFoundException::class)
    fun notFound(e: NotFoundException, request: HttpServletRequest) = response(HttpStatus.NOT_FOUND, e, request)

    @ExceptionHandler(ConflictException::class)
    fun conflict(e: Exception, request: HttpServletRequest) = response(HttpStatus.CONFLICT, e, request)

    @ExceptionHandler(DataIntegrityViolationException::class)
    fun databaseConflict(e: DataIntegrityViolationException, request: HttpServletRequest) =
        response(HttpStatus.CONFLICT, e, request, "Конфликт данных")

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun uploadTooLarge(e: MaxUploadSizeExceededException, request: HttpServletRequest) =
        response(HttpStatus.PAYLOAD_TOO_LARGE, e, request, "Файл превышает лимит загрузки")

    @ExceptionHandler(TooManyRequestsException::class)
    fun tooManyRequests(e: TooManyRequestsException, request: HttpServletRequest) =
        response(HttpStatus.TOO_MANY_REQUESTS, e, request)

    @ExceptionHandler(
        ValidationException::class,
        IllegalArgumentException::class,
        MethodArgumentNotValidException::class,
        ConstraintViolationException::class,
        ServletRequestBindingException::class,
        MethodArgumentTypeMismatchException::class,
        HandlerMethodValidationException::class,
        MissingServletRequestPartException::class,
        MultipartException::class,
        HttpMessageNotReadableException::class
    )
    fun badRequest(e: Exception, request: HttpServletRequest): ResponseEntity<ApiErrorResponse> {
        if (e is HandlerMethodValidationException && e.isForReturnValue) return unexpected(e, request)
        if (e is AccountInputException)
            return response(HttpStatus.BAD_REQUEST, e, request, code = e.reason)
        if (e is com.melltok.service.UploadRejected)
            return response(HttpStatus.BAD_REQUEST, e, request, code = e.reason)
        if (e is StorageCapacityException) return response(
            HttpStatus.INSUFFICIENT_STORAGE, e, request, code = "STORAGE_${e.reason.uppercase()}"
        )
        if (e is MethodArgumentNotValidException) {
            val details = e.bindingResult.fieldErrors
                .associate { it.field to (it.defaultMessage ?: "invalid") }
            return response(
                status = HttpStatus.BAD_REQUEST,
                e = e,
                request = request,
                safeMessage = "Переданы некорректные данные",
                code = "VALIDATION_ERROR",
                details = details
            )
        }
        // Preserve domain feedback, never serialize parser messages or rejected values.
        val message = (e as? ValidationException)?.message ?: "Переданы некорректные данные"
        return response(HttpStatus.BAD_REQUEST, e, request, message, "BAD_REQUEST")
    }

    @ExceptionHandler(ExternalServiceException::class)
    fun upstream(e: ExternalServiceException, request: HttpServletRequest) =
        response(HttpStatus.BAD_GATEWAY, e, request, "Внешний сервис временно недоступен")

    @ExceptionHandler(Exception::class)
    fun unexpected(e: Exception, request: HttpServletRequest): ResponseEntity<ApiErrorResponse> {
        log.error("operation=api_error endpoint={} exception={}",
            request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) ?: "unmatched", e.javaClass.simpleName)
        return response(HttpStatus.INTERNAL_SERVER_ERROR, e, request, "Unexpected server error")
    }

    private fun response(
        status: HttpStatus,
        e: Exception,
        request: HttpServletRequest,
        safeMessage: String = e.message ?: status.reasonPhrase,
        code: String = errorCode(status, e),
        details: Map<String, String>? = null
    ): ResponseEntity<ApiErrorResponse> = ResponseEntity.status(status).body(
        ApiErrorResponse(
            code = code,
            message = safeMessage,
            path = request.requestURI,
            details = details,
            status = status.value(),
            error = code
        )
    )

    private fun errorCode(status: HttpStatus, e: Exception): String = when (e) {
        is UsernameTakenException -> "USERNAME_TAKEN"
        is InvitationInvalidException -> "INVITATION_INVALID"
        is UnauthorizedException -> "UNAUTHORIZED"
        is ForbiddenException -> "FORBIDDEN"
        is NotFoundException -> if (e.message?.contains("video", ignoreCase = true) == true) "VIDEO_NOT_FOUND" else "NOT_FOUND"
        is ConflictException, is DataIntegrityViolationException -> "CONFLICT"
        is TooManyRequestsException -> "TOO_MANY_REQUESTS"
        is ExternalServiceException -> "UPSTREAM_ERROR"
        else -> status.name
    }
}
