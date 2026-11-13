package com.melltok.service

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

    @Test
    fun `minimum trusted watch adapts to clip duration`() {
        assertEquals(2, VideoScoring.minimumWatchSec(2))
        assertEquals(3, VideoScoring.minimumWatchSec(10))
        assertEquals(5, VideoScoring.minimumWatchSec(45))
        assertEquals(8, VideoScoring.minimumWatchSec(120))
        assertFalse(VideoScoring.hasMinimumWatch(7.99, 120))
        assertTrue(VideoScoring.hasMinimumWatch(8.0, 120))
    }

    @Test
    fun `completion and engagement require real playback for current clients`() {
        assertFalse(VideoScoring.isCompletedPlayback(120, 1.0, 120))
        assertTrue(VideoScoring.isCompletedPlayback(120, 108.0, 120))
        assertTrue(VideoScoring.isCompletedPlayback(26, 25.0, 30))
        assertTrue(VideoScoring.isCompletedPlayback(90, null, 100))
        assertEquals(50, VideoScoring.watchedPercent(15.0, 30))
    }
}
