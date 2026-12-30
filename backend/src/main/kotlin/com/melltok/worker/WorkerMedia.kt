package com.melltok.worker

import com.melltok.exception.*
import com.melltok.service.VideoFileService
import org.springframework.stereotype.Service
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.Semaphore

class InvalidWorkerMedia : RuntimeException()

@Service
class WorkerMedia(private val files: VideoFileService) {
    private val slots = Semaphore(2)

    // Never hold database locks while hashing or writing a response.
    fun verified(source: Pair<String, Long>, ticket: Ticket, send: ((java.nio.file.Path) -> Unit)? = null) {
        if (!slots.tryAcquire()) throw TooManyRequestsException("Worker media busy")
        try {
            val (name, size) = source
            if (size !in 1..MAX_MEDIA) throw InvalidWorkerMedia()
            val path = files.resolveOptional(name) ?: throw InvalidWorkerMedia()
            val temporary = if (send != null) Files.createTempFile("melltok-worker-", ".tmp") else null
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                val deadline = System.nanoTime() + 60_000_000_000L
                var count = 0L
                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                    (temporary?.let { Files.newOutputStream(it) } ?: OutputStream.nullOutputStream()).use { out ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            if (count > size) throw InvalidWorkerMedia()
                            if (System.nanoTime() > deadline) throw TooManyRequestsException("Media check timed out")
                            hash.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                    }
                }
                if (count != size || HexFormat.of().formatHex(hash.digest()) != ticket.sha256) throw InvalidWorkerMedia()
                if (temporary != null) send?.invoke(temporary)
            } finally {
                if (temporary != null) Files.deleteIfExists(temporary)
            }
        } finally {
            slots.release()
        }
    }
}
