package com.melltok.worker

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.*
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.melltok.exception.*
import com.melltok.service.MetadataNormalizer
import com.melltok.service.VideoAiResult
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

internal fun digest(bytes: ByteArray): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

data class Ticket(val jobId: String, val attempt: Int, val videoId: Long, val sha256: String) {
    init {
        require(jobId.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) &&
            sha256.matches(Regex("[0-9a-f]{64}")) && attempt > 0 && videoId > 0)
    }
}
data class Assignment(val ticket: Ticket, val leaseUntil: Instant, val operation: String, val sizeBytes: Long, val reviewRequired: Boolean = false)
data class Receipt(val status: String)
class EmptyRequest
data class Failure(val ticket: Ticket, val error: String) {
    fun result(): VideoAiResult {
        require(error in setOf("MODEL_UNAVAILABLE", "MODEL_MISSING", "MODEL_ERROR",
            "CLIP_UNAVAILABLE", "INVALID_RESPONSE", "MISSING_RESULT", "MEDIA_INVALID"))
        return VideoAiResult(ticket.videoId, null, null, null, null, null, null, "FAILED", error)
    }
}
data class Completion(val ticket: Ticket, val result: String, val modelVersion: String,
                      val confidence: Double, val category: String, val tags: List<String?>,
                      @get:com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                      val contentReview: String? = null) {
    fun metadata(): VideoAiResult {
        require(modelVersion.matches(Regex("[a-zA-Z0-9._:/-]{1,96}")) && confidence in 0.0..1.0 &&
            category in MetadataNormalizer.categories &&
            result == (if (category == "Другое") "UNKNOWN" else "READY") &&
            (result != "READY" || confidence >= 0.45) &&
            tags.size <= 8 && tags.all { it != null && it.matches(Regex("[\\p{L}\\p{N}][\\p{L}\\p{N} _-]{0,29}")) })
        require(contentReview == null || contentReview in com.melltok.service.reviewCodes)
        return VideoAiResult(ticket.videoId, category, tags.joinToString(", "), confidence, null, null, null, result, contentReview = contentReview)
    }
}

@Component
class WorkerProtocol(env: Environment) {
    private val registry = env.getProperty("ai.worker.registry", "")
    private val credentials = Regex("Worker ([A-Za-z0-9_-]{1,64})\\.([0-9a-f]{64})")
    private val json = jacksonObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .apply {
            for (type in listOf(LogicalType.Float, LogicalType.Integer)) {
                coercionConfigFor(type).setCoercion(CoercionInputShape.String, CoercionAction.Fail)
            }
            for (shape in listOf(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
                coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail)
        }

    fun authenticate(request: HttpServletRequest): String {
        if (registry.isBlank() || request.getHeader("X-MellTok-Public") != null ||
            !request.requestURI.matches(Regex("/internal/worker/v1/[a-z]+")) ||
            request.queryString != null) throw NotFoundException("Not found")
        val header = request.getHeaders("Authorization").toList().singleOrNull()
        val (id, secret) = header?.let(credentials::matchEntire)?.destructured ?: denied()
        if (id == "local") denied()
        val entries = try {
            Files.newInputStream(Path.of(registry)).use { it.readNBytes(8193) }
        } catch (_: java.io.IOException) { denied() }
        if (entries.size > 8192) denied()
        val expected = entries.decodeToString().lineSequence().filter { it.startsWith("$id ") }
            .singleOrNull()?.substringAfter(' ') ?: denied()
        if (!MessageDigest.isEqual(expected.toByteArray(), digest("$id.$secret".toByteArray()).toByteArray())) denied()
        return id
    }

    private fun denied(): Nothing = throw UnauthorizedException("Worker access denied")
    private fun invalid(): Nothing = throw ValidationException("Invalid worker request")

    fun fingerprint(dto: Any) = digest(json.writeValueAsBytes(dto))

    fun <T> read(request: HttpServletRequest, type: Class<T>): T {
        if (request.contentType?.substringBefore(';')?.trim() != "application/json" ||
            request.getHeader("Content-Encoding") != null || request.contentLengthLong > 8192) invalid()
        val bytes = request.inputStream.readNBytes(8193)
        if (bytes.size > 8192) invalid()
        return try { json.readValue(bytes, type) ?: invalid() } catch (_: java.io.IOException) { invalid() }
    }
}
