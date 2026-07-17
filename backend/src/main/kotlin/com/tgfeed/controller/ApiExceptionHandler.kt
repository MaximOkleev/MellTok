package com.tgfeed.controller

import com.tgfeed.exception.*
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.time.Instant

data class ApiErrorResponse(
    @field:Schema(example = "404")
    val status: Int,
    @field:Schema(example = "NOT_FOUND")
    val code: String,
    @field:Schema(example = "NOT_FOUND")
    val error: String,
    @field:Schema(example = "Video not found")
    val message: String,
    @field:Schema(example = "/api/videos/42")
    val path: String,
    @field:Schema(example = "2026-07-17T12:00:00Z")
    val timestamp: Instant = Instant.now()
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

    @ExceptionHandler(ConflictException::class, DataIntegrityViolationException::class)
    fun conflict(e: Exception, request: HttpServletRequest) = response(HttpStatus.CONFLICT, e, request)

    @ExceptionHandler(TooManyRequestsException::class)
    fun tooManyRequests(e: TooManyRequestsException, request: HttpServletRequest) =
        response(HttpStatus.TOO_MANY_REQUESTS, e, request)

    @ExceptionHandler(
        ValidationException::class,
        IllegalArgumentException::class,
        MethodArgumentNotValidException::class,
        ConstraintViolationException::class,
        HttpMessageNotReadableException::class
    )
    fun badRequest(e: Exception, request: HttpServletRequest): ResponseEntity<ApiErrorResponse> {
        val message = when (e) {
            is MethodArgumentNotValidException -> e.bindingResult.fieldErrors
                .joinToString("; ") { "${it.field}: ${it.defaultMessage ?: "invalid"}" }
            else -> e.message ?: "Invalid request"
        }
        return response(HttpStatus.BAD_REQUEST, e, request, message)
    }

    @ExceptionHandler(ExternalServiceException::class)
    fun upstream(e: ExternalServiceException, request: HttpServletRequest) = response(HttpStatus.BAD_GATEWAY, e, request)

    @ExceptionHandler(Exception::class)
    fun unexpected(e: Exception, request: HttpServletRequest): ResponseEntity<ApiErrorResponse> {
        log.error("operation=api_error path={} exception={}", request.requestURI, e.javaClass.simpleName, e)
        return response(HttpStatus.INTERNAL_SERVER_ERROR, e, request, "Unexpected server error")
    }

    private fun response(
        status: HttpStatus,
        e: Exception,
        request: HttpServletRequest,
        safeMessage: String = e.message ?: status.reasonPhrase
    ): ResponseEntity<ApiErrorResponse> = ResponseEntity.status(status).body(
        ApiErrorResponse(
            status = status.value(),
            code = status.name,
            error = status.name,
            message = safeMessage,
            path = request.requestURI
        )
    )
}
