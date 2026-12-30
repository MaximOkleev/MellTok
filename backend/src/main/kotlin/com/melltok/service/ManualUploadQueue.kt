package com.melltok.service

import com.melltok.exception.*
import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.repository.UserRepository
import com.melltok.repository.VideoRepository
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.nio.channels.FileChannel
import java.nio.file.*
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class UploadTicket(val id: UUID, val requestId: UUID, val name: String, val size: Long,
                        val status: String, val error: String?, val videoId: Long?)
data class UploadList(val enabled: Boolean, val items: List<UploadTicket>)

@Service
class ManualUploadQueue(
    private val db: JdbcTemplate, private val tx: TransactionTemplate,
    private val files: VideoFileService, private val users: UserRepository,
    private val videos: VideoRepository, private val management: VideoManagementService
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "manual-upload-scan").apply { isDaemon = true } }
    private val running = AtomicBoolean()
    private val active = "status in ('QUEUED','SCANNING')"
    private val row = RowMapper { r, _ ->
        UploadTicket(r.getObject("id", UUID::class.java), r.getObject("request_id", UUID::class.java),
            r.getString("original_name"), r.getLong("size_bytes"), r.getString("display_status"),
            r.getString("error_code"), r.getObject("video_id") as Long?)
    }

    private fun pending(id: UUID) = files.baseDir.resolve(".manual-$id.pending")

    fun list(user: User): UploadList {
        if (!files.isolatedDecode) return UploadList(false, emptyList())
        return UploadList(true, db.query(
            """select m.*, case when m.status='QUARANTINED' then coalesce(v.status,'DELETED') else m.status end as display_status
                from manual_uploads m left join videos v on v.id=m.video_id
                where m.owner_id=? order by (m.status in ('QUEUED','SCANNING')) desc,m.created_at desc limit 40""",
            row, user.id))
    }

    fun accept(user: User, requestId: UUID, file: MultipartFile, caption: String?): UploadTicket {
        if (!files.isolatedDecode) throw UploadRejected("SCAN_FAILED")
        if (file.size !in 1..524288000L) throw UploadRejected("SIZE_LIMIT")
        validateVideoUpload(file)
        val name = file.originalFilename.orEmpty().substringAfterLast('/').substringAfterLast('\\').takeLast(255)
        val text = MetadataNormalizer.caption(caption)
        val digest = files.sha256(file.inputStream)
        val id = UUID.randomUUID()
        val path = pending(id)
        // Serialize admission only. No transaction or database connection waits for ClamAV.
        return tx.execute {
            db.queryForList("select pg_advisory_xact_lock(39429,1)")
            if (users.lockAccount(user.id)?.role != UserRole.ADMIN) throw ForbiddenException("Admin required")
            val previous = db.query("select *,status as display_status from manual_uploads where owner_id=? and request_id=?", row, user.id, requestId)
            if (previous.isNotEmpty()) {
                val same = db.queryForObject("select digest=? and caption is not distinct from ? and original_name=? " +
                    "from manual_uploads where id=?", Boolean::class.java, digest, text, name, previous.first().id)
                if (same != true) throw ConflictException("Request already used")
                return@execute previous.first()
            }
            if (videos.findByFileHash(digest) != null ||
                db.queryForObject("select exists(select 1 from manual_uploads where $active and digest=?)",
                    Boolean::class.java, digest) == true) throw ConflictException("Duplicate upload")
            val sizes = db.queryForList("select size_bytes from manual_uploads where $active", Long::class.java).map { checkNotNull(it) }
            if (sizes.size >= 10 || sizes.sum() + file.size > 2147483648L) throw UploadRejected("QUEUE_FULL")
            files.capacity.status().requireSpace(file.size + maxOf(file.size, sizes.maxOrNull() ?: 0L))
            files.capacity.store(file.size, { file.inputStream }, path)
            // Roll back only a newly staged file. An uncertain commit is reconciled by the sweeper.
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCompletion(status: Int) {
                        if (status == TransactionSynchronization.STATUS_ROLLED_BACK) Files.deleteIfExists(path)
                    }
                })
            db.update("""insert into manual_uploads
                (id,owner_id,request_id,original_name,extension,caption,size_bytes,digest,status)
                values (?,?,?,?,?,?,?,?,'QUEUED')""", id, user.id, requestId, name,
                name.substringAfterLast('.').lowercase(), text, file.size, digest)
            UploadTicket(id, requestId, name, file.size, "QUEUED", null, null)
        }!!
    }

    @Scheduled(fixedDelay = 1500)
    fun poll() {
        if (!files.isolatedDecode || !running.compareAndSet(false, true)) return
        executor.execute {
            try {
                // A process exit releases the lock. The next process resumes the oldest incomplete row.
                FileChannel.open(files.baseDir.resolve(".manual-scan.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
                    channel.tryLock()?.use { processNext() }
                }
            } catch (e: Exception) {
                log.warn("Manual upload queue will retry ({})", e.javaClass.simpleName)
            } finally { running.set(false) }
        }
    }

    private fun processNext() {
        val record = db.queryForList("select * from manual_uploads where $active order by created_at,id limit 1")
            .firstOrNull() ?: return
        val id = record["id"] as UUID
        val owner = record["owner_id"] as Long
        val name = "upload_$id." + record["extension"]
        val staged = pending(id)
        val target = files.baseDir.resolve(name)
        // A crash between rename and commit leaves the same bytes at the final path, still without a video row.
        val source = if (Files.exists(staged, LinkOption.NOFOLLOW_LINKS)) staged else target
        db.update("update manual_uploads set status='SCANNING',updated_at=now() where id=?", id)
        try {
            if (users.findById(owner).orElse(null)?.role != UserRole.ADMIN) throw UploadRejected("FORBIDDEN")
            if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.size(source) != record["size_bytes"])
                throw UploadRejected("SCAN_FAILED")
            val inspection = files.scanUpload(name, Files.size(source)) { Files.newInputStream(source) }
            if (inspection.hash != record["digest"]) throw UploadRejected("SCAN_FAILED")
            tx.executeWithoutResult {
                val user = users.lockAccount(owner)?.takeIf { it.role == UserRole.ADMIN }
                    ?: throw UploadRejected("FORBIDDEN")
                if (source == staged) Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE)
                val video = management.registerUpload(StoredUpload(name, target, inspection),
                    record["original_name"] as String, record["caption"] as String?, null, null, user)
                db.update("update manual_uploads set status='QUARANTINED',video_id=?,updated_at=now() where id=?",
                    video.id, id)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (e is UploadRejected && e.reason == "SCAN_BUSY") {
                db.update("update manual_uploads set status='QUEUED',updated_at=now() where id=?", id)
                return
            }
            val code = when (e) {
                is UploadRejected -> e.reason
                is StorageCapacityException -> "STORAGE_" + e.reason.uppercase()
                is ConflictException -> "CONFLICT"
                else -> "SCAN_FAILED"
            }
            // Never remove media on a lost commit acknowledgement.
            if (db.update("update manual_uploads set status='FAILED',error_code=?,updated_at=now() " +
                    "where id=? and status='SCANNING'", code, id) == 1) cleanupFailed(id, name)
        }
    }

    private fun cleanupFailed(id: UUID, name: String) {
        Files.deleteIfExists(pending(id))
        if (videos.countMediaReferences(listOf(name)) == 0L) Files.deleteIfExists(files.baseDir.resolve(name))
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 3600000)
    fun sweep() {
        if (!files.isolatedDecode) return
        for (r in db.queryForList("select id,extension from manual_uploads where status='FAILED'")) {
            val id = r["id"] as UUID
            cleanupFailed(id, "upload_$id." + r["extension"])
        }
        val cutoff = Instant.now().minusSeconds(86400)
        Files.newDirectoryStream(files.baseDir, ".manual-*.pending").use { paths ->
            for (file in paths) {
                val id = runCatching { UUID.fromString(file.fileName.toString().removePrefix(".manual-").removeSuffix(".pending")) }
                    .getOrNull() ?: continue
                if (Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff) &&
                    db.query("select *,status as display_status from manual_uploads where id=?", row, id).isEmpty()) Files.deleteIfExists(file)
            }
        }
        db.update("delete from manual_uploads where not ($active) and updated_at < now() - interval '7 days'")
    }

    @PreDestroy
    fun shutdown() { executor.shutdownNow() }
}
