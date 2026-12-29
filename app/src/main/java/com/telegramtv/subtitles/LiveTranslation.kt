package com.telegramtv.subtitles

import com.telegramtv.ai.AiException
import com.telegramtv.ai.Line

/**
 * Translates lines while others are still being read, starting with what the viewer needs next. Lines
 * are known by when they start. If the AI fails, the translation is tried again a little later.
 */
class LiveTranslation(
    already: List<Cue>, private val clock: () -> Long = System::currentTimeMillis,
    private val translate: suspend (List<String>) -> List<Line>,
) {
    private val done = already.associateTo(HashMap()) { it.startMs to it.text }
    /** Lines that failed once when they were sent alone. */
    private val refused = HashSet<Long>()
    private var retryAt = 0L
    private var size = BATCH
    /** How many attempts have failed since the last one that worked. */
    var failures = 0
        private set
    /** Why the last attempt failed, or null once one has worked again. */
    var problem: String? = null
        private set
    /** A model that the provider recommends instead of the chosen one. */
    var replacement: String? = null
        private set
    /** Trying again can't help, for example because the key is wrong. */
    var stopped = false
        private set

    fun missing(originals: List<Cue>) = originals.count { it.startMs !in done }

    fun translated(originals: List<Cue>): List<Cue> = originals.mapNotNull { cue -> done[cue.startMs]?.let { cue.copy(text = it) } }

    /** Translates up to one batch. Call often. Returns true when there is something new to save or show. */
    suspend fun update(originals: List<Cue>, watchingMs: Long, finished: Boolean = false): Boolean {
        if (stopped || clock() < retryAt) return false
        val batch = next(originals, watchingMs, finished)
        if (batch.isEmpty()) return false
        try {
            translate(batch.map { it.text }).forEachIndexed { i, line -> done[batch[i].startMs] = line.translation.ifBlank { batch[i].text } }
            problem = null
            failures = 0
            size = BATCH
            retryAt = clock() + PAUSE_MS
        } catch (e: AiException) {
            if (e.aboutText) {
                // Something in these lines is the problem, so find it, and leave only that untranslated.
                val skip = batch.size == 1 && !refused.add(batch[0].startMs)
                if (skip) done[batch[0].startMs] = batch[0].text
                size = maxOf(1, batch.size / 2)
                retryAt = clock() + PAUSE_MS
                return skip
            }
            problem = e.message
            failures++
            stopped = e.permanent
            replacement = e.replacement
            retryAt = clock() + 30_000L * minOf(failures, 4)
        }
        return true
    }

    private fun next(originals: List<Cue>, watchingMs: Long, finished: Boolean): List<Cue> {
        val waiting = originals.filter { it.startMs !in done }
        val ahead = waiting.filter { it.endMs >= watchingMs - 10_000 }
        val lines = ahead.ifEmpty { waiting }
        // Free plans allow few requests, so lines that aren't needed soon wait for a full batch.
        val soon = ahead.isNotEmpty() && ahead.first().startMs - watchingMs < 60_000
        return if (finished || soon || lines.size >= BATCH) lines.take(size) else emptyList()
    }

    companion object {
        const val BATCH = 20
        /** Keeps below the ten requests a minute of common free plans. */
        const val PAUSE_MS = 6_000L
    }
}
