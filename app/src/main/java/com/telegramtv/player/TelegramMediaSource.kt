package com.telegramtv.player

import android.media.MediaDataSource
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.RandomAccessFile

/** A movie to read subtitles from. */
abstract class MovieSource : MediaDataSource() {
    /** Android reports a failed read as the end of the video, so check this when a scan ends. */
    open val failure: IOException? = null
    /** Ends a read that is waiting for data. */
    open fun stop() = Unit
}

/**
 * Gives the subtitle scanner a Telegram file that is still downloading. TDLib downloads each file at
 * one position at a time, so this only starts a download when the player isn't using one.
 */
class TelegramMediaSource(
    private val telegram: Telegram, val fileId: Int, private val length: Long,
    private val onWaiting: (String?) -> Unit = {},
) : MovieSource() {
    private var file: RandomAccessFile? = null
    @Volatile private var closed = false

    @Volatile override var failure: IOException? = null
        private set

    override fun getSize() = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        if (size == 0) return 0
        try {
            val count = minOf(waitFor(position), size.toLong()).toInt()
            val source = file ?: RandomAccessFile(td(TdApi.GetFile(fileId)).local.path, "r").also { file = it }
            source.seek(position)
            return source.read(buffer, offset, count)
        } catch (e: IOException) {
            failure = e
            throw e
        }
    }

    private fun waitFor(position: Long): Long {
        var idle = 0
        var rounds = 0
        while (!closed) {
            val available = td(TdApi.GetFileDownloadedPrefixSize(fileId, position)).size
            if (available > 0) {
                if (rounds > 0) onWaiting(null)
                return available
            }
            if (++rounds >= 5) onWaiting("Waiting for the movie to download at ${position shr 20} of ${length shr 20} MB, for ${rounds * 4 / 10} s")
            if (td(TdApi.GetFile(fileId)).local.isDownloadingActive) idle = 0
            else {
                if (idle++ > 100) throw IOException("Telegram stopped sending the video")
                if (idle % 10 == 1) td(TdApi.DownloadFile(fileId, 16, position, 0, false))
            }
            Thread.sleep(400)
        }
        throw IOException("Stopped")
    }

    private fun <T : TdApi.Object> td(query: TdApi.Function<T>): T = try {
        runBlocking { telegram.send(query) }
    } catch (e: TdException) {
        throw IOException("Telegram: ${e.message}", e)
    }

    override fun stop() {
        closed = true
    }

    override fun close() {
        closed = true
        file?.close()
    }
}
