package com.telegramtv

import android.net.Uri
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.LocalContentColor
import com.telegramtv.ai.Line
import com.telegramtv.subtitles.*
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.ui.PlayerScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Movies whose subtitles are text inside the file, and not part of the picture. */
class OwnSubtitlesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as App
    private val spanish = (0..13).map { Cue(it * 1000L + 200, it * 1000L + 1000, "Hola $it") }
    private val french = (0..13).map { Cue(it * 1000L + 200, it * 1000L + 1000, "Bonjour $it") }

    private fun movie(): File {
        val mp4 = File(app.cacheDir, "own.mp4")
        recordVideo(mp4, "video/avc", 15_000) { canvas, ms -> drawScene(canvas, ms); null }
        return File(app.cacheDir, "own.mkv").also { makeMkv(mp4, it, listOf("spa" to spanish, "fre" to french)) }
    }

    @Test fun readsTranslatesAndReplacesTheMoviesOwnSubtitles() = check(false)

    /** With text saved from the picture before, and through the other translate button. This read the picture again. */
    @Test fun everyTranslateButtonUsesTheMoviesOwnSubtitles() = check(true)

    /** A model that the provider has retired: a short notice on a clear screen, then one press to go on with the new one. */
    @Test fun aRetiredModelIsReplacedWithOnePress() = check(false, true)

    private fun check(afterPicture: Boolean, retired: Boolean = false) {
        instrumentation.setInTouchMode(false)
        val movie = movie()
        fun read(track: Int, from: Long, until: Long) = runBlocking {
            mutableListOf<Cue>().also { found -> EmbeddedSubtitles(FileSource(movie), track).scan(from, until, {}, { found += it }) }
        }
        assertEquals(spanish, read(0, 0, Long.MAX_VALUE))
        assertEquals(french, read(1, 0, Long.MAX_VALUE))
        assertEquals(french.filter { it.endMs > 7_000 }, read(1, 7_000, Long.MAX_VALUE))
        assertEquals(french.filter { it.startMs < 5_000 }, read(1, 0, 5_000))

        val folder = File(app.cacheDir, "own-test").apply { deleteRecursively(); mkdirs() }
        val maker = SubtitleMaker(app.telegram, SubtitleStore(folder), app.settings, folder, app.assets, app.subtitles.report, {
            val file = FileSource(movie)
            object : com.telegramtv.player.MovieSource() {
                override fun getSize() = file.size
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) = file.readAt(position, buffer, offset, size)
                override fun close() = file.close()
            }
        }) { texts, language ->
            if (retired && app.settings.model(app.settings.provider) != "new-model") {
                throw com.telegramtv.ai.AiException("This model is gone.", permanent = true, replacement = "new-model")
            }
            texts.map { Line(it, "$language $it") } }
        val files = DataSource.Factory {
            val real = FileDataSource()
            object : DataSource by real {
                override fun open(spec: DataSpec) = real.open(spec.withUri(Uri.fromFile(movie)))
            }
        }
        val entry = MediaEntry(1, 1, "own-${System.nanoTime()}", 1000, "Test.mkv", 10, true, true, null)
        if (afterPicture) SubtitleStore(folder).save(entry.uniqueId, "burned-in", SubtitleStore.ORIGINAL, listOf(Cue(300, 900, ">> NN /")), false)
        val language = app.settings.language
        app.settings.chooseLanguage("English")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        androidx.tv.material3.MaterialTheme(colors) {
                            CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                                PlayerScreen(app.telegram, app.progress, maker, app.settings, entry, files, { FileSource(movie) })
                            }
                        }
                    }
                }
                Thread.sleep(2500)
                for (attempt in 1..5) { // a busy emulator may not have the screen ready
                    if ("Translate this movie's" in texts()) break
                    press(KeyEvent.KEYCODE_MENU)
                    Thread.sleep(1500)
                }
                assertTrue(texts(), "Translate this movie's Spanish subtitles" in texts())
                if (afterPicture) assertTrue(texts(), (1..25).any {
                    click("Translate Spanish to English with AI").also { done -> if (!done) press(KeyEvent.KEYCODE_DPAD_DOWN) }
                })
                else press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
                if (retired) {
                    press(KeyEvent.KEYCODE_MENU) // closes the panel
                    fun wait(what: String, shown: Boolean) {
                        for (attempt in 1..75) if ((what in texts()) != shown) Thread.sleep(200)
                        assertEquals("$what in ${texts()}", shown, what in texts())
                    }
                    wait("This model is gone.", true)
                    assertFalse(texts(), "Step" in texts() || "Taking the" in texts())
                    wait("This model is gone.", false)
                    press(KeyEvent.KEYCODE_MENU)
                    wait("Use new-model and translate again", true)
                    assertTrue(click("Use new-model and translate again"))
                }
                var seen = ""
                // The short movie is over by the time a retired model is replaced.
                if (!retired) for (attempt in 1..40) {
                    seen = texts()
                    if ("English Hola" in seen) break
                    Thread.sleep(200)
                }
                if (!retired) assertTrue("$seen ${maker.state.value} ${maker.report.text.value}", "English Hola" in seen)
                var hidden = false
                scenario.onActivity { activity ->
                    fun walk(view: View) {
                        if (view is SubtitleView) hidden = view.visibility == View.INVISIBLE
                        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
                    }
                    walk(activity.window.decorView)
                }
                if (!retired) assertTrue("the player's own text is hidden", hidden)
                for (attempt in 1..150) if (maker.state.value.running) Thread.sleep(200)
                assertNull(maker.state.value.problem)
                assertEquals(spanish.map { "English ${it.text}" }, maker.shown(entry.uniqueId, "English").map { it.text })
                assertEquals(0, maker.ownTrack(entry.uniqueId))
                val report = maker.report.text.value
                assertTrue(report, "Way: Subtitle track 1" in report && "Subtitles in the file: es application/x-subrip, fr application/x-subrip" in report)
            }
        } finally {
            maker.stop()
            app.settings.chooseLanguage(language)
            app.getSharedPreferences("ai", 0).edit().remove("model ${app.settings.provider.name}").commit()
        }
    }

    private fun press(vararg keys: Int) = keys.forEach {
        instrumentation.sendKeyDownUpSync(it)
        Thread.sleep(300)
    }

    private fun click(text: String): Boolean {
        fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null || node.text?.toString() == text) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        var node = find(instrumentation.uiAutomation.rootInActiveWindow)
        while (node != null && !node.isClickable) node = node.parent
        return node?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun texts(): String {
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
        val all = StringBuilder()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null) return
            node.text?.let { all.append(it).append('|') }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(instrumentation.uiAutomation.rootInActiveWindow)
        return all.toString()
    }
}
