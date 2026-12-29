package com.telegramtv.telegram

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.drinkless.tdlib.TdApi

/** Chats whose messages may be shown. Every chat starts switched off. */
class EnabledChats(context: Context) {
    private val prefs = context.getSharedPreferences("enabled chats", Context.MODE_PRIVATE)
    private var ids by mutableStateOf(prefs.all.keys.mapNotNull { it.toLongOrNull() }.toSet())

    operator fun contains(chatId: Long) = chatId in ids

    fun set(chatId: Long, enabled: Boolean) {
        ids = if (enabled) ids + chatId else ids - chatId
        prefs.edit().apply { if (enabled) putBoolean("$chatId", true) else remove("$chatId") }.apply()
    }
}

/** Exactly one of [url] and [data] is set. Data goes back to the bot that made the button. */
class ChatButton(val text: String, val url: String?, val data: ByteArray?)

class ChatMessage(
    val id: Long, val sender: String, val outgoing: Boolean, val text: String, val date: Int,
    val media: MediaEntry?, val photoFileId: Int?, val buttons: List<ChatButton>,
)

class MessagePage(val messages: List<ChatMessage>, val oldestId: Long?)

/** Newest first. [MessagePage.oldestId] is null at the start of the chat. */
suspend fun Telegram.messages(chatId: Long, before: Long = 0): MessagePage {
    val found = LinkedHashMap<Long, TdApi.Message>()
    var from = before
    // Telegram often returns fewer than requested, starting with what's already on the device.
    while (found.size < 20) {
        val batch = send(TdApi.GetChatHistory(chatId, from, 0, 40, false)).messages.orEmpty().filterNotNull()
        val fresh = batch.filter { it.id != from && it.id !in found }
        if (fresh.isEmpty()) return MessagePage(convert(found.values), null)
        fresh.forEach { found[it.id] = it }
        from = fresh.last().id
    }
    return MessagePage(convert(found.values), from)
}

private suspend fun Telegram.convert(messages: Collection<TdApi.Message>): List<ChatMessage> {
    val names = HashMap<Long, String>()
    return messages.map { message ->
        val sender = message.senderId
        val id = (sender as? TdApi.MessageSenderUser)?.userId ?: (sender as TdApi.MessageSenderChat).chatId
        val name = names.getOrPut(id) {
            try {
                if (sender is TdApi.MessageSenderUser) send(TdApi.GetUser(id)).let { "${it.firstName} ${it.lastName}".trim() }
                else send(TdApi.GetChat(id)).title
            } catch (e: TdException) {
                ""
            }
        }
        val text = message.content.text()
        val photo = (message.content as? TdApi.MessagePhoto)?.photo?.sizes?.sortedBy { it.width }
        ChatMessage(
            message.id, name, message.isOutgoing, text?.text ?: message.content.label(), message.date, message.toEntry(),
            photo?.let { sizes -> (sizes.firstOrNull { it.width >= 320 } ?: sizes.lastOrNull())?.photo?.id },
            buttons(text, message.replyMarkup),
        )
    }
}

private fun TdApi.MessageContent.text(): TdApi.FormattedText? = when (this) {
    is TdApi.MessageText -> text
    is TdApi.MessageVideo -> caption
    is TdApi.MessageDocument -> caption
    is TdApi.MessageAudio -> caption
    is TdApi.MessagePhoto -> caption
    is TdApi.MessageAnimation -> caption
    else -> null
}

private fun TdApi.MessageContent.label() = when (this) {
    is TdApi.MessageSticker -> sticker.emoji.ifBlank { "Sticker" }
    is TdApi.MessageVoiceNote -> "Voice message"
    is TdApi.MessageVideoNote -> "Video message"
    is TdApi.MessagePoll -> "Poll"
    is TdApi.MessageChatJoinByLink, is TdApi.MessageChatAddMembers -> "Joined the chat"
    else -> "This kind of message can't be shown here"
}

/** Buttons under a message, plus the Telegram links in its text, which a remote couldn't open otherwise. */
internal fun buttons(text: TdApi.FormattedText?, markup: TdApi.ReplyMarkup?): List<ChatButton> {
    val links = text?.entities.orEmpty().mapNotNull { entity ->
        val words = text!!.text.substring(entity.offset, entity.offset + entity.length)
        val url = when (val type = entity.type) {
            is TdApi.TextEntityTypeTextUrl -> type.url
            is TdApi.TextEntityTypeUrl -> words
            is TdApi.TextEntityTypeMention -> "https://t.me/" + words.removePrefix("@")
            else -> null
        }
        url?.takeIf { isTelegramLink(it) }?.let { ChatButton(words.trim().take(40), it, null) }
    }
    val under = (markup as? TdApi.ReplyMarkupInlineKeyboard)?.rows.orEmpty().flatMap { it.asList() }.mapNotNull {
        when (val type = it.type) {
            is TdApi.InlineKeyboardButtonTypeUrl -> ChatButton(it.text, type.url, null)
            is TdApi.InlineKeyboardButtonTypeCallback -> ChatButton(it.text, null, type.data)
            else -> null
        }
    }
    return (under + links).distinctBy { it.url ?: it }.take(60)
}

internal fun isTelegramLink(url: String) =
    Regex("^(tg://|(https?://)?(www\\.)?(t\\.me|telegram\\.me|telegram\\.dog)/).+", RegexOption.IGNORE_CASE).matches(url)

suspend fun Telegram.sendText(chatId: Long, text: String) {
    val content = TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
    send(TdApi.SendMessage(chatId, null, null, null, null, content))
}

/** Channels only let their admins write. */
suspend fun Telegram.isChannel(chatId: Long) = (send(TdApi.GetChat(chatId)).type as? TdApi.ChatTypeSupergroup)?.isChannel == true

/** What pressing a button led to. */
class ButtonResult(val notice: String? = null, val open: ChatRow? = null)

suspend fun Telegram.pressButton(chatId: Long, messageId: Long, button: ChatButton): ButtonResult {
    if (button.data == null) return openLink(button.url!!)
    val answer = send(TdApi.GetCallbackQueryAnswer(chatId, messageId, TdApi.CallbackQueryPayloadData(button.data)))
    return if (answer.url.isNotBlank()) openLink(answer.url) else ButtonResult(answer.text.ifBlank { null })
}

private suspend fun Telegram.openLink(url: String): ButtonResult {
    if (!isTelegramLink(url)) return ButtonResult("This link leads outside Telegram, so it can't be opened here: $url")
    return when (val link = send(TdApi.GetInternalLinkType(url))) {
        is TdApi.InternalLinkTypeBotStart -> {
            val bot = send(TdApi.SearchPublicChat(link.botUsername))
            val user = (bot.type as? TdApi.ChatTypePrivate)?.userId ?: return ButtonResult("That bot wasn't found.")
            send(TdApi.SendBotStartMessage(user, bot.id, link.startParameter))
            ButtonResult(open = bot.row())
        }
        is TdApi.InternalLinkTypePublicChat -> ButtonResult(open = send(TdApi.SearchPublicChat(link.chatUsername)).row())
        is TdApi.InternalLinkTypeMessage -> {
            val chatId = send(TdApi.GetMessageLinkInfo(link.url)).chatId
            if (chatId == 0L) ButtonResult("Join that chat in the Telegram app first.")
            else ButtonResult(open = send(TdApi.GetChat(chatId)).row())
        }
        is TdApi.InternalLinkTypeChatInvite -> ButtonResult("Join that chat in the Telegram app first. It will then appear here.")
        else -> ButtonResult("This link can only be opened in the Telegram app.")
    }
}

private fun TdApi.Chat.row() = ChatRow(id, title, photo?.small?.id)
