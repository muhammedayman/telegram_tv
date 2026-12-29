package com.telegramtv

import com.telegramtv.subtitles.Cue
import com.telegramtv.subtitles.Srt
import com.telegramtv.subtitles.SubtitleStore
import com.telegramtv.telegram.isPlayable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubtitleStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val cues = listOf(Cue(1_500, 3_250, "नमस्ते\nHello"), Cue(3_661_001, 3_662_000, "வணக்கம்"))

    @Test fun savedSubtitlesSurviveANewStore() {
        SubtitleStore(temp.root).save("AgAD_x-1", "burned-in", "hi", cues, true)
        val loaded = SubtitleStore(temp.root).load("AgAD_x-1", "burned-in", "hi")!!
        assertTrue(loaded.complete)
        assertEquals(cues, loaded.cues)
    }

    @Test fun languagesSourcesAndVideosAreSeparate() {
        val store = SubtitleStore(temp.root)
        store.save("v", "track-1", SubtitleStore.ORIGINAL, cues, true)
        assertNull(store.load("v", "track-1", "ta"))
        assertNull(store.load("v", "burned-in", SubtitleStore.ORIGINAL))
        assertNull(store.load("w", "track-1", SubtitleStore.ORIGINAL))
    }

    @Test fun partialWorkIsReplacedWhenFinished() {
        val store = SubtitleStore(temp.root)
        store.save("v", "track-1", "ta", cues.take(1), false)
        store.save("v", "track-1", "ta", cues, false)
        assertFalse(store.load("v", "track-1", "ta")!!.complete)
        store.save("v", "track-1", "ta", cues, true)
        assertTrue(store.load("v", "track-1", "ta")!!.complete)
        assertEquals(1, temp.root.walk().count { it.isFile })
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsPathsInNames() {
        SubtitleStore(temp.root).save("../x", "track-1", "ta", cues, true)
    }

    @Test fun parsesWindowsFilesAndSkipsJunk() {
        val text = "\uFEFF1\r\n00:00:01,000 --> 00:00:02,000\r\nHi\r\n\r\njunk\r\n\r\n2\r\n00:00:03.000 --> 00:00:04.500\r\nA\r\nB\r\n"
        assertEquals(listOf(Cue(1000, 2000, "Hi"), Cue(3000, 4500, "A\nB")), Srt.parse(text))
    }

    @Test fun blankLinesInACueDoNotSplitIt() {
        assertEquals(listOf(Cue(0, 1, "a\nb")), Srt.parse(Srt.format(listOf(Cue(0, 1, "a\n\nb")))))
    }

    @Test fun mkvSentAsAFileIsPlayable() {
        assertTrue(isPlayable("Movie.MKV", "application/octet-stream"))
        assertFalse(isPlayable("book.pdf", "application/pdf"))
    }
}
