package com.telegramtv.subtitles

import java.io.File
import java.io.IOException

data class Cue(val startMs: Long, val endMs: Long, val text: String)

data class SavedSubtitles(val cues: List<Cue>, val complete: Boolean)

/**
 * Permanent subtitle storage, one folder per video.
 *
 * [source] says where the text came from (such as "track-2" or "burned-in"), and [language] is
 * [ORIGINAL] or a translation's language code. Incomplete work is kept separately so that it can
 * be resumed and is never mistaken for a finished result.
 */
class SubtitleStore(private val root: File) {

    fun load(videoId: String, source: String, language: String): SavedSubtitles? {
        val done = file(videoId, source, language, true)
        if (done.exists()) return SavedSubtitles(Srt.parse(done.readText()), true)
        val partial = file(videoId, source, language, false)
        if (partial.exists()) return SavedSubtitles(Srt.parse(partial.readText()), false)
        return null
    }

    @Synchronized
    fun save(videoId: String, source: String, language: String, cues: List<Cue>, complete: Boolean) {
        val target = file(videoId, source, language, complete)
        val folder = target.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Can't create $folder")
        val temp = File(folder, target.name + ".tmp")
        temp.writeText(Srt.format(cues))
        if (!temp.renameTo(target)) {
            // Windows, where the unit tests run, does not rename over an existing file.
            target.delete()
            if (!temp.renameTo(target)) throw IOException("Can't save $target")
        }
        if (complete) file(videoId, source, language, false).delete()
    }

    fun delete(videoId: String) {
        File(root, safe(videoId)).deleteRecursively()
    }

    /** Where the saved subtitles of a video came from. */
    fun sources(videoId: String): Set<String> =
        File(root, safe(videoId)).list().orEmpty().filter { it.endsWith(".srt") }.map { it.substringBefore('.') }.toSet()

    fun deleteSource(videoId: String, source: String) {
        File(root, safe(videoId)).listFiles().orEmpty().filter { it.name.substringBefore('.') == safe(source) }.forEach { it.delete() }
    }

    fun delete(videoId: String, source: String, language: String) {
        file(videoId, source, language, true).delete()
        file(videoId, source, language, false).delete()
    }

    private fun file(videoId: String, source: String, language: String, complete: Boolean) =
        File(File(root, safe(videoId)), "${safe(source)}.${safe(language)}${if (complete) "" else ".partial"}.srt")

    private fun safe(name: String): String {
        require(name.isNotEmpty() && name.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "Bad name: $name" }
        return name
    }

    companion object { const val ORIGINAL = "original" }
}

object Srt {
    private val timing = Regex("""(\d+):(\d{2}):(\d{2})[,.](\d{3})\s*(?:-->|->|→)\s*(\d+):(\d{2}):(\d{2})[,.](\d{3})""")

    fun format(cues: List<Cue>, firstNumber: Int = 1): String = buildString {
        cues.forEachIndexed { i, cue ->
            append(i + firstNumber).append('\n')
            append(time(cue.startMs)).append(" --> ").append(time(cue.endMs)).append('\n')
            // A blank line would end the cue early.
            cue.text.lines().filter { it.isNotBlank() }.forEach { append(it).append('\n') }
            append('\n')
        }
    }

    /** Accepts what AI chats return: missing blank lines or numbers, code fences, and remarks around the text. */
    fun parse(text: String): List<Cue> {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").split('\n')
        val starts = lines.indices.filter { timing.containsMatchIn(lines[it]) }
        return starts.mapIndexed { n, at ->
            val v = timing.find(lines[at])!!.groupValues.drop(1).map { it.toLong() }
            val until = starts.getOrNull(n + 1)
            var body = lines.subList(at + 1, until ?: lines.size)
            // The line before a timing is the next entry's number.
            if (until != null && body.lastOrNull()?.trim()?.toIntOrNull() != null) body = body.dropLast(1)
            val spoken = body.map { it.trim() }.dropWhile { it.isEmpty() }.takeWhile { it.isNotEmpty() && !it.startsWith("```") }
            Cue(millis(v, 0), millis(v, 4), spoken.joinToString("\n"))
        }
    }

    private fun millis(v: List<Long>, i: Int) = ((v[i] * 60 + v[i + 1]) * 60 + v[i + 2]) * 1000 + v[i + 3]

    private fun time(ms: Long) =
        "%02d:%02d:%02d,%03d".format(java.util.Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}
