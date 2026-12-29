package com.telegramtv.player

/** Works out the download speed from the amount downloaded at different times. */
class DownloadMeter {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** Returns bytes per second, averaged over the last few seconds. */
    fun add(timeMs: Long, downloaded: Long): Long {
        // The amount only falls if the file was removed from storage.
        if (samples.isNotEmpty() && downloaded < samples.last().second) samples.clear()
        samples.addLast(timeMs to downloaded)
        while (timeMs - samples.first().first > 5_000) samples.removeFirst()
        val (firstMs, firstBytes) = samples.first()
        return if (timeMs > firstMs) (downloaded - firstBytes) * 1000 / (timeMs - firstMs) else 0
    }
}

/** Seconds until playback can start, or null when there isn't enough to go on. */
fun secondsToStart(bufferedMs: Long, neededMs: Long, fileSize: Long, durationMs: Long, bytesPerSecond: Long): Long? {
    if (durationMs <= 0 || bytesPerSecond <= 0) return null
    val missingMs = (neededMs - bufferedMs).coerceAtLeast(0)
    return (missingMs.toDouble() / durationMs * fileSize / bytesPerSecond).toLong() + 1
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(java.util.Locale.ROOT, bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(java.util.Locale.ROOT, bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}
