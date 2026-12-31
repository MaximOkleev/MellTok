package com.melltok.service

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.security.MessageDigest

internal const val BLOCK = 256 * 1024

internal fun FileChannel.readBlock(buffer: ByteBuffer, length: Int) {
    buffer.clear().limit(length)
    while (buffer.hasRemaining()) if (read(buffer) < 0) throw IOException("Incomplete media")
    buffer.flip()
}

/** One descriptor per response. Verify even cached Range reads before exposing each block. */
class MediaRead internal constructor(
    val path: Path, val size: Long, val etag: String,
    private val channel: FileChannel, private val blocks: List<ByteArray>?
) : AutoCloseable {
    override fun close() = channel.close()

    fun stream(start: Long): InputStream {
        if (blocks == null) return Channels.newInputStream(channel.position(start))
        channel.position(start - start % BLOCK)
        return object : InputStream() {
            private val buffer = ByteBuffer.allocate(BLOCK).apply { limit(0) }
            private val digest = MessageDigest.getInstance("SHA-256")
            private var offset = start

            private fun availableBlock(): Boolean {
                if (buffer.hasRemaining()) return true
                if (offset >= size) return false
                val index = (offset / BLOCK).toInt()
                channel.readBlock(buffer, minOf(size - channel.position(), BLOCK.toLong()).toInt())
                digest.update(buffer.asReadOnlyBuffer())
                if (!digest.digest().contentEquals(blocks[index])) throw IOException("Media changed during read")
                buffer.position((offset % BLOCK).toInt())
                offset += buffer.remaining()
                return true
            }

            override fun read(): Int = if (availableBlock()) buffer.get().toInt() and 255 else -1

            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!availableBlock()) return -1
                val count = minOf(len, buffer.remaining())
                buffer.get(bytes, off, count)
                return count
            }

            override fun close() = channel.close()
        }
    }
}
