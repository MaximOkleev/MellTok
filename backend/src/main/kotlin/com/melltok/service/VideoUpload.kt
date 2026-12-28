package com.melltok.service

import com.melltok.exception.ValidationException
import org.springframework.web.multipart.MultipartFile

// Check the container family before reserving library space. This is a bounded
// format check, not a decoder or a claim that the entire file is playable.
internal fun validateVideoUpload(file: MultipartFile) {
    val extension = file.originalFilename?.substringAfterLast('.', "")?.lowercase()
    val header = file.inputStream.use { it.readNBytes(12) }.toString(Charsets.ISO_8859_1)
    val accepted = header.length == 12 && when (extension) {
        "mp4", "m4v" -> header.substring(4, 8) == "ftyp"
        "mov" -> header.substring(4, 8) in setOf("ftyp", "moov", "mdat", "wide")
        "webm", "mkv" -> header.startsWith("\u001a\u0045\u00df\u00a3") // EBML
        "avi" -> header.startsWith("RIFF") && header.endsWith("AVI ")
        else -> false
    }
    if (!accepted) throw ValidationException("Video file does not match a supported container")
}
