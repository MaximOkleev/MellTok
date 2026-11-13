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
    @Value("\${app.max-storage-bytes:0}") private val maxStorageBytes: Long
) {
    val baseDir: Path = Path.of(videoDirectory).toAbsolutePath().normalize().also { Files.createDirectories(it) }
    private val trashDir = baseDir.resolve(".trash").also { Files.createDirectories(it) }

    fun resolveExisting(fileName: String): Path {
        val path = safeResolve(fileName)
        if (!Files.isRegularFile(path)) throw NotFoundException("Media file not found")
        return path
    }

    fun resolveOptional(fileName: String?): Path? = fileName?.let { runCatching { resolveExisting(it) }.getOrNull() }

    fun store(file: MultipartFile): Pair<String, Path> {
        if (file.isEmpty) throw ValidationException("Uploaded file is empty")
        ensureCapacity(file.size)
        val extension = file.originalFilename?.substringAfterLast('.', "mp4")
            ?.lowercase()?.takeIf { it in setOf("mp4", "mov", "mkv", "webm", "avi", "m4v") } ?: "mp4"
        val fileName = "upload_${UUID.randomUUID()}.$extension"
        val destination = safeResolve(fileName)
        val temporary = safeResolve(".$fileName.part")
        try {
            file.inputStream.use { Files.copy(it, temporary, StandardCopyOption.REPLACE_EXISTING) }
            ensureCapacity(0)
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            try {
                Files.deleteIfExists(temporary)
            } catch (cleanupError: Exception) {
                e.addSuppressed(cleanupError)
            }
            throw e
        }
        return fileName to destination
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

    fun stageDelete(fileNames: Collection<String?>): StagedFiles {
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
                restore(StagedFiles(moves))
            } catch (restoreError: Exception) {
                e.addSuppressed(restoreError)
            }
            throw e
        }
        return StagedFiles(moves)
    }

    fun restore(staged: StagedFiles) {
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

    fun commit(staged: StagedFiles) = staged.moves.forEach { (_, target) -> Files.deleteIfExists(target) }

    @Scheduled(cron = "0 30 3 * * *")
    fun cleanupTemporaryFiles(): Int {
        var deleted = 0
        val cutoff = java.time.Instant.now().minusSeconds(24 * 60 * 60)
        Files.list(baseDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".part") || it.fileName.toString().endsWith(".tmp") }
                .filter { Files.getLastModifiedTime(it).toInstant().isBefore(cutoff) }
                .forEach { if (Files.deleteIfExists(it)) deleted++ }
        }
        return deleted
    }

    private fun ensureCapacity(additionalBytes: Long) {
        val usable = Files.getFileStore(baseDir).usableSpace
        if (additionalBytes > usable) throw ValidationException("Not enough free disk space")
        if (maxStorageBytes <= 0) return
        val used = Files.list(baseDir).use { stream ->
            stream.filter { Files.isRegularFile(it) }.mapToLong { Files.size(it) }.sum()
        }
        if (used + additionalBytes > maxStorageBytes) throw ValidationException("Video storage quota exceeded")
    }

    private fun safeResolve(fileName: String): Path {
        if (fileName.isBlank() || Path.of(fileName).isAbsolute) throw ValidationException("Invalid media file name")
        val path = baseDir.resolve(fileName).normalize()
        if (!path.startsWith(baseDir) || path == baseDir || path.startsWith(trashDir)) {
            throw ValidationException("Invalid media file path")
        }
        return path
    }
}
