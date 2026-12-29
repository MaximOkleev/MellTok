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
            inspection = scanUpload(fileName, file.size) { file.inputStream }
        }
        capacity.store(file.size, { file.inputStream }, destination)
        return StoredUpload(fileName, destination, inspection)
    }

    internal fun scanUpload(fileName: String, size: Long, source: () -> java.io.InputStream): UploadInspection {
        if (!isolatedDecode) throw UploadRejected("SCAN_FAILED")
        if (!inspectionSlot.tryAcquire()) throw UploadRejected("SCAN_BUSY")
        val incoming = Path.of("/incoming", fileName)
        val partial = incoming.resolveSibling(".$fileName.part")
        val verdict = Path.of("/verdicts", fileName)
        try {
            capacity.status().requireSpace(size)
            // The UUID is stable for a persisted ticket. A restart can leave an intact scan in progress.
            if (!Files.isRegularFile(incoming, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                Files.deleteIfExists(partial)
                Files.deleteIfExists(verdict)
                source().use { Files.copy(it, partial) }
                Files.setPosixFilePermissions(partial, java.nio.file.attribute.PosixFilePermissions.fromString("r--r--r--"))
                Files.move(partial, incoming, StandardCopyOption.ATOMIC_MOVE)
            }
            val deadline = System.nanoTime() + 330_000_000_000L
            while (!Files.isRegularFile(verdict, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (System.nanoTime() >= deadline) throw UploadRejected("SCAN_FAILED")
                Thread.sleep(150)
            }
            if (Files.size(verdict) !in 1..256) throw UploadRejected("SCAN_FAILED")
            return UploadInspection.parse(Files.readString(verdict))
        } finally {
            try {
                Files.deleteIfExists(partial)
                Files.deleteIfExists(incoming)
                Files.deleteIfExists(verdict)
            } finally { inspectionSlot.release() }
        }
    }

    fun inspectImported(path: Path, expectedHash: String): InspectedImport {
        if (!isolatedDecode) throw UploadRejected("SCAN_FAILED")
        val size = Files.size(path)
        if (size !in 1..(500L * 1024 * 1024)) throw UploadRejected("SIZE_LIMIT")
        val extension = path.fileName.toString().substringAfterLast('.').lowercase()
        if (extension !in setOf("mp4", "mov", "mkv", "webm", "avi", "m4v")) throw UploadRejected("INVALID_MEDIA")
        if (!inspectionSlot.tryAcquire()) throw UploadRejected("SCAN_BUSY")
        val key = UUID.randomUUID().toString()
        val name = "import_" + key + "." + extension
        val incoming = Path.of("/incoming", name)
        val partial = incoming.resolveSibling("." + name + ".part")
        val verdict = Path.of("/verdicts", name)
        val scannerPreview = verdict.resolveSibling(name + ".preview.jpg")
        val scannerSheet = verdict.resolveSibling(name + ".thumbs.jpg")
        val preview = "preview_import_" + key + ".jpg"
        val sheet = "thumbs_import_" + key + ".jpg"
        val generated = listOf(preview, sheet)
        try {
            // Reserve room for the temporary inspection copy as well as the media already present.
            capacity.status().requireSpace(size)
            Files.copy(path, partial)
            Files.setPosixFilePermissions(partial, java.nio.file.attribute.PosixFilePermissions.fromString("r--r--r--"))
            Files.move(partial, incoming, StandardCopyOption.ATOMIC_MOVE)
            val deadline = System.nanoTime() + 420_000_000_000L
            while (!Files.isRegularFile(verdict, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (System.nanoTime() >= deadline) throw UploadRejected("SCAN_FAILED")
                Thread.sleep(150)
            }
            if (Files.size(verdict) !in 1..256) throw UploadRejected("SCAN_FAILED")
            val inspection = UploadInspection.parse(Files.readString(verdict))
            if (inspection.hash != expectedHash || sha256(path) != expectedHash) throw UploadRejected("SCAN_FAILED")
            for ((source, target) in listOf(scannerPreview to preview, scannerSheet to sheet)) {
                if (!Files.isRegularFile(source, java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                    Files.size(source) !in 4..(2L * 1024 * 1024)) throw UploadRejected("SCAN_FAILED")
                capacity.store(Files.size(source), { Files.newInputStream(source) }, safeResolve(target))
            }
            return InspectedImport(inspection, preview, sheet)
        } catch (e: Exception) {
            generated.forEach { runCatching { Files.deleteIfExists(safeResolve(it)) } }
            throw e
        } finally {
            try {
                listOf(partial, incoming, verdict, scannerPreview, scannerSheet).forEach { runCatching { Files.deleteIfExists(it) } }
            } finally { inspectionSlot.release() }
        }
    }

    fun cleanupImportedImages(names: Collection<String>) {
        names.forEach { Files.deleteIfExists(safeResolve(it)) }
    }

    fun sha256(path: Path): String = sha256(Files.newInputStream(path))

    internal fun sha256(stream: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        stream.use { input ->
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
        deleted + if (isolatedDecode) cleanupStaleScanInput(Path.of("/incoming"), cutoff) else 0
    }

    internal fun cleanupStaleScanInput(inbox: Path, cutoff: java.time.Instant): Int {
        if (!Files.isDirectory(inbox, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return 0
        val names = Regex("""(?:upload|import)_[a-f0-9-]{36}\.(?:mp4|mov|mkv|webm|avi|m4v)|\.(?:upload|import)_[a-f0-9-]{36}\.(?:mp4|mov|mkv|webm|avi|m4v)\.part""")
        var count = 0
        Files.list(inbox).use { entries ->
            entries.filter { names.matches(it.fileName.toString()) }
                .filter { Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) }
                .forEach { path ->
                    if (runCatching {
                        Files.getLastModifiedTime(path, java.nio.file.LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff) &&
                            Files.deleteIfExists(path)
                    }.getOrDefault(false)) count++
                }
        }
        return count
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
