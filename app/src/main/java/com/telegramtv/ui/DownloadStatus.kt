package com.telegramtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.player.DownloadMeter
import com.telegramtv.player.formatBytes
import com.telegramtv.player.secondsToStart
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.delay
import org.drinkless.tdlib.TdApi

/** Shows whether the video is really downloading, and how long until it can play. */
@Composable
fun DownloadStatus(telegram: Telegram, player: Player, entry: MediaEntry, controls: Boolean, modifier: Modifier) {
    val lines by produceState(listOf("Connecting"), entry) {
        val meter = DownloadMeter()
        var lastGrowthMs = System.currentTimeMillis()
        var last = -1L
        while (true) {
            val now = System.currentTimeMillis()
            try {
                val local = telegram.send(TdApi.GetFile(entry.fileId)).local
                val speed = meter.add(now, local.downloadedSize)
                if (local.downloadedSize != last || !local.isDownloadingActive) lastGrowthMs = now
                last = local.downloadedSize
                val quietSeconds = (now - lastGrowthMs) / 1000
                val percent = if (entry.size > 0) local.downloadedSize * 100 / entry.size else 0
                val loading = player.playbackState == Player.STATE_BUFFERING
                value = listOf(
                    "${formatBytes(local.downloadedSize)} of ${formatBytes(entry.size)} ($percent%)",
                    when {
                        local.isDownloadingCompleted -> "Fully downloaded"
                        !local.isDownloadingActive -> "Not downloading right now"
                        quietSeconds >= 5 -> "Stalled: no data for $quietSeconds s"
                        else -> "Downloading at ${formatBytes(speed)}/s"
                    },
                    if (!loading) "Buffered ${player.totalBufferedDuration / 1000} s ahead"
                    else secondsToStart(player.totalBufferedDuration, START_BUFFER_MS, entry.size, player.duration, speed)
                        ?.let { "Starts in about $it s" } ?: "Loading the start of the video",
                )
            } catch (e: TdException) {
                value = listOf("Telegram error: ${e.message}")
            }
            delay(1_000)
        }
    }
    if (controls || player.playbackState == Player.STATE_BUFFERING) Column(
        modifier.background(Color(0xB3000000), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White) } }
}

/** About what the player waits for before it starts. */
private const val START_BUFFER_MS = 2_000L
