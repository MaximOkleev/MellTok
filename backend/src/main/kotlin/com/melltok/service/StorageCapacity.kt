package com.melltok.service

import com.melltok.exception.ConflictException
import com.melltok.exception.StorageCapacityException
import com.melltok.exception.ValidationException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.util.UUID

internal data class Capacity(
    val usedBytes: Long, val reservedBytes: Long, val minFreeBytes: Long,
    val freeBytes: Long, val quota: Long
) {
    private val diskLeft = freeBytes - minFreeBytes
    private val quotaLeft = if (quota > 0) quota - usedBytes else Long.MAX_VALUE
    private val remaining = minOf(diskLeft, quotaLeft) - reservedBytes
    val availableBytes get() = remaining.coerceAtLeast(0)
    private val reason get() = if (quotaLeft <= diskLeft) "quota" else "disk_reserve"
    val pauseReason get() = reason.takeIf { remaining <= 0 }

    fun requireSpace(bytes: Long) {
        if (bytes > remaining) throw StorageCapacityException(reason)
    }
}

/**
 * Same protocol as telegram-importer/storage.py. mkdir serializes short accounting
 * operations across both containers, never network or large file copies. A lease
 * reserves the unwritten remainder of its .part file. A crashed writer's partial
 * file continues to count even when the stale lease expires.
 */
internal class StorageCapacity(private val root: Path, private val quota: Long, private val floor: Long) {
    private val gate = root.resolve(".melltok-capacity.lock")
    private val pattern = Regex("""(\.[a-f0-9]{32}\.part)\.reserve-([0-9]+)""")

    init {
        require(quota >= 0 && floor >= 0)
    }

    fun <T> locked(action: () -> T): T {
        val owner = gate.resolve(token())
        val deadline = System.nanoTime() + 15_000_000_000L
        while (true) {
            try {
                Files.createDirectory(gate)
                break
            } catch (_: FileAlreadyExistsException) {
                // Only remove the exact stale owner's marker, never a successor's.
                runCatching {
                    if (Files.isDirectory(gate, NOFOLLOW_LINKS) && expired(gate, 120)) {
                        Files.list(gate).use { entries ->
                            entries.filter { expired(it, 120) }.forEach { Files.deleteIfExists(it) }
                        }
                        Files.deleteIfExists(gate)
                    }
                }
                if (System.nanoTime() >= deadline) throw ConflictException("Storage accounting busy, retry shortly")
                Thread.sleep(25)
            }
        }
        try {
            Files.createFile(owner)
            return action()
        } finally {
            Files.deleteIfExists(owner)
            Files.deleteIfExists(gate)
        }
    }

    fun status() = locked { snapshot() }

    private fun snapshot(): Capacity {
        val parts = mutableMapOf<String, Long>()
        val leases = mutableMapOf<String, Long>()
        var used = 0L
        fun count(path: Path) {
            val info = try {
                Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            } catch (_: NoSuchFileException) {
                return // A duplicate or failed upload was removed during enumeration.
            }
            if (!info.isRegularFile) return
            val name = path.fileName.toString()
            val marker = pattern.matchEntire(name)
            if (marker != null) {
                if (expired(path, 7200)) Files.deleteIfExists(path)
                else leases[marker.groupValues[1]] = marker.groupValues[2].toLong()
                return
            }
            val size = info.size()
            used += size
            if (name.endsWith(".part")) parts[name] = size
        }
        Files.list(root).use { it.forEach(::count) }
        val trash = root.resolve(".trash")
        if (Files.isDirectory(trash, NOFOLLOW_LINKS)) Files.list(trash).use { it.forEach(::count) }
        val held = leases.entries.sumOf { (name, bytes) -> (bytes - (parts[name] ?: 0L)).coerceAtLeast(0) }
        return Capacity(used, held, floor, Files.getFileStore(root).usableSpace, quota)
    }

    fun store(bytes: Long, source: () -> InputStream, destination: Path) {
        if (bytes <= 0) throw ValidationException("Uploaded file is empty")
        val name = ".${token()}.part"
        val part = root.resolve(name)
        val lease = root.resolve("$name.reserve-$bytes")
        locked {
            snapshot().requireSpace(bytes)
            Files.createFile(lease)
        }
        try {
            source().use { input ->
                Files.newOutputStream(part, CREATE_NEW).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var remaining = bytes
                    var touched = System.nanoTime()
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > remaining) throw ValidationException("Upload exceeds declared size")
                        if (System.nanoTime() - touched > 60_000_000_000L) {
                            Files.setLastModifiedTime(lease, FileTime.from(Instant.now()))
                            touched = System.nanoTime()
                        }
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                    if (remaining != 0L) throw ValidationException("Upload shorter than declared size")
                }
            }
            locked {
                snapshot().requireSpace(0)
                if (!Files.exists(lease)) throw ConflictException("Upload reservation expired")
                Files.move(part, destination)
                Files.delete(lease)
            }
        } finally {
            if (Files.exists(lease) || Files.exists(part)) locked {
                Files.deleteIfExists(part)
                Files.deleteIfExists(lease)
            }
        }
    }

    private fun token() = UUID.randomUUID().toString().replace("-", "")
    private fun expired(path: Path, seconds: Long) =
        Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toInstant().isBefore(Instant.now().minusSeconds(seconds))
}
