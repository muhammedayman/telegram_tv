package com.telegramtv

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.LocalContentColor
import com.telegramtv.ui.SettingsScreen
import com.telegramtv.ui.copiedText
import com.telegramtv.ui.copy
import org.junit.Assert.*
import org.junit.Test

/** Pastes a made-up key into the settings with the button, and with a long press on the field. */
class PasteTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation

    private fun nodes(): List<android.view.accessibility.AccessibilityNodeInfo> {
        val found = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null) return
            found += node
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        automation.windows.forEach { walk(it.root) }
        return found
    }

    private fun touch(node: android.view.accessibility.AccessibilityNodeInfo, millis: Long) {
        val box = android.graphics.Rect().also { node.getBoundsInScreen(it) }
        val x = box.exactCenterX()
        val y = box.exactCenterY()
        automation.executeShellCommand("input swipe $x $y $x $y $millis").let {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        Thread.sleep(1200)
    }

    private fun picture(name: String) = automation.takeScreenshot().compress(
        Bitmap.CompressFormat.PNG, 90, java.io.File(instrumentation.targetContext.cacheDir, name).outputStream(),
    )

    @Test fun pastesWithTheButtonAndWithALongPress() {
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        instrumentation.setInTouchMode(true) // like a phone, even after tests that use a remote
        val app = instrumentation.targetContext.applicationContext as App
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                copy(it, "made-up-key\n")
                it.setContent { CompositionLocalProvider(LocalContentColor provides Color.White) { SettingsScreen(app.settings) } }
            }
            Thread.sleep(2500)
            fun field() = nodes().first { it.isPassword }
            fun box(node: android.view.accessibility.AccessibilityNodeInfo) = android.graphics.Rect().also { node.getBoundsInScreen(it) }
            fun besideField(node: android.view.accessibility.AccessibilityNodeInfo) = box(node).centerY() in box(field()).run { top..bottom }
            touch(field(), 900)
            picture("paste-menu.png")
            val menu = nodes().filter { it.text?.toString() == "Paste" }
            assertTrue("only ${menu.size} Paste", menu.size >= 2) // the button and the menu
            touch(menu.first { !besideField(it) }, 50)
            assertEquals("made-up-key".length, field().text.length)
            scenario.onActivity { copy(it, "other-key") }
            touch(nodes().first { it.text?.toString() == "Paste" && besideField(it) }, 50)
            picture("pasted.png")
            assertEquals("other-key".length, field().text.length)
            scenario.onActivity { assertEquals("other-key", copiedText(it)) }
        }
    }
}
