package com.melltok.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class UploadInspectionTest {
    private val hash = "a".repeat(64)
    private val signature = "0123456789abcdef80".repeat(5)

    @Test
    fun `valid bounded inspection accepts a similar re-encode but rejects unrelated frames`() {
        val result = UploadInspection.parse("CLEAN $hash 1080 1920 30 $signature")
        assertEquals(30, result.seconds)
        assertTrue(result.similar("0123456789abcded82".repeat(5)))
        assertFalse(result.similar("fedcba987654321080".repeat(5)))
        assertFalse(result.similar("x".repeat(90)))
    }

    @Test
    fun `failure, malformed verdict, stale DB, oversize and overlong media never pass`() {
        for (code in listOf("AV_UNAVAILABLE", "AV_BLOCKED", "INVALID_MEDIA", "DURATION_LIMIT", "RESOLUTION_LIMIT")) {
            assertEquals(code, assertThrows(UploadRejected::class.java) { UploadInspection.parse(code) }.reason)
        }
        for (value in listOf("ok", "CLEAN $hash 1080 1920 601 $signature",
            "CLEAN $hash 2161 2161 2 $signature", "CLEAN x 160 240 2 $signature",
            "CLEAN $hash 160 240 2 wrong")) {
            assertEquals("SCAN_FAILED", assertThrows(UploadRejected::class.java) { UploadInspection.parse(value) }.reason)
        }
    }
}
