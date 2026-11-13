package com.melltok.service

import com.melltok.model.VideoProgress
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AbuseProtectionServiceTest {
    @Test
    fun `two second clip can receive a trusted view only after progress`() {
        val service = AbuseProtectionService()
        assertTrue(service.classifyView(1, 1, 2, null).suspicious)
        val progress = VideoProgress(userId = 1, videoId = 1, maxPositionSec = 2, watchedSec = 2.0)
        assertFalse(service.classifyView(1, 1, 2, progress).suspicious)
        assertTrue(service.classifyView(1, 1, 2, progress).suspicious)
    }

    @Test
    fun `long video still requires eight seconds`() {
        val service = AbuseProtectionService()
        val progress = VideoProgress(userId = 1, videoId = 2, maxPositionSec = 120, watchedSec = 7.0)
        assertTrue(service.classifyView(1, 2, 120, progress).suspicious)
        progress.watchedSec = 8.0
        assertFalse(service.classifyView(1, 2, 120, progress).suspicious)
    }

    @Test
    fun `seeking past the threshold is not a trusted view for current clients`() {
        val service = AbuseProtectionService()
        val progress = VideoProgress(userId = 1, videoId = 3, maxPositionSec = 120, watchedSec = 1.0)
        assertTrue(service.classifyView(1, 3, 120, progress).suspicious)
    }
}
