package com.telegramtv.subtitles

/** Lets someone without an API key translate in any AI chat and bring the result back. */
object Exchange {
    /** Free chats often cut long answers short, so text is copied in parts of this many subtitles. */
    const val PART = 120

    fun parts(cues: List<Cue>) = (cues.size + PART - 1) / PART

    fun prompt(language: String) =
        "Translate these film subtitles into $language. Keep every number and every timing line exactly as it is. " +
            "Translate only the text, and don't merge, skip or add entries. Reply with the complete result in the same " +
            ".srt format, inside one code block. If it doesn't fit in one reply, stop after a complete entry and wait " +
            "for me to say continue.\n\n"

    fun part(cues: List<Cue>, index: Int, language: String): String {
        val from = index * PART
        val text = Srt.format(cues.subList(from, minOf(from + PART, cues.size)), firstNumber = from + 1)
        return prompt(language) + text
    }

    sealed interface Result {
        /** One entry per original. Entries that weren't in the import keep [previous] or the original text. */
        data class Matched(val cues: List<Cue>, val changed: Int, val untranslated: Int) : Result
        /** A complete subtitle file with timings of its own. */
        data class Separate(val cues: List<Cue>) : Result
        data class Rejected(val reason: String) : Result
    }

    fun import(originals: List<Cue>, previous: List<Cue>, text: String): Result {
        val incoming = Srt.parse(text).filter { it.text.isNotBlank() }
        if (incoming.isEmpty()) return Result.Rejected("No subtitles were found in that text. It has to be in .srt format, with timings.")
        val byStart = incoming.associateBy { it.startMs }
        val matches = originals.count { it.startMs in byStart }
        val pick: (Int) -> String? = when {
            matches * 2 >= incoming.size -> { i -> byStart[originals[i].startMs]?.text }
            incoming.size == originals.size -> { i -> incoming[i].text } // the chat changed the timings
            originals.isEmpty() || incoming.size >= 50 -> return Result.Separate(incoming.sortedBy { it.startMs })
            else -> return Result.Rejected("Those timings don't match this movie. Ask the AI to keep every timing line unchanged.")
        }
        val before = previous.associate { it.startMs to it.text }
        var changed = 0
        val merged = originals.mapIndexed { i, original ->
            val translation = pick(i)
            if (translation != null) changed++
            original.copy(text = translation ?: before[original.startMs] ?: original.text)
        }
        return Result.Matched(merged, changed, merged.indices.count { merged[it].text == originals[it].text })
    }

    fun decode(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16)
        else -> String(bytes, Charsets.UTF_8)
    }
}

/** True for the same subtitle read twice with small differences. */
internal fun similar(a: String, b: String): Boolean {
    if (a == b) return true
    val longest = maxOf(a.length, b.length)
    if (longest < 6 || minOf(a.length, b.length) * 10 < longest * 7) return false
    var row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val next = IntArray(b.length + 1)
        next[0] = i
        for (j in 1..b.length) {
            next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        row = next
    }
    return row[b.length] * 5 <= longest
}
