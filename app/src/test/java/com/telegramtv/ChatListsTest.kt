package com.telegramtv

import com.telegramtv.telegram.ChatFolder.Companion.ALL
import com.telegramtv.telegram.ChatLists
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatListsTest {
    private val lists = ChatLists().apply {
        setTitle(1, "Movies"); setTitle(2, "Family"); setTitle(3, "")
        setOrder(ALL, 1, 10); setOrder(ALL, 2, 30); setOrder(ALL, 3, 20)
        setOrder(5, 1, 99)
    }

    private fun titles(folder: Int) = lists.snapshot()[folder].orEmpty().map { it.title }

    @Test fun eachFolderHasItsOwnChatsAndOrder() {
        assertEquals(listOf("Family", "Deleted account", "Movies"), titles(ALL))
        assertEquals(listOf("Movies"), titles(5))
        assertEquals(emptyList<String>(), titles(6))
    }

    @Test fun leavingAFolderKeepsTheChatInTheMainList() {
        lists.setOrder(5, 1, 0)
        assertEquals(emptyList<String>(), titles(5))
        assertEquals(3, titles(ALL).size)
    }
}
