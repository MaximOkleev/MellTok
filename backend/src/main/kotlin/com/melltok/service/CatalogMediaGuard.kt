package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.model.Video
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap

/** Fail closed on missing/corrupt catalog media; repeated Range reads avoid rehashing unchanged files. */
internal class CatalogMediaGuard(private val files: VideoFileService) {
    private data class Stamp(val size: Long, val modified: FileTime, val created: FileTime, val key: Any?)
    private data class Result(val stamp: Stamp, val hash: String, val verifiedAt: Long, val valid: Boolean)
    private val cache = ConcurrentHashMap<Path, Result>()
    private val stripes = Array(16) { Any() }
    private val maxAge = 30L * 60 * 1_000_000_000

    private fun stamp(path: Path): Stamp {
        val info = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!info.isRegularFile) unavailable()
        return Stamp(info.size(), info.lastModifiedTime(), info.creationTime(), info.fileKey())
    }

    private fun unavailable(): Nothing = throw NotFoundException("Media file is unavailable")

    fun original(video: Video): Path {
        val expected = video.fileHash?.lowercase()?.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: unavailable()
        val expectedSize = video.sizeBytes?.takeIf { it > 0 } ?: unavailable()
        val path = files.resolveExisting(video.storedFileName)
        try {
            return synchronized(stripes[(path.hashCode() and Int.MAX_VALUE) % stripes.size]) {
                val before = stamp(path)
                if (before.size != expectedSize) unavailable()
                val remembered = cache[path]
                if (remembered != null && remembered.stamp == before && remembered.hash == expected &&
                    System.nanoTime() - remembered.verifiedAt < maxAge) {
                    if (!remembered.valid) unavailable()
                    return@synchronized path
                }
                val digest = files.sha256(Files.newInputStream(path, NOFOLLOW_LINKS))
                if (before != stamp(path)) unavailable()
                val valid = digest == expected
                if (cache.size >= 8192) cache.clear()
                cache[path] = Result(before, expected, System.nanoTime(), valid)
                if (!valid) unavailable()
                path
            }
        } catch (_: java.io.IOException) {
            unavailable()
        }
    }

    fun image(path: Path): Path {
        try {
            val before = stamp(path)
            if (before.size < 4) unavailable()
            FileChannel.open(path, READ, NOFOLLOW_LINKS).use { channel ->
                val prefix = ByteBuffer.allocate(2)
                val suffix = ByteBuffer.allocate(2)
                while (prefix.hasRemaining()) if (channel.read(prefix) < 0) unavailable()
                channel.position(before.size - 2)
                while (suffix.hasRemaining()) if (channel.read(suffix) < 0) unavailable()
                if (!prefix.array().contentEquals(byteArrayOf(0xff.toByte(), 0xd8.toByte())) ||
                    !suffix.array().contentEquals(byteArrayOf(0xff.toByte(), 0xd9.toByte()))) unavailable()
            }
            if (before != stamp(path)) unavailable()
            return path
        } catch (_: java.io.IOException) {
            unavailable()
        }
    }
}
