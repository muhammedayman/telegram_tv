package com.telegramtv.telegram

data class ChatRow(val id: Long, val title: String, val photoFileId: Int? = null)

/** [id] is [ALL] for the main list, and otherwise Telegram's folder ID, which starts at 2. */
data class ChatFolder(val id: Int, val name: String) {
    companion object { const val ALL = 0 }
}

/** Tracks which chats belong to the main list and to each folder, in Telegram's order. */
class ChatLists {
    private val titles = HashMap<Long, String>()
    private val photos = HashMap<Long, Int>()
    private val orders = HashMap<Int, HashMap<Long, Long>>()

    @Synchronized fun setTitle(chatId: Long, title: String) {
        titles[chatId] = title
    }

    @Synchronized fun setPhoto(chatId: Long, fileId: Int?) {
        if (fileId == null) photos.remove(chatId) else photos[chatId] = fileId
    }

    /** Telegram reports order 0 when a chat leaves a list. */
    @Synchronized fun setOrder(folderId: Int, chatId: Long, order: Long) {
        val list = orders.getOrPut(folderId) { HashMap() }
        if (order == 0L) list.remove(chatId) else list[chatId] = order
    }

    @Synchronized fun clear() {
        titles.clear()
        photos.clear()
        orders.clear()
    }

    @Synchronized fun snapshot(): Map<Int, List<ChatRow>> = orders.mapValues { (_, list) ->
        list.entries
            .sortedWith(compareByDescending<Map.Entry<Long, Long>> { it.value }.thenByDescending { it.key })
            .map { ChatRow(it.key, titles[it.key].orEmpty().ifBlank { "Deleted account" }, photos[it.key]) }
    }
}
