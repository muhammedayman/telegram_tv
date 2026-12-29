package com.telegramtv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.*
import java.io.File
import java.io.RandomAccessFile

fun drawScene(canvas: Canvas, ms: Long) {
    val scene = Paint()
    canvas.drawColor(Color.rgb(40, 60, 70))
    for (i in 0 until 12) {
        scene.color = Color.rgb(60 + i * 14, 80, 110)
        val x = ((i * 130 + ms / 3) % 1400).toFloat() - 60
        canvas.drawRect(x, 60f + i * 45, x + 90, 160f + i * 45, scene)
    }
}

/**
 * Makes a 1280x720 video. Frames get their time from the clock, so this takes as long as the video
 * lasts. [draw] returns a label for each frame, and the result has the times when they appeared.
 */
fun recordVideo(target: File, type: String, lengthMs: Long, draw: (Canvas, Long) -> String?): List<Pair<Long, String?>> {
    val drawn = mutableListOf<Pair<Long, String?>>()
    val format = MediaFormat.createVideoFormat(type, 1280, 720).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, 20)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
    }
    val encoder = MediaCodec.createEncoderByType(type)
    encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    val surface = encoder.createInputSurface()
    encoder.start()
    val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val info = MediaCodec.BufferInfo()
    var track = -1
    var firstUs = -1L
    fun drain(end: Boolean) {
        while (true) {
            val index = encoder.dequeueOutputBuffer(info, if (end) 100_000 else 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
            } else if (index >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    if (firstUs < 0) firstUs = info.presentationTimeUs
                    info.presentationTimeUs -= firstUs
                    muxer.writeSampleData(track, encoder.getOutputBuffer(index)!!, info)
                }
                encoder.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } else if (!end) return
        }
    }
    val begin = System.nanoTime()
    while (true) {
        val ms = (System.nanoTime() - begin) / 1_000_000
        if (ms > lengthMs) break
        val canvas = surface.lockHardwareCanvas()
        val label = draw(canvas, ms)
        surface.unlockCanvasAndPost(canvas)
        drawn += System.nanoTime() / 1000 to label
        drain(false)
        Thread.sleep(40)
    }
    encoder.signalEndOfInputStream()
    drain(true)
    encoder.release()
    surface.release()
    muxer.stop()
    muxer.release()
    return drawn.map { (it.first - firstUs) / 1000 to it.second }
}

class FileSource(file: File) : MediaDataSource() {
    private val input = RandomAccessFile(file, "r")
    override fun getSize() = input.length()
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        input.seek(position)
        return input.read(buffer, offset, size)
    }
    override fun close() = input.close()
}

/** Puts the H.264 video of [mp4] into an .mkv file together with subtitle tracks, as many shared movies have. */
fun makeMkv(mp4: File, target: File, subtitles: List<Pair<String, List<com.telegramtv.subtitles.Cue>>>) {
    fun number(value: Long, size: Int) = ByteArray(size) { (value shr (8 * (size - 1 - it))).toByte() }
    fun element(id: Long, vararg parts: ByteArray): ByteArray {
        val idSize = (1..4).first { id < 1L shl (8 * it) }
        val length = parts.sumOf { it.size }
        return parts.fold(number(id, idSize) + number(length.toLong() or (1L shl 56), 8)) { all, part -> all + part }
    }
    fun int(id: Long, value: Long) = element(id, number(value, 8))
    fun text(id: Long, value: String) = element(id, value.toByteArray())
    fun block(track: Int, offset: Long, flags: Int, data: ByteArray) = byteArrayOf((0x80 or track).toByte()) + number(offset, 2) + flags.toByte() + data

    val extractor = MediaExtractor().apply { setDataSource(mp4.path); selectTrack(0) }
    val format = extractor.getTrackFormat(0)
    fun setup(name: String) = format.getByteBuffer(name)!!.let { data -> ByteArray(data.remaining()).also { data.duplicate().get(it) } }.drop(4).toByteArray()
    val sps = setup("csd-0")
    val pps = setup("csd-1")
    val avc = byteArrayOf(1, sps[1], sps[2], sps[3], -1, 0xE1.toByte()) + number(sps.size.toLong(), 2) + sps + 1 + number(pps.size.toLong(), 2) + pps

    // Clusters begin at key frames, and get the subtitles that begin in them.
    val clusters = mutableListOf<Pair<Long, MutableList<ByteArray>>>()
    val sample = java.nio.ByteBuffer.allocate(2_000_000)
    while (true) {
        val size = extractor.readSampleData(sample, 0)
        if (size < 0) break
        val data = ByteArray(size).also { sample.position(0); sample.get(it); sample.clear() }
        // Length instead of a start code before each part of the frame.
        val starts = (0..size - 4).filter { data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 0.toByte() && data[it + 3] == 1.toByte() }
        starts.forEachIndexed { i, start -> number(((starts.getOrNull(i + 1) ?: size) - start - 4).toLong(), 4).copyInto(data, start) }
        val ms = extractor.sampleTime / 1000
        val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
        if (key || clusters.isEmpty()) clusters += ms to mutableListOf()
        clusters.last().let { (from, blocks) -> blocks += element(0xA3, block(1, ms - from, if (key) 0x80 else 0, data)) }
        extractor.advance()
    }
    extractor.release()
    subtitles.forEachIndexed { i, (_, cues) ->
        for (cue in cues) clusters.last { it.first <= cue.startMs }.let { (from, blocks) ->
            blocks += element(0xA0, element(0xA1, block(i + 2, cue.startMs - from, 0, cue.text.toByteArray())), int(0x9B, cue.endMs - cue.startMs))
        }
    }
    val written = clusters.map { (from, blocks) -> element(0x1F43B675, int(0xE7, from), *blocks.toTypedArray()) }
    val info = element(0x1549A966, int(0x2AD7B1, 1_000_000), element(0x4489, number((format.getLong(MediaFormat.KEY_DURATION) / 1000.0).toRawBits(), 8)))
    val video = element(
        0xAE, int(0xD7, 1), int(0x73C5, 1), int(0x83, 1), text(0x86, "V_MPEG4/ISO/AVC"), element(0x63A2, avc),
        element(0xE0, int(0xB0, 1280), int(0xBA, 720)),
    )
    val texts = subtitles.mapIndexed { i, (language, _) ->
        element(0xAE, int(0xD7, i + 2L), int(0x73C5, i + 2L), int(0x83, 0x11), text(0x86, "S_TEXT/UTF8"), text(0x22B59C, language))
    }
    val tracks = element(0x1654AE6B, video, *texts.toTypedArray())
    fun index(first: Long): ByteArray {
        var at = first
        return element(0x1C53BB6B, *clusters.mapIndexed { i, (from, _) ->
            element(0xBB, int(0xB3, from), element(0xB7, int(0xF7, 1), int(0xF1, at))).also { at += written[i].size }
        }.toTypedArray())
    }
    val start = info.size + tracks.size.toLong()
    val header = element(0x1A45DFA3, int(0x4287, 4), int(0x4285, 2), text(0x4282, "matroska"))
    target.writeBytes(header + element(0x18538067, info, tracks, index(start + index(0).size), *written.toTypedArray()))
}
