package com.telegramtv.subtitles

/**
 * Finds stretches of video where the same bright, outlined text stays in place.
 *
 * Each sample is a bitmap of pixels that look like subtitle strokes. A moving background changes
 * between samples while a subtitle doesn't, so only strokes seen twice in a row count.
 */
class SubtitleDetector<T : Any>(private val minimumStrokes: Int = 60) {
    data class Found<T>(val startMs: Long, val endMs: Long, val picture: T)

    private var previous: LongArray? = null
    private var previousMs = 0L
    private var template: LongArray? = null
    private var startMs = 0L
    private var formedMs = 0L
    private var picture: T? = null

    /** Returns the subtitle that has just ended, if any. [capture] runs only when a new one starts. */
    fun add(timeMs: Long, strokes: LongArray, capture: () -> T): Found<T>? {
        val before = previous
        val beforeMs = previousMs
        previous = strokes
        previousMs = timeMs
        if (before == null) return null
        val steady = and(before, strokes)
        val steadyCount = count(steady)
        val current = template
        var ended: Found<T>? = null
        if (current != null) {
            val total = count(current)
            val kept = count(and(current, strokes))
            // Much more steady text than before means a second line or a new subtitle appeared.
            if (kept >= total * 0.6 && steadyCount <= total * 1.6) return null
            val grew = kept >= total * 0.6
            // One that grows right after it formed was background specks or a fade-in, not a subtitle of its own.
            if (!grew || formedMs != beforeMs) ended = Found(startMs, if (grew) beforeMs else timeMs, picture!!)
            template = null
            picture = null
            // What is steady now is only where the old and new text overlap, so wait for the next sample.
            if (!grew) return ended
        }
        if (steadyCount >= minimumStrokes) {
            template = steady
            startMs = beforeMs
            formedMs = timeMs
            picture = capture()
        }
        return ended
    }

    fun finish(): Found<T>? = template?.let { Found(startMs, previousMs, picture!!) }.also {
        template = null
        picture = null
    }

    private fun and(a: LongArray, b: LongArray) = LongArray(a.size) { a[it] and b[it] }
    private fun count(a: LongArray) = a.sumOf { java.lang.Long.bitCount(it) }
}

/** A greyscale picture of the part of the frame where subtitles are. */
class Strip(val width: Int, val height: Int, val pixels: ByteArray) {
    operator fun get(x: Int, y: Int) = pixels[y * width + x].toInt() and 0xFF

    /** Marks bright pixels that have something dark close by, as outlined or shadowed text does. */
    fun strokes(): LongArray {
        val bits = LongArray((width * height + 63) / 64)
        for (y in 2 until height - 2) for (x in 2 until width - 2) {
            if (this[x, y] < 180) continue
            val darkest = minOf(minOf(this[x - 2, y], this[x + 2, y]), minOf(this[x, y - 2], this[x, y + 2]))
            if (darkest < 90) (y * width + x).let { bits[it shr 6] = bits[it shr 6] or (1L shl (it and 63)) }
        }
        return bits
    }
}
