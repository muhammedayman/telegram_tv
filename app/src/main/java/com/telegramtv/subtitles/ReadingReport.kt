package com.telegramtv.subtitles

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import com.telegramtv.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records what subtitle reading is doing, for devices that can't be connected to a computer. It's kept
 * in a file, so it survives if the app closes. It holds no names of movies or chats, and no keys.
 */
class ReadingReport(private val context: Context) {
    private val file = File(context.filesDir, "reading-report.txt")
    private val facts = LinkedHashMap<String, String>()
    private val events = ArrayDeque<String>()
    private var publishedAt = 0L
    private var savedAt = 0L

    private val _step = MutableStateFlow("")
    /** What is happening now, in a few short lines. */
    val step: StateFlow<String> = _step
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text
    private var doing = ""
    /** The subtitle tracks in the file that is playing. */
    var tracks = ""
        set(value) {
            field = value
            publish(true)
        }
    private var waiting: String? = null

    init {
        val before = try {
            file.readText()
        } catch (e: IOException) {
            ""
        }
        if (RUNNING in before) {
            event("The app closed while it was reading. ${whyClosed()}")
            before.lines().filter { it.startsWith("Now:") || it.startsWith("Decoder:") || it.startsWith("Error:") }.forEach { event("Before that: $it") }
        }
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (RUNNING in facts.values) failed(error)
            usual?.uncaughtException(thread, error)
        }
        publish(true)
    }

    fun begin() = synchronized(this) {
        facts.clear()
        waiting = null
        fact("State", RUNNING)
    }

    fun end(problem: String?) {
        waiting = null
        fact("State", if (problem == null) "finished or stopped" else "stopped by a problem")
        if (problem != null) fact("Problem", problem)
        publish(true)
    }

    fun doing(what: String) {
        doing = what
        waiting = null
        event(what)
    }

    /** Something that holds the current step up, or null once it goes on. */
    fun waiting(what: String?) {
        if (waiting == what) return
        waiting = what
        publish(true)
    }

    fun fact(name: String, value: Any?) {
        synchronized(this) { facts[name] = value.toString() }
        publish(false)
    }

    fun event(what: String) {
        synchronized(this) {
            events += "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())} $what"
            while (events.size > 25) events.removeFirst()
        }
        publish(true)
    }

    fun failed(error: Throwable) {
        val causes = generateSequence(error) { it.cause }.take(3).joinToString(" / ") { "${it.javaClass.simpleName}: ${it.message}" }
        val place = error.stackTrace.take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        fact("Error", causes)
        fact("Place", place)
        event("Failed: $causes")
    }

    private fun publish(now: Boolean) {
        val time = System.currentTimeMillis()
        val written = synchronized(this) {
            if (!now && time - publishedAt < 500) return
            publishedAt = time
            _step.value = listOfNotNull(
                doing.ifEmpty { null }, waiting, facts["Reached"]?.let { "Reached $it" },
                facts["Text pictures"]?.let { "Text pictures: $it" }, facts["Last text"]?.let { "Last text: $it" },
                facts["Translated"]?.let { "Translated: $it" },
            ).joinToString("\n")
            _text.value = (device() + listOfNotNull("Now: $doing", waiting, tracks.ifEmpty { null }?.let { "Subtitles in the file: $it" }) + facts.map { "${it.key}: ${it.value}" } + "" + events.reversed()).joinToString("\n")
            if (!now && time - savedAt < 5_000) return
            savedAt = time
            _text.value
        }
        try {
            file.writeText(written)
        } catch (e: IOException) {
            // A full disk must not stop reading, and the report is still on screen.
        }
    }

    private fun device(): List<String> {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return listOf(
            "Chat TV ${BuildConfig.VERSION_NAME} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            "${Build.SUPPORTED_ABIS.first()}, ${if ((Build.VERSION.SDK_INT < 23 || Process.is64Bit())) 64 else 32}-bit, " +
                "memory ${memory.availMem shr 20} of ${memory.totalMem shr 20} MB free, storage ${context.filesDir.usableSpace shr 20} MB free",
        )
    }

    /** Android knows why the last run ended, including crashes inside a decoder. */
    private fun whyClosed(): String {
        if (Build.VERSION.SDK_INT < 30) return ""
        val last = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return ""
        val reason = when (last.reason) {
            ApplicationExitInfo.REASON_CRASH -> "crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash in native code"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "too little memory"
            ApplicationExitInfo.REASON_ANR -> "not responding"
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "closed by the user"
            else -> "reason ${last.reason}"
        }
        return "Reason: $reason. ${last.description.orEmpty()}"
    }

    private companion object { const val RUNNING = "reading now" }
}
