package com.melltok.service

import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "MELLTOK_DISPOSABLE_POSTGRES", matches = "true")
class ManualScanRetryTest @Autowired constructor(
    private val db: JdbcTemplate, private val tx: TransactionTemplate,
    private val users: UserRepository, private val videos: VideoRepository,
    private val management: VideoManagementService
) {
    @Test
    fun `retain pending bytes then register once or expire without publishing`(@TempDir root: Path) {
        val admin = users.saveAndFlush(User(username = "scan-test", passwordHash = "unused", role = UserRole.ADMIN))
        val files = spy(VideoFileService(root.toString(), 0, isolatedDecode = true))
        val queue = ManualUploadQueue(db, tx, files, users, videos, management)
        val file = MockMultipartFile("file", "synthetic.mp4", "video/mp4", "0000ftypABCD".toByteArray())
        val hash = files.sha256(file.inputStream)
        val request = UUID.randomUUID()
        doThrow(UploadRejected("AV_UNAVAILABLE")).doReturn(UploadInspection(hash, 160, 240, 2, "0".repeat(90)))
            .whenever(files).scanUpload(any(), any(), any())
        try {
            val id = queue.accept(admin, request, file, null).id
            fun state() = db.queryForObject("select status from manual_uploads where id=?", String::class.java, id)
            queue.processNext()
            assertEquals("QUEUED", state())
            assertTrue(Files.exists(root.resolve(".manual-$id.pending")))
            queue.processNext()
            assertNull(videos.findByFileHash(hash))
            db.update("update manual_uploads set updated_at=now()-interval '31 seconds' where id=?", id)
            queue.processNext()
            queue.processNext()
            assertEquals("QUARANTINED", state())
            assertEquals(VideoStatus.QUARANTINED, videos.findByFileHash(hash)?.status)
            assertEquals(id, queue.accept(admin, request, file, null).id)
            assertEquals(1L, db.queryForObject("select count(*) from videos where file_hash=?", Long::class.java, hash))
            val other = MockMultipartFile("file", "next.mp4", "video/mp4", "0000ftypXYZW".toByteArray())
            val old = queue.accept(admin, UUID.randomUUID(), other, null).id
            db.update("update manual_uploads set created_at=now()-interval '25 hours' where id=?", old)
            queue.processNext()
            assertEquals("SCAN_EXPIRED", db.queryForObject("select error_code from manual_uploads where id=?", String::class.java, old))
            assertFalse(Files.exists(root.resolve(".manual-$old.pending")))
            verify(files, times(2)).scanUpload(any(), any(), any())
        } finally {
            queue.shutdown()
        }
    }
}
