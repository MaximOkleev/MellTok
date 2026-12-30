package com.melltok.controller

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.core.io.FileSystemResource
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
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

@Component
class MediaResponseFactory(private val registry: MeterRegistry, private val accessPolicy: com.melltok.config.AccessPolicy) {
    fun image(path: Path, privateContent: Boolean = false): ResponseEntity<Resource> {
        val resource = FileSystemResource(path)
        val builder = ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header("Referrer-Policy", "no-referrer")
            .eTag("\"${Files.size(path)}-${Files.getLastModifiedTime(path).toMillis()}\"")
            .lastModified(Files.getLastModifiedTime(path).toMillis())
            .contentType(MediaType.IMAGE_JPEG)
            .contentLength(resource.contentLength())
        if (privateContent || accessPolicy.closed) builder.cacheControl(CacheControl.noStore().cachePrivate())
        else builder.cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic().immutable())
        return builder.body(resource)
    }

    fun file(path: Path, privateContent: Boolean = false): ResponseEntity<Resource> {
        val resource = FileSystemResource(path)
        val bytes = resource.contentLength()
        recordVideoStream(bytes, ranged = false)
        return fileHeaders(ResponseEntity.ok(), path, privateContent)
            .contentLength(bytes)
            .body(resource)
    }

    fun fileRange(path: Path, rangeHeader: String, privateContent: Boolean = false): ResponseEntity<Resource> {
        val contentLength = Files.size(path)
        val mediaType = videoMediaType(path.fileName.toString())
        val range = try {
            HttpRange.parseRanges(rangeHeader).firstOrNull()
        } catch (_: IllegalArgumentException) {
            null
        } ?: return rangeNotSatisfiable(contentLength, mediaType, privateContent)

        val start = try {
            range.getRangeStart(contentLength)
        } catch (_: IllegalArgumentException) {
            return rangeNotSatisfiable(contentLength, mediaType, privateContent)
        }
        val end = try {
            range.getRangeEnd(contentLength)
        } catch (_: IllegalArgumentException) {
            return rangeNotSatisfiable(contentLength, mediaType, privateContent)
        }
        if (start >= contentLength || end < start) return rangeNotSatisfiable(contentLength, mediaType, privateContent)

        val count = end - start + 1
        recordVideoStream(count, ranged = true)
        val input = Files.newInputStream(path)
        try {
            input.skipNBytes(start)
        } catch (e: Exception) {
            input.close()
            throw e
        }
        val resource = InputStreamResource(LimitedInputStream(input, count))
        return fileHeaders(ResponseEntity.status(HttpStatus.PARTIAL_CONTENT), path, privateContent)
            .header(HttpHeaders.CONTENT_RANGE, "bytes $start-$end/$contentLength")
            .contentLength(count)
            .body(resource)
    }

    private fun fileHeaders(
        builder: ResponseEntity.BodyBuilder,
        path: Path,
        privateContent: Boolean
    ): ResponseEntity.BodyBuilder {
        builder.header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .eTag("\"${Files.size(path)}-${Files.getLastModifiedTime(path).toMillis()}\"")
            .header("Referrer-Policy", "no-referrer")
            .contentType(videoMediaType(path.fileName.toString()))
        if (privateContent || accessPolicy.closed) builder.cacheControl(CacheControl.noStore().cachePrivate())
        return builder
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
