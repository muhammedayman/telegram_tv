package com.telegramtv

import com.telegramtv.player.resumePosition
import com.telegramtv.telegram.isVideo
import org.junit.Assert.*
import org.junit.Test

class WatchProgressTest {
    private val hour = 3_600_000L

    @Test fun resumesInTheMiddleOnly() {
        assertEquals(0, resumePosition(5_000, hour))
        assertEquals(hour / 2, resumePosition(hour / 2, hour))
        assertEquals(0, resumePosition(hour - 60_000, hour))
    }

    @Test fun musicFilesAreNotVideos() {
        assertTrue(isVideo("Movie.mkv", "application/octet-stream"))
        assertFalse(isVideo("song.flac", "audio/flac"))
    }
}
