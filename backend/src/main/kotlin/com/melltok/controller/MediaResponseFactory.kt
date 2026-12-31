package com.melltok.controller

import io.micrometer.core.instrument.MeterRegistry
import com.melltok.service.MediaRead
import org.springframework.core.io.ByteArrayResource
import org.springframework.web.context.request.RequestAttributes
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.core.io.InputStreamResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpRange
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.HexFormat

@Component
class MediaResponseFactory(private val registry: MeterRegistry, private val accessPolicy: com.melltok.config.AccessPolicy) {
    private fun head() = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)
        ?.request?.method == "HEAD"

    fun image(bytes: ByteArray, privateContent: Boolean = false): ResponseEntity<Resource> {
        val resource = ByteArrayResource(bytes)
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val builder = ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header("Referrer-Policy", "no-referrer")
            .eTag(digest)
            .contentType(MediaType.IMAGE_JPEG)
            .contentLength(resource.contentLength())
        if (privateContent || accessPolicy.closed) builder.cacheControl(CacheControl.noStore().cachePrivate())
        else builder.cacheControl(CacheControl.noCache().cachePublic())
        return if (head()) builder.build() else builder.body(resource)
    }

    fun file(media: MediaRead, privateContent: Boolean = false) = respond(media, null, privateContent)

    fun fileRange(media: MediaRead, rangeHeader: String, privateContent: Boolean = false) =
        respond(media, rangeHeader, privateContent)

    private fun respond(media: MediaRead, range: String?, privateContent: Boolean): ResponseEntity<Resource> {
        var streaming = false
        try {
            val size = media.size
            val type = videoMediaType(media.path.fileName.toString())
            // RFC 9110: Range applies to GET. HEAD describes the complete representation.
            val partial = range != null && !head()
            val (start, end) = if (partial) {
                try {
                    val part = HttpRange.parseRanges(range).singleOrNull()
                        ?: return rangeNotSatisfiable(size, type, privateContent)
                    part.getRangeStart(size) to part.getRangeEnd(size)
                } catch (_: IllegalArgumentException) {
                    return rangeNotSatisfiable(size, type, privateContent)
                }
            } else 0L to size - 1
            if (partial && (start !in 0 until size || end < start || end >= size))
                return rangeNotSatisfiable(size, type, privateContent)
            val count = end - start + 1
            val builder = ResponseEntity.status(if (partial) HttpStatus.PARTIAL_CONTENT else HttpStatus.OK)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header("Referrer-Policy", "no-referrer")
                .eTag(media.etag).contentType(type).contentLength(count)
            if (partial) builder.header(HttpHeaders.CONTENT_RANGE, "bytes $start-$end/$size")
            if (privateContent || accessPolicy.closed) builder.cacheControl(CacheControl.noStore().cachePrivate())
            if (head()) return builder.build()
            val input = LimitedInputStream(media.stream(start), count)
            // A conditional GET (304) or a rejected response may never reach the resource converter.
            RequestContextHolder.getRequestAttributes()?.registerDestructionCallback(
                "media-${System.identityHashCode(media)}", { media.close() }, RequestAttributes.SCOPE_REQUEST)
            recordVideoStream(count, ranged = partial)
            val response = builder.body<Resource>(InputStreamResource(input))
            streaming = true
            return response
        } finally {
            if (!streaming) media.close()
        }
    }

    private fun rangeNotSatisfiable(
        contentLength: Long,
        mediaType: MediaType,
        privateContent: Boolean
    ): ResponseEntity<Resource> {
        val builder = ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .header(HttpHeaders.CONTENT_RANGE, "bytes */$contentLength")
            .header("Referrer-Policy", "no-referrer")
            .contentType(mediaType)
        if (privateContent || accessPolicy.closed) builder.cacheControl(CacheControl.noStore().cachePrivate())
        return builder.build()
    }

    private fun videoMediaType(fileName: String): MediaType = when {
        fileName.endsWith(".mp4", true) -> MediaType.parseMediaType("video/mp4")
        fileName.endsWith(".webm", true) -> MediaType.parseMediaType("video/webm")
        fileName.endsWith(".mov", true) -> MediaType.parseMediaType("video/quicktime")
        else -> MediaType.APPLICATION_OCTET_STREAM
    }

    private fun recordVideoStream(bytes: Long, ranged: Boolean) {
        val range = ranged.toString()
        registry.counter("video_stream_requests", "range", range).increment()
        registry.counter("video_stream_bytes", "range", range).increment(bytes.coerceAtLeast(0).toDouble())
    }

    private class LimitedInputStream(source: InputStream, private var remaining: Long) : FilterInputStream(source) {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val value = super.read()
            if (value != -1) remaining--
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return -1
            val read = super.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (read > 0) remaining -= read.toLong()
            return read
        }
    }
}
