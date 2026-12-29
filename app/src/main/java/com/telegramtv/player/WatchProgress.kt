package com.telegramtv.player

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf

/** Remembers how far each video was watched, for resuming and for the bars on video cards. */
class WatchProgress(context: Context) {
    private val prefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)
    private val saved = mutableStateMapOf<String, Pair<Long, Long>>()

    init {
        prefs.all.forEach { (id, value) ->
            val parts = (value as? String)?.split('/')?.mapNotNull { it.toLongOrNull() }
            if (parts?.size == 2) saved[id] = parts[0] to parts[1]
        }
    }

    fun fraction(videoId: String): Float =
        saved[videoId]?.let { (position, duration) -> (position.toFloat() / duration).coerceIn(0f, 1f) } ?: 0f

    fun resumeAt(videoId: String): Long = saved[videoId]?.let { (p, d) -> resumePosition(p, d) } ?: 0

    fun save(videoId: String, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0 || positionMs <= 0) return // nothing has played yet
        saved[videoId] = positionMs to durationMs
        prefs.edit().putString(videoId, "$positionMs/$durationMs").apply()
    }
}

/** Starts again when hardly begun or practically finished. */
fun resumePosition(positionMs: Long, durationMs: Long): Long =
    if (positionMs < 10_000 || positionMs > durationMs * 95 / 100) 0 else positionMs
