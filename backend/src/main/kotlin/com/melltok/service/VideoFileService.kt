package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.multipart.MultipartFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

data class StagedFiles(val moves: List<Pair<Path, Path>>)

@Service
class VideoFileService(
    @Value("\${app.video-dir:/videos}") videoDirectory: String,
    @Value("\${app.max-storage-bytes:0}") maxStorageBytes: Long,
    @Value("\${app.min-free-storage-bytes:0}") minFreeStorageBytes: Long = 0,
    @Value("\${app.isolated-decode:false}") val isolatedDecode: Boolean = false
) {
    val baseDir: Path = Path.of(videoDirectory).toAbsolutePath().normalize().also { Files.createDirectories(it) }
    internal val capacity = StorageCapacity(baseDir, maxStorageBytes, minFreeStorageBytes)
    private val inspectionSlot = java.util.concurrent.Semaphore(1)
    private val trashDir = baseDir.resolve(".trash").also { Files.createDirectories(it) }

    fun resolveExisting(fileName: String): Path {
        val path = safeResolve(fileName)
        if (!Files.isRegularFile(path)) throw NotFoundException("Media file not found")
        return path
    }

    fun resolveOptional(fileName: String?): Path? = fileName?.let { runCatching { resolveExisting(it) }.getOrNull() }

    fun store(file: MultipartFile): StoredUpload {
        if (file.isEmpty) throw ValidationException("Uploaded file is empty")
        val extension = file.originalFilename?.substringAfterLast('.', "mp4")
            ?.lowercase()?.takeIf { it in setOf("mp4", "mov", "mkv", "webm", "avi", "m4v") } ?: "mp4"
        val fileName = "upload_${UUID.randomUUID()}.$extension"
        val destination = safeResolve(fileName)
        var inspection: UploadInspection? = null
        if (isolatedDecode) {
            if (file.size > 500L * 1024 * 1024) throw UploadRejected("SIZE_LIMIT")
            if (!inspectionSlot.tryAcquire()) throw UploadRejected("SCAN_BUSY")
            val incoming = Path.of("/incoming", fileName)
            val partial = incoming.resolveSibling(".$fileName.part")
            val verdict = Path.of("/verdicts", fileName)
            try {
                capacity.status().requireSpace(file.size)
                file.inputStream.use { Files.copy(it, partial) }
                Files.setPosixFilePermissions(partial, java.nio.file.attribute.PosixFilePermissions.fromString("r--r--r--"))
                Files.move(partial, incoming, StandardCopyOption.ATOMIC_MOVE)
                val deadline = System.nanoTime() + 330_000_000_000L
                while (!Files.isRegularFile(verdict, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    if (System.nanoTime() >= deadline) throw UploadRejected("SCAN_FAILED")
                    Thread.sleep(150)
                }
                if (Files.size(verdict) !in 1..256) throw UploadRejected("SCAN_FAILED")
                inspection = UploadInspection.parse(Files.readString(verdict))
                capacity.store(file.size, { Files.newInputStream(incoming) }, destination)
            } finally {
                try {
                    Files.deleteIfExists(partial)
                    Files.deleteIfExists(incoming)
                    Files.deleteIfExists(verdict)
                } finally { inspectionSlot.release() }
            }
        } else capacity.store(file.size, { file.inputStream }, destination)
        return StoredUpload(fileName, destination, inspection)
    }

    fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun stageDelete(fileNames: Collection<String?>): StagedFiles = capacity.locked {
        val sources = fileNames.filterNotNull().map(::safeResolve).distinct()
        val moves = mutableListOf<Pair<Path, Path>>()
        try {
            sources.forEach { source ->
                if (!Files.exists(source)) return@forEach
                val target = trashDir.resolve("${UUID.randomUUID()}_${source.fileName}").normalize()
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
                moves += source to target
            }
        } catch (e: Exception) {
            try {
                restoreLocked(StagedFiles(moves))
            } catch (restoreError: Exception) {
                e.addSuppressed(restoreError)
            }
            throw e
        }
        StagedFiles(moves)
    }

    fun restore(staged: StagedFiles) = capacity.locked { restoreLocked(staged) }

    private fun restoreLocked(staged: StagedFiles) {
        var failure: Exception? = null
        staged.moves.asReversed().forEach { (source, target) ->
            try {
                if (Files.exists(target)) Files.move(target, source, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
        }
        failure?.let { throw it }
    }

    fun commit(staged: StagedFiles) = capacity.locked {
        staged.moves.forEach { (_, target) -> Files.deleteIfExists(target) }
    }

    @Scheduled(cron = "0 30 3 * * *")
    fun cleanupTemporaryFiles(): Int = capacity.locked {
        var deleted = 0
        val cutoff = java.time.Instant.now().minusSeconds(24 * 60 * 60)
        Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".part") || it.fileName.toString().endsWith(".tmp") }
                .filter { Files.getLastModifiedTime(it).toInstant().isBefore(cutoff) }
                .forEach { if (Files.deleteIfExists(it)) deleted++ }
        }
        deleted
    }

    private fun safeResolve(fileName: String): Path {
        val name = fileName.removePrefix("./")
        if (name.isBlank() || name.startsWith('.') || name.any { it in "/\\:\u0000" }) {
            throw ValidationException("Invalid media file name")
        }
        val path = baseDir.resolve(name).normalize()
        if (path.parent != baseDir || Files.isSymbolicLink(path)) {
            throw ValidationException("Invalid media file path")
        }
        return path
    }
}
