package com.telegramtv

import android.app.Instrumentation
import android.graphics.Color
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import java.io.File
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.LocalContentColor
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.ui.PlayerScreen
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
/** Opens the player and uses only the keys that every TV remote has. The video itself can't load here. */
class RemoteTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun press(vararg keys: Int) = keys.forEach {
        instrumentation.sendKeyDownUpSync(it)
        Thread.sleep(350)
    }

    private fun texts(): String {
        val found = StringBuilder()
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache() // it can lag behind the screen
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null) return
            node.text?.let { found.append(it).append('|') }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        for (attempt in 1..10) { // it takes a moment before the first screen can be read
            walk(instrumentation.uiAutomation.rootInActiveWindow)
            if (found.isNotEmpty()) break
            Thread.sleep(300)
        }
        return found.toString()
    }

    @Test fun subtitlesCanBeReachedWithArrowsOnly() {
        val app = instrumentation.targetContext.applicationContext as App
        instrumentation.uiAutomation
        val entry = MediaEntry(1, 1, "remote-test", 1000, "Test.mp4", 10, true, true, null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                        PlayerScreen(app.telegram, app.progress, app.subtitles, app.settings, entry)
                    }
                }
            }
            Thread.sleep(2500)
            press(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(600)
            instrumentation.uiAutomation.takeScreenshot().compress(
                android.graphics.Bitmap.CompressFormat.PNG, 90, java.io.File(app.cacheDir, "remote.png").outputStream(),
            )
            val panel = texts()
            assertTrue(panel, "1. Read the subtitles" in panel)
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(400)
            val after = texts()
            assertTrue(after, "1. Read the subtitles" !in after)
        }
    }

    private fun picture(name: String): android.graphics.Bitmap {
        val shot = instrumentation.uiAutomation.takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, File(instrumentation.targetContext.cacheDir, name).outputStream())
        return shot
    }

    /** Looks near the top left, away from the text and buttons. */
    private fun topIsBlack(shot: android.graphics.Bitmap) = (0 until shot.width / 2 step 10).all {
        val color = shot.getPixel(it, shot.height / 40)
        maxOf(Color.red(color), Color.green(color), Color.blue(color)) < 30
    }

    @Test fun blackBarsGoAwayAndSizesCanBeLocked() = checkBars(true)

    /** Like a TV that doesn't let apps copy its picture. */
    @Test fun blackBarsGoAwayWithoutCopyingTheScreen() = checkBars(false)

    private fun checkBars(canCopyScreen: Boolean) {
        val name = if (canCopyScreen) "copy" else "hidden"
        val app = instrumentation.targetContext.applicationContext as App
        app.getSharedPreferences("screen", 0).edit().clear().commit()
        val video = File(app.cacheDir, "bars.mp4")
        val black = android.graphics.Paint().apply { color = Color.BLACK }
        recordVideo(video, "video/avc", if (canCopyScreen) 15_000 else 25_000) { canvas, ms ->
            drawScene(canvas, ms)
            canvas.drawRect(0f, 0f, 1280f, 90f, black)
            canvas.drawRect(0f, 630f, 1280f, 720f, black)
            null
        }
        val files = DataSource.Factory {
            val real = FileDataSource()
            object : DataSource by real {
                override fun open(spec: DataSpec) = real.open(spec.withUri(Uri.fromFile(video)))
            }
        }
        val entry = MediaEntry(1, 1, "screen-test-${System.nanoTime()}", 1000, "Test.mp4", 10, true, true, null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    androidx.tv.material3.MaterialTheme(colors) {
                        CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                            PlayerScreen(app.telegram, app.progress, app.subtitles, app.settings, entry, files, { FileSource(video) }, canCopyScreen)
                        }
                    }
                }
            }
            Thread.sleep(2500)
            // Wait for a frame of the video, whose background isn't black.
            var before = picture(name + "-before.png")
            for (attempt in 1..20) {
                if (Color.blue(before.getPixel(before.width / 4, before.height / 4)) > 40) break
                Thread.sleep(300)
                before = picture(name + "-before.png")
            }
            assertTrue("video is shown. ${texts()}", Color.blue(before.getPixel(before.width / 4, before.height / 4)) > 40)
            assertTrue("bars at first", topIsBlack(before))
            repeat(4) { press(KeyEvent.KEYCODE_DPAD_UP) } // the first may only bring the controls back
            press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1000)
            assertTrue(texts(), "Auto maximize: Off" in texts())
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(if (canCopyScreen) 4000 else 9000)
            assertTrue(texts(), "Auto maximize: On" in texts() && "Black bars found: 1" in texts())
            assertFalse("bars are gone", topIsBlack(picture(name + "-auto.png")))

            // The app has to draw this itself, because the video hardware of many TVs can't zoom.
            fun drawnHere(): Boolean {
                var found = false
                fun walk(view: android.view.View) {
                    if (view is android.view.TextureView) found = true
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
                }
                scenario.onActivity { walk(it.window.decorView) }
                return found
            }
            assertTrue("drawn by the app", drawnHere())

            // Height +, which switches to choosing by hand, then lock.
            press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1500)
            val byHand = texts()
            assertTrue(byHand, "Auto maximize: Off" in byHand && "Lock this size" in byHand)
            repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1500)
            picture(name + "-locked.png")
            assertTrue(texts(), "Locked for every movie" in texts())
            val locked = com.telegramtv.player.ScreenSettings(app).locked!!
            assertTrue("$locked", locked.height > locked.width && locked.width > 1.2f)

            // Unlock, then back to normal size, which returns to the video hardware and shows the bars again.
            press(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1500)
            assertFalse("shown by the hardware again", drawnHere())
            val after = picture(name + "-after.png")
            assertTrue("bars are back", topIsBlack(after))
            assertTrue("video is still shown", Color.blue(after.getPixel(after.width / 4, after.height / 4)) > 25)
        }
        app.getSharedPreferences("screen", 0).edit().clear().commit()
    }

    @Test fun keyboardOpensOnlyAfterOk() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var screen: MainActivity
            var typed = ""
            scenario.onActivity {
                screen = it
                it.setContent {
                    CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                        androidx.compose.foundation.layout.Row {
                            com.telegramtv.ui.Pill("One", {})
                            var text by remember { mutableStateOf("") }
                            com.telegramtv.ui.InputField(text, { new -> text = new; typed = new }, "Search", {}, Modifier.width(200.dp))
                            com.telegramtv.ui.Pill("Two", { typed = "two" })
                        }
                    }
                }
            }
            fun keyboard(): Boolean {
                var shown = false
                instrumentation.runOnMainSync {
                    shown = androidx.core.view.ViewCompat.getRootWindowInsets(screen.window.decorView)!!
                        .isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
                }
                return shown
            }
            Thread.sleep(1500)
            press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT)
            Thread.sleep(1000)
            assertFalse("keyboard opened by itself", keyboard())
            press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals("two", typed)
            press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1500)
            assertTrue("keyboard opens with OK", keyboard())
            instrumentation.sendStringSync("abc")
            Thread.sleep(500)
            assertEquals("abc", typed)
        }
    }
}
