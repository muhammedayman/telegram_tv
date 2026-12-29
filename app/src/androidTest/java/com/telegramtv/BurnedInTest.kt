package com.telegramtv

import android.graphics.Color
import android.graphics.Paint
import android.media.*
import androidx.test.platform.app.InstrumentationRegistry
import com.telegramtv.ai.AiSettings
import com.telegramtv.ai.Provider
import com.telegramtv.subtitles.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/** Makes a video with Malayalam text drawn into the picture, then finds and reads that text. */
class BurnedInTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val first = "നീ എവിടെ പോകുന്നു"
    private val second = "ഞാൻ വീട്ടിലേക്ക് പോകുന്നു"

    @Test fun findsAndReadsMalayalam() = findsAndReads("video/avc")

    /** Most newer films use this format. Not every device can make a test video in it. */
    @Test fun findsAndReadsMalayalamInHevc() {
        val canMake = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && "video/hevc" in it.supportedTypes }
        org.junit.Assume.assumeTrue(canMake)
        findsAndReads("video/hevc")
    }

    /** What a TV does whose hardware decoder can't be used: a decoder that fails first, then Android's own. */
    @Test fun findsAndReadsWithoutHardware() = findsAndReads("video/avc", true)

    private fun findsAndReads(type: String, withoutHardware: Boolean = false) = runBlocking {
        val video = File(context.cacheDir, "burned.mp4")
        val shown = makeVideo(video, type)
        val found = mutableListOf<SubtitlePicture>()
        BurnedInScanner(FileSource(video), 1280, withoutHardware, if (withoutHardware) "missing.decoder" else null).scan(0, {}, { found += it })
        val texts = PhoneReader.open(context.assets, File(context.cacheDir, "tesseract"), "Malayalam").use { reader -> found.map { reader.read(it.strip) } }
        val report = "shown $shown: " + found.indices.joinToString { "${found[it].startMs}-${found[it].endMs} '${texts[it]}'" }
        android.util.Log.i("BurnedInTest", "found: $report")
        assertEquals(report, 2, found.size)
        for (i in 0..1) { // samples are 320 ms apart
            assertTrue(report, kotlin.math.abs(found[i].startMs - shown[i].first) <= 400)
            assertTrue(report, kotlin.math.abs(found[i].endMs - shown[i].last) <= 400)
        }
        assertTrue(report, similar(first, texts[0]))
        assertTrue(report, similar(second, texts[1]))
    }

    @Test fun reportsWhatThisDeviceCanDo() = runBlocking {
        val app = context.applicationContext as App
        app.subtitles.testDevice()
        val report = app.subtitles.report.text.value
        android.util.Log.i("BurnedInTest", report)
        assertTrue(report, "Text reader test: works" in report && "Picture test: works" in report && "Decoders: c2" in report)
    }

    /** The whole way of live translation, from the movie's picture to the saved text that the player shows. */
    @Test fun readsTranslatesAndSaves() {
        val app = context.applicationContext as App
        val video = File(context.cacheDir, "live.mp4")
        makeVideo(video, "video/avc")
        val folder = File(context.cacheDir, "live-test").apply { deleteRecursively(); mkdirs() }
        var failures = 1
        val maker = SubtitleMaker(app.telegram, SubtitleStore(folder), app.settings, folder, context.assets, app.subtitles.report, {
            val file = FileSource(video)
            object : com.telegramtv.player.MovieSource() {
                override fun getSize() = file.size
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) = file.readAt(position, buffer, offset, size)
                override fun close() = file.close()
            }
        }) { texts, _ ->
            if (failures-- > 0) throw com.telegramtv.ai.AiException("part of the text", aboutText = true)
            texts.map { com.telegramtv.ai.Line(it, "T $it") }
        }
        val before = app.settings.filmLanguage
        try {
            app.settings.chooseFilmLanguage("Malayalam")
            // From the second subtitle on, then the part before it.
            maker.start(com.telegramtv.telegram.MediaEntry(1, 1, "livetest", 1, "Test.mp4", 10, true, true, null), Reader.PHONE_AND_AI, 4_300)
            val until = System.currentTimeMillis() + 60_000
            while (maker.state.value.running && System.currentTimeMillis() < until) Thread.sleep(200)
            val report = "${maker.state.value}\n${app.subtitles.report.text.value}"
            assertFalse(report, maker.state.value.running)
            assertNull(report, maker.state.value.problem)
            val shown = maker.shown("livetest", app.settings.language)
            assertEquals(report, 2, shown.size)
            assertTrue("$shown", shown.all { it.text.startsWith("T ") } && similar("T $first", shown[0].text) && similar("T $second", shown[1].text))
            assertTrue(maker.original("livetest")!!.complete)
        } finally {
            maker.stop()
            app.settings.chooseFilmLanguage(before)
        }
    }

    /** Such a file made every read button do nothing. */
    @Test fun emptyReadingDoesNotBlockTheMovie() {
        val app = context.applicationContext as App
        val folder = File(context.filesDir, "subtitles/emptytest").apply { mkdirs() }
        try {
            File(folder, "burned-in.original.srt").writeText("")
            assertNull(app.subtitles.original("emptytest"))
            File(folder, "burned-in.original.srt").writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
            assertEquals(1, app.subtitles.original("emptytest")?.cues?.size)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun keysAreEncryptedOnDisk() {
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("test-$name", mode)
        }
        val settings = AiSettings(isolated)
        settings.setKey(Provider.GEMINI, "my-test-value")
        assertEquals("my-test-value", AiSettings(isolated).key(Provider.GEMINI))
        val stored = isolated.getSharedPreferences("ai", 0).all.values.joinToString()
        assertFalse(stored.contains("my-test-value"))
        settings.removeKey(Provider.GEMINI)
        assertNull(settings.key(Provider.GEMINI))
    }

    /** Returns when each text was really on screen, because a busy emulator holds some frames longer than planned. */
    private fun makeVideo(target: File, type: String): List<LongRange> {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 52f; textAlign = Paint.Align.CENTER }
        val outline = Paint(fill).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 8f }
        val drawn = recordVideo(target, type, 9_000) { canvas, ms ->
            drawScene(canvas, ms)
            val text = when (ms) { in 1000..3300 -> first; in 5000..7300 -> second; else -> null }
            if (text != null) {
                canvas.drawText(text, 640f, 650f, outline)
                canvas.drawText(text, 640f, 650f, fill)
            }
            text
        }
        return listOf(first, second).map { text ->
            drawn[drawn.indexOfFirst { it.second == text }].first..drawn[drawn.indexOfLast { it.second == text } + 1].first
        }
    }
}
