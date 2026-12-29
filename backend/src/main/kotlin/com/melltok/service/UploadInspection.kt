package com.melltok.service

import com.melltok.exception.ValidationException
import com.melltok.model.Video
import com.melltok.exception.ConflictException
import java.nio.file.Path

data class StoredUpload(val name: String, val path: Path, val inspection: UploadInspection?)
data class InspectedImport(val inspection: UploadInspection, val preview: String, val thumbnailSheet: String)

data class UploadInspection(val hash: String, val width: Int, val height: Int, val seconds: Int, val signature: String) {
    companion object {
        fun parse(value: String): UploadInspection {
            val fields = value.split(' ')
            if (fields.size != 6 || fields[0] != "CLEAN") throw UploadRejected(when (value) {
                "AV_BLOCKED", "AV_UNAVAILABLE", "DURATION_LIMIT", "RESOLUTION_LIMIT", "INVALID_MEDIA" -> value
                else -> "SCAN_FAILED"
            })
            val width = fields[2].toIntOrNull() ?: 0
            val height = fields[3].toIntOrNull() ?: 0
            val seconds = fields[4].toIntOrNull() ?: 0
            if (minOf(width, height) !in 1..2160 || maxOf(width, height) > 3840 || seconds !in 1..600 ||
                !fields[1].matches(Regex("[a-f0-9]{64}")) || !fields[5].matches(Regex("[a-f0-9]{90}")))
                throw UploadRejected("SCAN_FAILED")
            return UploadInspection(fields[1], width, height, seconds, fields[5])
        }
    }

    fun similar(other: String): Boolean {
        if (!other.matches(Regex("[a-f0-9]{90}"))) return false
        fun bits(s: String, i: Int) = s.substring(i, i + 16).toULong(16)
        fun light(s: String, i: Int) = s.substring(i + 16, i + 18).toInt(16)
        return (0 until 90 step 18).count { i ->
            (bits(signature, i) xor bits(other, i)).countOneBits() <= 8 &&
                kotlin.math.abs(light(signature, i) - light(other, i)) <= 18
        } >= 4
    }
}

class UploadRejected(val reason: String) : ValidationException("Upload check failed")

internal val reviewCodes = setOf("CLEAR", "SENSITIVE", "VIOLENCE", "UNCERTAIN")

fun Video.requireUploadApproval() {
    if (publicationRights != null && publicationRights != "AUTHORIZED")
        throw ConflictException("Publication rights must be confirmed")
    if (uploadReview != null && (uploadApprovedAt == null || uploadReview !in reviewCodes || visualSignature == null))
        throw ConflictException("Manual approval required")
}
