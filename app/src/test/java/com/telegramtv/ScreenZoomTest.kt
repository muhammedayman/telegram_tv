package com.telegramtv

import com.telegramtv.player.*
import org.junit.Assert.*
import org.junit.Test

class ScreenZoomTest {
    private val w = 160
    private val h = 180
    private fun picture(bright: (Int, Int) -> Boolean) = IntArray(w * h) { if (bright(it % w, it / w)) 0xFF808080.toInt() else 0xFF101010.toInt() }

    @Test fun findsBarsAndKeepsSubtitlesInThem() {
        val film = findBars(picture { _, y -> y in 23 until 157 }, w, h)!!
        assertEquals(23.5f / h, film.height, 0.001f)
        assertEquals(0f, film.width, 0f)
        val withText = findBars(picture { x, y -> y in 23 until 157 || (y in 165..170 && x in 50..110) }, w, h)!!
        assertTrue(film.and(withText).height < 0.06f)
        assertNull(findBars(picture { x, y -> x < 20 && y < 20 }, w, h)) // too dark to judge
    }

    @Test fun fillsTheScreen() {
        val wide = 16f / 9
        assertEquals(Zoom(), autoZoom(1920, 1080, wide, Bars()))
        assertEquals(1.351f, autoZoom(1920, 1080, 2.4f, Bars()).height, 0.01f) // bars outside the video
        assertEquals(1.333f, autoZoom(1920, 1080, wide, Bars(height = 0.125f)).height, 0.01f) // and inside it
        val widest = autoZoom(1920, 1080, wide, Bars(height = 0.18f)) // seen on a real TV
        assertEquals(1.36f, widest.width, 0.001f)
        assertEquals(1f, widest.height * 0.64f, 0.01f)
        assertEquals(1f, autoZoom(1920, 1080, 4f / 3, Bars()).height, 0f) // would cut off subtitles
        assertEquals(1.333f, autoZoom(1920, 1080, wide, Bars(0.125f, 0.125f)).width, 0.01f)
        assertEquals(Zoom(), autoZoom(0, 0, wide, Bars()))
    }
}
