package com.tgfeed.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VideoScoringTest {
    @Test
    fun `rating uses documented weights`() {
        assertEquals(21, VideoScoring.rating(10, 2, 1, 0))
        assertEquals(-2, VideoScoring.rating(10, 1, 1, 2))
    }

    @Test
    fun `completion accepts ninety percent or final five seconds`() {
        assertTrue(VideoScoring.isCompleted(90, 100))
        assertTrue(VideoScoring.isCompleted(26, 30))
        assertFalse(VideoScoring.isCompleted(80, 100))
        assertFalse(VideoScoring.isCompleted(10, null))
    }

    @Test
    fun `short videos need ninety percent and never complete at zero`() {
        for (duration in 1..10) {
            assertFalse(VideoScoring.isCompleted(0, duration))
            assertTrue(VideoScoring.isCompleted(duration, duration))
        }
        assertFalse(VideoScoring.isCompleted(1, 5))
        assertFalse(VideoScoring.isCompleted(5, 10))
        assertTrue(VideoScoring.isCompleted(9, 10))
    }

    @Test
    fun `progress is bounded and uses max position`() {
        assertEquals(50, VideoScoring.progressPercent(15, 30))
        assertEquals(100, VideoScoring.progressPercent(40, 30))
        assertNull(VideoScoring.progressPercent(1, null))
    }
}
