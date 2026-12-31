package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.model.Video
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class CatalogMediaGuardTest {
    @TempDir lateinit var root: Path

    @Test
    fun `verified file cannot be served after content is changed at the same size`() {
        val files = VideoFileService(root.toString(), 0, verifyMediaIntegrity = true)
        val path = Files.writeString(root.resolve("video.mp4"), "original")
        val video = Video(storedFileName = "video.mp4", sizeBytes = Files.size(path), fileHash = files.sha256(path))
        assertEquals(path, files.resolveCatalog(video))
        assertEquals(path, files.resolveCatalog(video))
        Files.writeString(path, "tampered")
        Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis() + 2000))
        assertThrows(NotFoundException::class.java) { files.resolveCatalog(video) }
        assertThrows(NotFoundException::class.java) { files.requirePublicationIntegrity(video) }
        Files.writeString(path, "original")
        Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis() + 4000))
        assertEquals(path, files.resolveCatalog(video))
    }

    @Test
    fun `unknown hash or wrong size refuses cloud media but local mode stays compatible`() {
        val path = Files.writeString(root.resolve("legacy.mp4"), "legacy")
        val video = Video(storedFileName = "legacy.mp4")
        assertThrows(NotFoundException::class.java) {
            VideoFileService(root.toString(), 0, verifyMediaIntegrity = true).resolveCatalog(video)
        }
        assertEquals(path, VideoFileService(root.toString(), 0).resolveCatalog(video))
    }

    @Test
    fun `preview validation rejects damaged image and damaged original`() {
        val files = VideoFileService(root.toString(), 0, verifyMediaIntegrity = true)
        val path = Files.writeString(root.resolve("video.mp4"), "original")
        val image = Files.write(root.resolve("preview.jpg"),
            byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 0xff.toByte(), 0xd9.toByte()))
        val video = Video(storedFileName = "video.mp4", sizeBytes = Files.size(path),
            fileHash = files.sha256(path), previewFileName = image.fileName.toString())
        assertEquals(image, files.resolveCatalogImage(video, video.previewFileName))
        Files.writeString(image, "invalid")
        assertThrows(NotFoundException::class.java) { files.resolveCatalogImage(video, video.previewFileName) }
        Files.delete(path)
        assertThrows(NotFoundException::class.java) { files.resolveCatalogImage(video, video.previewFileName) }
    }

    @Test
    fun `trash marker records identity and rollback never overwrites a replacement`() {
        val files = VideoFileService(root.toString(), 0)
        val path = Files.writeString(root.resolve("video.mp4"), "original")
        val hash = files.sha256(path)
        val staged = files.stageDelete(listOf("video.mp4"))
        val target = staged.moves.single().second
        val marker = target.resolveSibling(target.fileName.toString().substringBefore('_') + ".json")
        val json = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(Files.readString(marker))
        assertEquals(hash, json["sha256"].asText())
        assertEquals("video.mp4", json["name"].asText())
        Files.writeString(path, "replacement")
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) { files.restore(staged) }
        assertEquals("replacement", Files.readString(path))
        assertEquals("original", Files.readString(target))
        assertTrue(Files.exists(marker))
    }

    @Test
    fun `cleanup retains an old non-protocol file and still-reserved partial`() {
        val files = VideoFileService(root.toString(), 0)
        val old = Files.writeString(root.resolve(".0123456789abcdef0123456789abcdef.part"), "temporary")
        val reserved = Files.writeString(root.resolve(".abcdef0123456789abcdef0123456789.part"), "staged")
        val marker = Files.createFile(root.resolve(reserved.fileName.toString() + ".reserve-100"))
        val unrelated = Files.writeString(root.resolve("original.mp4.tmp"), "unknown")
        listOf(old, reserved, unrelated).forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(0)) }
        assertEquals(1, files.cleanupTemporaryFiles())
        assertFalse(Files.exists(old))
        assertTrue(Files.exists(reserved))
        assertTrue(Files.exists(marker))
        assertTrue(Files.exists(unrelated))
    }
}
