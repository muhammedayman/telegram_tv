package com.telegramtv.telegram

import org.drinkless.tdlib.TdApi

enum class MediaTab(val label: String) { Videos("Videos"), Files("Files"), Music("Music") }

data class MediaEntry(
    val messageId: Long,
    val fileId: Int,
    /** Same for every copy of a file, so saved subtitles survive forwarding. */
    val uniqueId: String,
    val size: Long,
    val title: String,
    val durationSeconds: Int,
    val playable: Boolean,
    val isVideo: Boolean,
    val thumbnailFileId: Int?,
)

/** Where to continue in videos and in files. Null means that list has ended. */
data class Cursor(val media: Long?, val documents: Long?) {
    companion object { val START = Cursor(0, 0) }
}

data class MediaPage(val entries: List<MediaEntry>, val next: Cursor?)

private val videoExtensions = setOf("mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "avi", "flv", "3gp")
private val audioExtensions = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")

private fun extension(fileName: String) = fileName.substringAfterLast('.', "").lowercase()

fun isVideo(fileName: String, mimeType: String) =
    mimeType.startsWith("video/") || extension(fileName) in videoExtensions

fun isPlayable(fileName: String, mimeType: String) =
    isVideo(fileName, mimeType) || mimeType.startsWith("audio/") || extension(fileName) in audioExtensions

/** The Videos tab also includes videos sent as files, which is how most MKV movies are shared. */
suspend fun Telegram.searchMedia(chatId: Long, tab: MediaTab, query: String, cursor: Cursor): MediaPage {
    suspend fun search(filter: TdApi.SearchMessagesFilter, from: Long) =
        send(TdApi.SearchChatMessages(chatId, null, query, null, from, 0, 30, filter))

    val media = if (tab == MediaTab.Files) null else cursor.media?.let {
        search(if (tab == MediaTab.Videos) TdApi.SearchMessagesFilterVideo() else TdApi.SearchMessagesFilterAudio(), it)
    }
    val documents = if (tab == MediaTab.Music) null else cursor.documents?.let {
        search(TdApi.SearchMessagesFilterDocument(), it)
    }
    val entries = media?.messages.orEmpty().mapNotNull { it.toEntry() } +
        documents?.messages.orEmpty().mapNotNull { it.toEntry() }.filter { tab == MediaTab.Files || it.isVideo }
    val next = Cursor(
        media?.nextFromMessageId?.takeIf { it != 0L },
        documents?.nextFromMessageId?.takeIf { it != 0L },
    )
    return MediaPage(entries.sortedByDescending { it.messageId }, next.takeIf { it.media != null || it.documents != null })
}

internal fun TdApi.Message.toEntry(): MediaEntry? = when (val c = content) {
    is TdApi.MessageVideo -> entry(
        c.video.video, c.caption.text.lineSequence().first().ifBlank { c.video.fileName }.ifBlank { "Video" },
        c.video.duration, true, true, c.video.thumbnail,
    )
    is TdApi.MessageDocument -> entry(
        c.document.document, c.document.fileName.ifBlank { "File" }, 0,
        isPlayable(c.document.fileName, c.document.mimeType), isVideo(c.document.fileName, c.document.mimeType),
        c.document.thumbnail,
    )
    is TdApi.MessageAudio -> entry(
        c.audio.audio,
        listOf(c.audio.performer, c.audio.title).filter { it.isNotBlank() }.joinToString(" - ")
            .ifBlank { c.audio.fileName }.ifBlank { "Audio" },
        c.audio.duration, true, false, c.audio.albumCoverThumbnail,
    )
    else -> null
}

private fun TdApi.Message.entry(
    file: TdApi.File, title: String, duration: Int, playable: Boolean, isVideo: Boolean, thumbnail: TdApi.Thumbnail?,
) = MediaEntry(
    id, file.id, file.remote.uniqueId, if (file.size > 0) file.size else file.expectedSize,
    title, duration, playable, isVideo, thumbnail?.file?.id,
)
