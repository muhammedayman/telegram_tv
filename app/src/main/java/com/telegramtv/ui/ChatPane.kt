package com.telegramtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.player.WatchProgress
import com.telegramtv.telegram.ChatMessage
import com.telegramtv.telegram.ChatRow
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import com.telegramtv.telegram.isChannel
import com.telegramtv.telegram.messages
import com.telegramtv.telegram.pressButton
import com.telegramtv.telegram.sendText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.text.DateFormat
import java.util.Date

private val bubble = RoundedCornerShape(14.dp)

/** The messages of one chat, so videos can be requested from its members and bots. */
@Composable
fun ChatPane(
    telegram: Telegram, chat: ChatRow, progress: WatchProgress, onPlay: (MediaEntry) -> Unit, onOpenChat: (ChatRow) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var messages by remember { mutableStateOf(emptyList<ChatMessage>()) }
    var oldest by remember { mutableStateOf<Long?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var canWrite by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val changes = remember { Channel<Unit>(Channel.CONFLATED) }

    suspend fun attempt(block: suspend () -> Unit) = try {
        block()
    } catch (e: TdException) {
        notice = "Telegram error: ${e.message}"
    }

    // Telegram only sends live updates for some chats while they are open. This doesn't mark anything as read.
    DisposableEffect(chat.id) {
        val listener: (Long) -> Unit = { if (it == chat.id) changes.trySend(Unit) }
        telegram.messageListeners += listener
        telegram.setOpen(chat.id, true)
        onDispose {
            telegram.messageListeners -= listener
            telegram.setOpen(chat.id, false)
        }
    }
    LaunchedEffect(chat.id) {
        attempt { canWrite = !telegram.isChannel(chat.id) }
        changes.trySend(Unit)
        for (change in changes) attempt {
            val atNewest = list.firstVisibleItemIndex == 0
            val page = telegram.messages(chat.id)
            val from = page.messages.lastOrNull()?.id ?: 0
            // Replaces the newest stretch as a whole, so that deleted messages go away too.
            messages = page.messages + messages.filter { it.id < from }
            if (!loaded) oldest = page.oldestId
            loaded = true
            if (atNewest) list.scrollToItem(0)
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty()) return
        draft = ""
        scope.launch { attempt { telegram.sendText(chat.id, text) } }
    }

    Column(Modifier.fillMaxSize().imePadding(), Arrangement.spacedBy(10.dp)) {
        notice?.let { CopyableText(it, Modifier.padding(horizontal = 48.dp)) }
        if (messages.isEmpty()) Text(if (loaded) "No messages yet" else "Loading", Modifier.padding(horizontal = 48.dp))
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
        ) {
            items(messages, key = { it.id }) { message ->
                MessageItem(telegram, message, progress, onPlay = { media ->
                    if (media.playable) onPlay(media) else notice = "This file type can't be opened yet: ${media.title}"
                }) { button ->
                    notice = null
                    scope.launch {
                        attempt {
                            val result = telegram.pressButton(chat.id, message.id, button)
                            notice = result.notice
                            result.open?.let { if (it.id != chat.id) onOpenChat(it) }
                        }
                    }
                }
            }
            val from = oldest
            if (from != null) item(key = "older") {
                LaunchedEffect(from) {
                    attempt {
                        val page = telegram.messages(chat.id, from)
                        messages = (messages + page.messages).distinctBy { it.id }
                        oldest = page.oldestId
                    }
                }
                Text("Loading older messages")
            }
        }
        if (canWrite) Row(
            Modifier.padding(horizontal = 48.dp).padding(bottom = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Pill("Send", ::send, filled = true)
            PasteField(draft, { draft = it }, "Write a message", ::send, Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageItem(
    telegram: Telegram, message: ChatMessage, progress: WatchProgress, onPlay: (MediaEntry) -> Unit,
    onButton: (com.telegramtv.telegram.ChatButton) -> Unit,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val context = LocalContext.current
    val time = remember(message.date) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(message.date * 1000L)) }
    Column(
        Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), if (message.outgoing) Alignment.End else Alignment.Start,
    ) {
        val media = message.media
        // Pressable even without media, because a remote can only scroll to things it can focus.
        Column(
            Modifier.widthIn(max = 560.dp).press(bubble, onLongClick = { copy(context, message.text.ifBlank { media?.title.orEmpty() }) }) { media?.let(onPlay) }
                .background(if (message.outgoing) Color(0x334DE3FF) else Color(0x1FFFFFFF)).padding(14.dp),
            Arrangement.spacedBy(6.dp),
        ) {
            Text("${message.sender}  $time", style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1)
            if (message.photoFileId != null) TelegramImage(telegram, message.photoFileId, Modifier.size(240.dp, 160.dp)) { Text("Photo") }
            if (media != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TelegramImage(telegram, media.thumbnailFileId, Modifier.size(120.dp, 68.dp).background(Color(0x33000000))) {
                    Text(if (media.playable) "\u25B6\uFE0E" else "File")
                }
                Column {
                    Text(media.title, maxLines = 2)
                    val watched = progress.fraction(media.uniqueId)
                    Text(
                        details(media) + if (watched > 0f) "  |  ${(watched * 100).toInt()}% watched" else "",
                        style = MaterialTheme.typography.bodySmall, color = quiet,
                    )
                }
            }
            if (message.text.isNotBlank()) Text(message.text.take(1500))
        }
        if (message.buttons.isNotEmpty()) FlowRow(
            Modifier.widthIn(max = 700.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp),
        ) { message.buttons.forEach { Pill(it.text, { onButton(it) }) } }
    }
}
