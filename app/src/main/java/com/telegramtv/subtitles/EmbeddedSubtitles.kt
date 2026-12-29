package com.telegramtv.subtitles

import android.media.MediaDataSource
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.CueDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** A subtitle track stored as text in the movie file. [index] counts the file's subtitle tracks. */
data class OwnSubtitles(val index: Int, val language: String?, val name: String, val selected: Boolean)

/** For the report: every subtitle track with its kind, also those that can't be used. */
@OptIn(UnstableApi::class)
fun describeSubtitles(tracks: Tracks): String = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    .joinToString { group -> group.getTrackFormat(0).let { "${it.language ?: "?"} ${it.codecs ?: it.sampleMimeType}" } }.ifEmpty { "none" }

/** Leaves out tracks that hold pictures instead of text. */
@OptIn(UnstableApi::class)
fun ownSubtitles(tracks: Tracks): List<OwnSubtitles> = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.mapIndexedNotNull { i, group ->
    val format = group.getTrackFormat(0)
    val kind = format.codecs ?: format.sampleMimeType
    if (format.sampleMimeType != MimeTypes.APPLICATION_MEDIA3_CUES || kind in pictures) return@mapIndexedNotNull null
    val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
        ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }?.ifEmpty { null }
    OwnSubtitles(i, language, listOfNotNull(language, format.label?.takeIf { it != language }).joinToString(", ").ifEmpty { "track ${i + 1}" }, group.isSelected)
}

@OptIn(UnstableApi::class)
private val pictures = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)

/** Takes the text of one subtitle track out of a movie file, without decoding the picture. */
@OptIn(UnstableApi::class)
class EmbeddedSubtitles(private val video: MediaDataSource, private val track: Int) {
    private var position = 0L
    private val buffer = ByteArray(256 * 1024)
    private var bufferStart = 0L
    private var bufferSize = 0

    /** The movie is mostly read in tiny steps, which would be slow one by one. */
    private val reader = DataReader { target, offset, length ->
        if (length == 0) return@DataReader 0
        if (position !in bufferStart until bufferStart + bufferSize) {
            bufferStart = position
            bufferSize = video.readAt(position, buffer, 0, buffer.size)
            if (bufferSize <= 0) {
                bufferSize = 0
                return@DataReader C.RESULT_END_OF_INPUT
            }
        }
        val from = (position - bufferStart).toInt()
        val count = minOf(length, bufferSize - from)
        buffer.copyInto(target, offset, from, from + count)
        position += count
        count
    }

    private fun input(at: Long): DefaultExtractorInput {
        position = at
        return DefaultExtractorInput(reader, at, video.size)
    }

    /** Reports subtitles from [fromMs] to [untilMs]. [onProgress] gets the position reached in the movie. */
    suspend fun scan(fromMs: Long, untilMs: Long, onProgress: suspend (Long) -> Unit, onFound: suspend (Cue) -> Unit) = withContext(Dispatchers.IO) {
        val extractor = DefaultExtractorsFactory().createExtractors().firstOrNull {
            try {
                it.sniff(input(0))
            } catch (e: EOFException) {
                false
            }
        } ?: throw IOException("The subtitles in this type of file can't be read.")
        try {
            val output = Output()
            extractor.init(output)
            var input = input(0)
            var sought = fromMs <= 0
            val next = PositionHolder()
            while (true) {
                coroutineContext.ensureActive()
                val result = extractor.read(input, next)
                if (result == Extractor.RESULT_END_OF_INPUT) break
                if (result == Extractor.RESULT_SEEK) input = input(next.position)
                val map = output.seekMap
                if (!sought && output.ready && map != null) {
                    sought = true
                    if (map.isSeekable) {
                        val point = map.getSeekPoints(fromMs * 1000).first
                        extractor.seek(point.position, point.timeUs)
                        input = input(point.position)
                        output.found.clear()
                        output.reachedMs = point.timeUs / 1000
                        continue
                    }
                }
                while (output.found.isNotEmpty()) output.found.removeFirst().let { if (it.endMs > fromMs && it.startMs < untilMs) onFound(it) }
                // A file may hold a subtitle a little after its picture.
                if (output.reachedMs - 5_000 >= untilMs) break
                if (sought) onProgress(maxOf(output.reachedMs, fromMs))
            }
            while (output.found.isNotEmpty()) output.found.removeFirst().let { if (it.endMs > fromMs && it.startMs < untilMs) onFound(it) }
            if (output.texts <= track) throw IOException("This subtitle track wasn't found in the movie file.")
        } finally {
            extractor.release()
        }
    }

    private inner class Output : ExtractorOutput {
        private val outputs = HashMap<Int, TrackOutput>()
        val found = ArrayDeque<Cue>()
        var texts = 0
        var ready = false
        var seekMap: SeekMap? = null
        var reachedMs = 0L

        override fun track(id: Int, type: Int) = outputs.getOrPut(id) {
            if (type == C.TRACK_TYPE_TEXT && texts++ == track) TextTrack(this) else OtherTrack(this)
        }

        override fun endTracks() {
            ready = true
        }

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private open class OtherTrack(protected val output: Output) : TrackOutput {
        private val scratch = ByteArray(64 * 1024)
        override fun format(format: Format) = Unit

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, part: Int): Int {
            val count = input.read(scratch, 0, minOf(length, scratch.size))
            if (count == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw EOFException()
            if (count > 0) keep(scratch, 0, count)
            return count
        }

        override fun sampleData(data: ParsableByteArray, length: Int, part: Int) {
            keep(data.data, data.position, length)
            data.skipBytes(length)
        }

        open fun keep(data: ByteArray, offset: Int, length: Int) = Unit

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, crypto: TrackOutput.CryptoData?) {
            output.reachedMs = maxOf(output.reachedMs, timeUs / 1000)
        }
    }

    private class TextTrack(output: Output) : OtherTrack(output) {
        private val decoder = CueDecoder()
        private var data = ByteArray(0)
        private var readable = false

        override fun format(format: Format) {
            readable = format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES
        }

        override fun keep(data: ByteArray, offset: Int, length: Int) {
            this.data += data.copyOfRange(offset, offset + length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, crypto: TrackOutput.CryptoData?) {
            val end = data.size - offset
            if (readable) {
                val cues = decoder.decode(timeUs, data, end - size, size)
                val text = cues.cues.mapNotNull { it.text?.toString()?.trim()?.ifEmpty { null } }.distinct().joinToString("\n")
                val endMs = if (cues.durationUs == C.TIME_UNSET) timeUs / 1000 + 4_000 else (timeUs + cues.durationUs) / 1000
                if (text.isNotEmpty()) output.found += Cue(timeUs / 1000, endMs, text)
            }
            data = data.copyOfRange(end, data.size)
        }
    }
}

/** Adds a subtitle in its place. Its time is exact, so one that starts at the same time is the same one. */
internal fun addExact(lines: MutableList<Cue>, cue: Cue) {
    val at = lines.indexOfLast { it.startMs <= cue.startMs } + 1
    val last = lines.getOrNull(at - 1)
    if (last?.startMs != cue.startMs) lines.add(at, cue)
    else if (cue.text !in last.text) lines[at - 1] = last.copy(endMs = maxOf(last.endMs, cue.endMs), text = "${last.text}\n${cue.text}")
}
