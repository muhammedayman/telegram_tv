package com.telegramtv.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/**
 * Plays a Telegram file while TDLib is still downloading it. Opening at a new position (a seek)
 * moves the download there, and reads wait until the bytes at that position have arrived.
 */
@UnstableApi
class TelegramDataSource(private val telegram: Telegram) : BaseDataSource(true) {
    private val lock = Object()
    private var changes = 0
    private var fileId = 0
    private var uri: Uri? = null
    private var file: RandomAccessFile? = null
    private var position = 0L
    private var remaining = 0L
    private var available = 0L
    private var opened = false

    private val listener: (TdApi.File) -> Unit = { updated ->
        if (updated.id == fileId) synchronized(lock) {
            changes++
            lock.notifyAll()
        }
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        fileId = requireNotNull(dataSpec.uri.lastPathSegment).toInt()
        transferInitializing(dataSpec)
        position = dataSpec.position
        available = 0
        val info = td(TdApi.GetFile(fileId))
        val size = if (info.size > 0) info.size else info.expectedSize
        if (position > size) throw DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else minOf(dataSpec.length, size - position)
        telegram.fileListeners.add(listener)
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (available == 0L) awaitData()
        val source = file ?: openLocalFile()
        val count = source.read(buffer, offset, minOf(length.toLong(), available, remaining).toInt())
        if (count <= 0) throw IOException("Downloaded data is missing from storage")
        position += count
        remaining -= count
        available -= count
        bytesTransferred(count)
        return count
    }

    private fun awaitData() {
        val deadline = System.nanoTime() + TIMEOUT_NS
        available = td(TdApi.GetFileDownloadedPrefixSize(fileId, position)).size
        if (available > 0) return
        // Move the download here, unless it's already about to arrive.
        val local = td(TdApi.GetFile(fileId)).local
        val reached = local.downloadOffset + local.downloadedPrefixSize
        if (!local.isDownloadingActive || position !in local.downloadOffset..reached + NEAR_BYTES) requestDownload()
        while (true) {
            val seen = synchronized(lock) { changes }
            available = td(TdApi.GetFileDownloadedPrefixSize(fileId, position)).size
            if (available > 0) return
            if (System.nanoTime() > deadline) throw IOException("Telegram stopped sending data. Check the connection.")
            try {
                synchronized(lock) { if (changes == seen) lock.wait(RETRY_MS) }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
            // Another reader may have moved the download, or it may have stopped on an error.
            if (!td(TdApi.GetFile(fileId)).local.isDownloadingActive) requestDownload()
        }
    }

    private fun requestDownload() {
        td(TdApi.DownloadFile(fileId, 32, position, 0, false))
    }

    /** The open handle stays valid when TDLib renames the finished file. */
    private fun openLocalFile(): RandomAccessFile {
        val path = td(TdApi.GetFile(fileId)).local.path
        if (path.isEmpty()) throw IOException("Telegram has not created the file yet")
        return RandomAccessFile(path, "r").also { it.seek(position); file = it }
    }

    private fun <T : TdApi.Object> td(query: TdApi.Function<T>): T = try {
        runBlocking { telegram.send(query) }
    } catch (e: TdException) {
        throw IOException("Telegram: ${e.message}", e)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException()
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        telegram.fileListeners.remove(listener)
        uri = null
        try {
            file?.close()
        } finally {
            file = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory(private val telegram: Telegram) : DataSource.Factory {
        override fun createDataSource(): DataSource = TelegramDataSource(telegram)
    }

    companion object {
        private const val NEAR_BYTES = 4L * 1024 * 1024
        private const val RETRY_MS = 1_000L
        private const val TIMEOUT_NS = 45_000_000_000L
        fun uriFor(fileId: Int): Uri = Uri.parse("tgfile://media/$fileId")
    }
}
