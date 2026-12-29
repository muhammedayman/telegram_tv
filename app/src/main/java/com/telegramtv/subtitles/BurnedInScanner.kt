package com.telegramtv.subtitles

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.telegramtv.player.Bars
import com.telegramtv.player.findBars
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

class SubtitlePicture(val startMs: Long, val endMs: Long, val strip: Strip)

fun Strip.jpeg(): ByteArray {
    val colors = IntArray(pixels.size) { (pixels[it].toInt() and 0xFF) * 0x010101 or (0xFF shl 24) }
    val bitmap = Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888)
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
}

/** Decodes a video faster than real time, and reports a picture of each subtitle burned into it. */
class BurnedInScanner(
    video: MediaDataSource, private val pictureWidth: Int, private val softwareOnly: Boolean = false,
    private val firstDecoder: String? = null, private val report: ReadingReport? = null,
    /** Gets each frame instead of the search for text. Returns false when it has seen enough. */
    private val onFrame: ((FrameReader) -> Boolean)? = null,
) {
    /** An extractor closes its source when it's released, but another decoder may still need it. The caller closes [video]. */
    private val source = object : MediaDataSource() {
        override fun getSize() = video.size
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) = video.readAt(position, buffer, offset, size)
        override fun close() = Unit
    }

    /** The decoder can't be used for this. Another one may work. */
    private class DecoderException(message: String, cause: Exception? = null) : IOException(message, cause)
    /** [name] is null for the device's own choice. */
    private class Decoder(val name: String?, val fast: Boolean)

    /** Stops at [untilMs]. [onProgress] gets the position reached. Both callbacks run in order on a background thread. */
    suspend fun scan(
        fromMs: Long, onProgress: suspend (Long) -> Unit, onFound: suspend (SubtitlePicture) -> Unit,
        untilMs: Long = Long.MAX_VALUE,
    ) {
        // Graphics calls have to stay on one thread.
        val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        worker.use {
            withContext(it) {
                var from = fromMs
                val decoders = decoders()
                for ((i, decoder) in decoders.withIndex()) {
                    val last = i == decoders.lastIndex
                    val problem = try {
                        scanHere(from, untilMs, decoder, last, { ms, readable ->
                            if (readable) from = ms
                            onProgress(ms)
                        }, onFound)
                        return@withContext
                    } catch (e: DecoderException) {
                        e
                    } catch (e: MediaCodec.CodecException) { // also when the player needs the decoder more
                        e
                    }
                    if (last) throw problem
                    report?.failed(problem)
                    Log.w("BurnedInScanner", "Decoder ${decoder.name ?: "default"} failed at $from ms: ${problem.message}")
                }
            }
        }
    }

    /** TVs often have hardware for only one video, or hardware that can only show it, so Android's own decoders follow. */
    private fun decoders(): List<Decoder> {
        report?.doing("Step 3 of 5: opening the movie file")
        val type = MediaExtractor().run {
            try {
                setDataSource(source)
                val format = (0 until trackCount).map { getTrackFormat(it) }
                    .firstOrNull { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
                report?.fact("Video", format)
                format?.getString(MediaFormat.KEY_MIME)
            } finally {
                release()
            }
        }
        val software = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            !info.isEncoder && (info.name.startsWith("c2.android.") || info.name.startsWith("OMX.google.")) &&
                info.supportedTypes.any { it.equals(type, ignoreCase = true) }
        }.map { Decoder(it.name, false) }
        val usual = listOf(Decoder(null, true), Decoder(null, false))
        return listOfNotNull(firstDecoder?.let { Decoder(it, false) }) + if (softwareOnly && software.isNotEmpty()) software else usual + software
    }

    private suspend fun scanHere(
        fromMs: Long, untilMs: Long, chosen: Decoder, last: Boolean, onProgress: suspend (Long, Boolean) -> Unit, onFound: suspend (SubtitlePicture) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var reader: FrameReader? = null
        try {
            extractor.setDataSource(source)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: throw IOException("No video was found in this file")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (fromMs > 0) extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            report?.doing("Step 4 of 5: starting the video decoder ${chosen.name ?: "of this device"}")
            val frames = FrameReader()
            reader = frames
            // Not a live player: go as fast as possible, but give way to one.
            format.setInteger(MediaFormat.KEY_PRIORITY, 1)
            if (chosen.fast) format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            val decoder = try {
                val made = chosen.name?.let { MediaCodec.createByCodecName(it) }
                    ?: MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                codec = made
                made.configure(format, frames.surface, null, 0)
                made.start()
                report?.fact("Decoder", made.name)
                report?.doing("Step 5 of 5: looking for text")
                made
            } catch (e: IOException) {
                throw DecoderException("This device can't decode this video for reading", e)
            } catch (e: IllegalArgumentException) {
                throw DecoderException("This device can't decode this video for reading", e)
            }

            val turned = format.containsKey(MediaFormat.KEY_ROTATION) && format.getInteger(MediaFormat.KEY_ROTATION) % 180 != 0
            val videoWidth = format.getInteger(if (turned) MediaFormat.KEY_HEIGHT else MediaFormat.KEY_WIDTH)
            val videoHeight = format.getInteger(if (turned) MediaFormat.KEY_WIDTH else MediaFormat.KEY_HEIGHT)
            fun strip(width: Int): Strip {
                val outWidth = minOf(width, videoWidth, FrameReader.MAX_WIDTH)
                val outHeight = (videoHeight * 3L * outWidth / (videoWidth * 10L)).toInt().coerceIn(5, FrameReader.MAX_HEIGHT)
                return frames.strip(outWidth, outHeight)
            }

            val detector = SubtitleDetector<Strip>()
            var looked = 0
            var pictures = 0
            var brightest = 0
            val began = System.currentTimeMillis()
            suspend fun report(found: SubtitleDetector.Found<Strip>?) {
                if (found != null) report?.fact("Text pictures", ++pictures)
                if (found != null) onFound(SubtitlePicture(found.startMs, found.endMs, found.picture))
            }
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            // Some hardware hands over only black frames when they aren't going to the screen.
            var readable = false
            var blank = 0
            var nextSampleMs = fromMs
            var reachedMs = fromMs
            var saidNothing = false
            while (true) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(5_000)
                    if (index >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                        inputDone = size < 0
                        if (inputDone) decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, 5_000)
                if (index < 0) continue
                val timeMs = info.presentationTimeUs / 1000
                if (timeMs >= untilMs) {
                    decoder.releaseOutputBuffer(index, false)
                    break
                }
                val wanted = info.size > 0 && timeMs >= nextSampleMs
                decoder.releaseOutputBuffer(index, wanted)
                if (wanted) {
                    nextSampleMs = timeMs + SAMPLE_MS
                    reachedMs = timeMs
                    if (!frames.next()) throw DecoderException("This device can't read frames from this video")
                    if (onFrame != null) {
                        if (onFrame.invoke(frames)) continue else return
                    }
                    val small = strip(480)
                    val bright = small.pixels.maxOf { it.toInt() and 0xFF }
                    brightest = maxOf(brightest, bright)
                    looked++
                    val seconds = maxOf(System.currentTimeMillis() - began, 1) / 1000.0
                    report?.fact("Reached", "%d:%02d:%02d".format(timeMs / 3_600_000, timeMs / 60_000 % 60, timeMs / 1000 % 60))
                    report?.fact("Frames", "$looked looked at, %.1f times playing speed, brightness now $bright, highest $brightest".format((timeMs - fromMs) / 1000.0 / seconds))
                    if (!readable) {
                        // The whole frame, because the part with subtitles can be a black bar.
                        val whole = frames.strip(64, 36, 1f).pixels
                        readable = whole.maxOf { it.toInt() and 0xFF } - whole.minOf { it.toInt() and 0xFF } > 3
                        if (!readable && ++blank > MAX_BLANK && !last) throw DecoderException("Only empty frames arrived")
                    }
                    report(detector.add(timeMs, small.strokes()) { strip(pictureWidth) })
                    if (pictures == 0 && !saidNothing && timeMs - fromMs > 180_000) {
                        saidNothing = true
                        report?.doing("Step 5 of 5: still looking. No text in the picture for 3 minutes of the movie, so it may have no burned-in subtitles")
                    }
                    onProgress(timeMs, readable)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            report(detector.finish())
            // Android reports some broken or missing data as the end of the video.
            val durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0
            if (durationMs > 600_000 && untilMs == Long.MAX_VALUE && reachedMs < durationMs * 9 / 10) {
                throw IOException("The movie file stopped at minute ${reachedMs / 60_000} of ${durationMs / 60_000}. Everything read so far is saved.")
            }
        } finally {
            codec?.release()
            reader?.close()
            extractor.release()
        }
    }

    private companion object {
        const val SAMPLE_MS = 320L
        const val MAX_BLANK = 100 // 32 seconds, longer than most openings stay black
    }
}

/** Measures black bars with Android's own decoder, for devices that don't let apps copy the screen. */
suspend fun findBarsByDecoding(video: MediaDataSource, atMs: Long): Bars? {
    var found: Bars? = null
    var good = 0
    var looked = 0
    BurnedInScanner(video, 160, softwareOnly = true, onFrame = { frames ->
        val grey = frames.strip(160, 180, 1f)
        val colors = IntArray(grey.pixels.size) { (grey.pixels[it].toInt() and 0xFF) * 0x010101 }
        findBars(colors, grey.width, grey.height)?.let { bars ->
            found = found?.and(bars) ?: bars
            good++
        }
        good < 4 && ++looked < 40
    }).scan(atMs, {}, {})
    return found
}
