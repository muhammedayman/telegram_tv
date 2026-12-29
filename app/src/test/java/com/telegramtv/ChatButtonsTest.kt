package com.telegramtv

import com.telegramtv.telegram.buttons
import com.telegramtv.telegram.isTelegramLink
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class ChatButtonsTest {
    @Test fun findsKeyboardButtonsAndTelegramLinksOnly() {
        val text = TdApi.FormattedText("Get it here or ask @movie_bot, see example.com", arrayOf(
            TdApi.TextEntity(7, 4, TdApi.TextEntityTypeTextUrl("https://t.me/movie_bot?start=abc")),
            TdApi.TextEntity(19, 10, TdApi.TextEntityTypeMention()),
            TdApi.TextEntity(35, 11, TdApi.TextEntityTypeUrl()),
        ))
        val markup = TdApi.ReplyMarkupInlineKeyboard().apply {
            rows = arrayOf(arrayOf(TdApi.InlineKeyboardButton().apply {
                this.text = "720p"
                type = TdApi.InlineKeyboardButtonTypeCallback(byteArrayOf(1, 2))
            }))
        }
        val found = buttons(text, markup)
        assertEquals(listOf("720p", "here", "@movie_bot"), found.map { it.text })
        assertArrayEquals(byteArrayOf(1, 2), found[0].data)
        assertEquals("https://t.me/movie_bot?start=abc", found[1].url)
        assertEquals("https://t.me/movie_bot", found[2].url)
    }

    @Test fun lookalikeAddressesAreNotTelegramLinks() {
        assertTrue(isTelegramLink("t.me/channel/5"))
        assertTrue(isTelegramLink("tg://resolve?domain=x"))
        assertFalse(isTelegramLink("https://t.me.example.com/x"))
        assertFalse(isTelegramLink("https://example.com/t.me/x"))
    }
}
