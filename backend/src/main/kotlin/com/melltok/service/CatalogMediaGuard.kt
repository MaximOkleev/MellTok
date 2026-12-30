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
import java.security.MessageDigest

/** Fail closed on missing/corrupt catalog media; repeated Range reads avoid rehashing unchanged files. */
internal class CatalogMediaGuard(private val files: VideoFileService) {
    private data class Stamp(val size: Long, val modified: FileTime, val created: FileTime, val key: Any?)
    private data class Result(val stamp: Stamp, val hash: String, val verifiedAt: Long, val blocks: List<ByteArray>)
    private val cache = ConcurrentHashMap<Path, Result>()
    private val stripes = Array(16) { Any() }
    private val maxAge = 30L * 60 * 1_000_000_000

    private fun stamp(path: Path): Stamp {
        val info = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!info.isRegularFile) unavailable()
        return Stamp(info.size(), info.lastModifiedTime(), info.creationTime(), info.fileKey())
    }

    private fun unavailable(): Nothing = throw NotFoundException("Media file is unavailable")

    fun original(video: Video): Path = open(video, true).use { it.path }

    fun open(video: Video, strict: Boolean): MediaRead {
        val path = files.resolveExisting(video.storedFileName)
        try {
            val channel = FileChannel.open(path, READ, NOFOLLOW_LINKS)
            try {
                val before = stamp(path)
                if (channel.size() != before.size) unavailable()
                if (!strict) return MediaRead(path, before.size, "${before.size}-${before.modified.toMillis()}", channel, null)
                val expected = video.fileHash?.lowercase()?.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: unavailable()
                if (before.size <= 0 || before.size != video.sizeBytes) unavailable()
                val blocks = synchronized(stripes[(path.hashCode() and Int.MAX_VALUE) % stripes.size]) {
                    val remembered = cache[path]
                    if (remembered != null && remembered.stamp == before && remembered.hash == expected &&
                        System.nanoTime() - remembered.verifiedAt < maxAge) {
                        remembered.blocks
                    } else {
                        val verified = verify(channel, before.size, expected)
                        if (before != stamp(path)) unavailable()
                        // Cap memory even if the catalog consists entirely of long videos.
                        if (cache.size >= 8192 || cache.values.sumOf { it.blocks.size } + verified.size > 524288) cache.clear()
                        if (verified.size <= 524288) cache[path] = Result(before, expected, System.nanoTime(), verified)
                        verified
                    }
                }
                return MediaRead(path, before.size, expected, channel, blocks)
            } catch (e: Throwable) {
                channel.close()
                throw e
            }
        } catch (_: java.io.IOException) {
            unavailable()
        }
    }

    private fun verify(channel: FileChannel, size: Long, expected: String): List<ByteArray> {
        val whole = MessageDigest.getInstance("SHA-256")
        val block = MessageDigest.getInstance("SHA-256")
        val buffer = ByteBuffer.allocate(BLOCK)
        val hashes = mutableListOf<ByteArray>()
        while (channel.position() < size) {
            channel.readBlock(buffer, minOf(size - channel.position(), BLOCK.toLong()).toInt())
            whole.update(buffer.asReadOnlyBuffer())
            block.update(buffer)
            hashes.add(block.digest())
        }
        if (channel.size() != size || java.util.HexFormat.of().formatHex(whole.digest()) != expected) unavailable()
        return hashes
    }

    fun image(path: Path): Path = path.also { snapshot(it, true) }

    fun snapshot(path: Path, strict: Boolean): ByteArray {
        try {
            val before = stamp(path)
            if (before.size !in 1..(8L * 1024 * 1024)) unavailable()
            val bytes = ByteBuffer.allocate(before.size.toInt())
            FileChannel.open(path, READ, NOFOLLOW_LINKS).use { channel ->
                channel.readBlock(bytes, before.size.toInt())
                if (before != stamp(path) || channel.size() != before.size) unavailable()
            }
            if (strict && (before.size < 4 || (bytes.getShort(0).toInt() and 0xffff) != 0xffd8 ||
                    (bytes.getShort(bytes.limit() - 2).toInt() and 0xffff) != 0xffd9)) unavailable()
            return bytes.array()
        } catch (_: java.io.IOException) {
            unavailable()
        }
    }
}
