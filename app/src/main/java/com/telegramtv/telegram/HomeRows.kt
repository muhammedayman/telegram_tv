package com.telegramtv.telegram

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class HomeRow(val chat: ChatRow, val videos: List<MediaEntry>)

/** Finds the chats that contain videos, a few at a time so Telegram doesn't rate-limit the account. */
class HomeRows(private val telegram: Telegram) {
    private val videos = mutableStateMapOf<Long, List<MediaEntry>>()
    var problem by mutableStateOf<String?>(null)
        private set

    fun rows(chats: List<ChatRow>): List<HomeRow> =
        chats.mapNotNull { chat -> videos[chat.id]?.takeIf { it.isNotEmpty() }?.let { HomeRow(chat, it) } }

    fun isComplete(chats: List<ChatRow>) = chats.all { it.id in videos }

    /** Checks chats in order until [wanted] rows are available or none are left. */
    suspend fun load(chats: List<ChatRow>, wanted: Int) {
        problem = null
        for (batch in chats.filter { it.id !in videos }.chunked(3)) {
            if (rows(chats).size >= wanted) return
            val found = coroutineScope {
                batch.map { chat -> async { chat.id to search(chat.id) } }.awaitAll()
            }
            found.forEach { (id, entries) -> if (entries != null) videos[id] = entries }
            if (problem != null) return
        }
    }

    /** Keeps rows up to date until it's cancelled. */
    suspend fun watch() {
        val waiting = LinkedHashSet<Long>()
        val changed = Channel<Unit>(Channel.CONFLATED)
        val listener: (Long) -> Unit = {
            synchronized(waiting) { waiting += it }
            changed.trySend(Unit)
        }
        telegram.videoListeners += listener
        try {
            for (change in changed) {
                delay(1_500) // several videos often arrive together
                val chats = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
                // Chats that weren't looked at yet are found by load().
                for (chatId in chats) if (chatId in videos) refresh(chatId)
            }
        } finally {
            telegram.videoListeners -= listener
        }
    }

    /** Looks again at the first [chats] that were already checked. */
    suspend fun refreshAll(chats: List<ChatRow>) {
        problem = null
        for (batch in chats.filter { it.id in videos }.take(MAX_REFRESH).chunked(3)) {
            coroutineScope { batch.map { async { refresh(it.id) } }.awaitAll() }
            if (problem != null) return
        }
    }

    /** Picks up videos that arrived while the chat was open. */
    suspend fun refresh(chatId: Long) {
        search(chatId)?.let { videos[chatId] = it }
    }

    private suspend fun search(chatId: Long): List<MediaEntry>? = try {
        telegram.searchMedia(chatId, MediaTab.Videos, "", Cursor.START).entries
    } catch (e: TdException) {
        if (e.code == 429) {
            problem = "Telegram asked the app to slow down. Try again in a minute."
            null
        } else emptyList() // a chat that can't be searched has no row
    }

    private companion object { const val MAX_REFRESH = 45 }
}
