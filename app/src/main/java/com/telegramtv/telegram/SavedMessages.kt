package com.telegramtv.telegram

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.IOException

/** Saved Messages is the user's private chat with themselves. It stands in for a file picker on a TV. */
private suspend fun Telegram.savedMessages(): Long = send(TdApi.CreatePrivateChat(send(TdApi.GetMe()).id, false)).id

suspend fun Telegram.sendTextToSavedMessages(text: String) = sendText(savedMessages(), text)

suspend fun Telegram.sendToSavedMessages(file: File, caption: String) {
    val document = TdApi.InputDocument(TdApi.InputFileLocal(file.path), null, true)
    val content = TdApi.InputMessageDocument(document, TdApi.FormattedText(caption, emptyArray()))
    send(TdApi.SendMessage(savedMessages(), null, null, null, null, content))
}

suspend fun Telegram.savedSubtitleFiles(): List<MediaEntry> =
    searchMedia(savedMessages(), MediaTab.Files, "", Cursor.START).entries
        .filter { it.title.endsWith(".srt", true) || it.title.endsWith(".txt", true) }.take(12)

suspend fun Telegram.downloadBytes(entry: MediaEntry, limit: Int): ByteArray {
    if (entry.size > limit) throw IOException("It's too large to be a subtitle file.")
    val file = send(TdApi.DownloadFile(entry.fileId, 32, 0, 0, true))
    return withContext(Dispatchers.IO) { File(file.local.path).readBytes() }
}
