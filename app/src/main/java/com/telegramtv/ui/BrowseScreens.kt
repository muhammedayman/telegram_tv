package com.telegramtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.player.WatchProgress
import com.telegramtv.telegram.ChatFolder
import com.telegramtv.telegram.ChatRow
import com.telegramtv.telegram.Cursor
import com.telegramtv.telegram.EnabledChats
import com.telegramtv.telegram.HomeRows
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.MediaTab
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import com.telegramtv.telegram.searchMedia

private val cardShape = RoundedCornerShape(14.dp)
private val edge = 48.dp

/** One row of videos per chat. Typing a name lists every matching chat, including ones without videos. */
@Composable
fun HomeScreen(
    telegram: Telegram, home: HomeRows, progress: WatchProgress, onOpen: (ChatRow) -> Unit, onPlay: (MediaEntry) -> Unit,
    onSettings: () -> Unit,
) {
    val chatsByFolder by telegram.chats.collectAsStateWithLifecycle()
    val folders by telegram.folders.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableIntStateOf(ChatFolder.ALL) }
    // The chosen folder may be deleted from another device.
    val folder = folders.find { it.id == chosen }?.id ?: ChatFolder.ALL
    var chatsLoaded by remember(folder) { mutableStateOf(false) }
    var error by remember(folder) { mutableStateOf<String?>(null) }
    var wanted by rememberSaveable(folder) { mutableIntStateOf(ROWS_PER_LOAD) }
    val chats = chatsByFolder[folder].orEmpty()
    val latestChats by rememberUpdatedState(chats)
    val rows by remember { derivedStateOf { home.rows(latestChats) } }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(folder) {
        try {
            telegram.loadChats(folder)
        } catch (e: TdException) {
            error = "Couldn't load these chats: ${e.message}"
        }
        chatsLoaded = true
    }
    // Keyed on the count because the order changes with every new message.
    LaunchedEffect(folder, wanted, chats.size) { home.load(latestChats, wanted) }

    Column(Modifier.fillMaxSize().padding(top = 24.dp), Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            LazyRow(
                Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(folders, key = { it.id }) { Pill(it.name, { chosen = it.id }, filled = it.id == folder) }
            }
            Pill(if (refreshing) "Refreshing" else "Refresh", {
                if (!refreshing) scope.launch {
                    refreshing = true
                    telegram.reconnect()
                    delay(1_000) // gives a new connection time to catch up
                    home.refreshAll(latestChats)
                    refreshing = false
                    home.load(latestChats, wanted)
                }
            })
            Pill("AI settings", onSettings)
            InputField(query, { query = it }, "Find a chat", {}, Modifier.width(200.dp))
        }
        if (query.isNotBlank()) {
            ChatResults(telegram, chats.filter { it.title.contains(query.trim(), ignoreCase = true) }, onOpen)
            return@Column
        }
        val done = chatsLoaded && home.isComplete(chats)
        LazyColumn(
            Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
        ) {
            items(rows, key = { it.chat.id }) { row ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatTitle(telegram, row.chat, Modifier.padding(horizontal = edge - 6.dp)) { onOpen(row.chat) }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(horizontal = edge, vertical = 6.dp),
                    ) {
                        items(row.videos, key = { it.messageId }) { video ->
                            VideoCard(telegram, video, progress, Modifier.width(220.dp)) { onPlay(video) }
                        }
                        item(key = "all") {
                            Box(
                                Modifier.size(130.dp, CARD_HEIGHT).press(cardShape, zoom = true) { onOpen(row.chat) }
                                    .background(CARD_COLOR),
                                Alignment.Center,
                            ) { Text("See all") }
                        }
                    }
                }
            }
            item(key = "status") {
                val problem = error ?: home.problem
                if (!done && problem == null) LaunchedEffect(rows.size) {
                    if (rows.size >= wanted) wanted = rows.size + ROWS_PER_LOAD
                }
                val text = when {
                    problem != null -> problem
                    !done -> "Looking for videos in your chats"
                    rows.isEmpty() -> "No videos in this folder"
                    else -> null
                }
                if (text != null) Text(text, Modifier.padding(horizontal = edge, vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun ChatResults(telegram: Telegram, chats: List<ChatRow>, onOpen: (ChatRow) -> Unit) {
    if (chats.isEmpty()) Text("No chat here matches that name", Modifier.padding(horizontal = edge))
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = edge - 6.dp, vertical = 6.dp),
    ) {
        items(chats, key = { it.id }) { chat -> ChatTitle(telegram, chat, Modifier.fillMaxWidth()) { onOpen(chat) } }
    }
}

@Composable
private fun ChatTitle(telegram: Telegram, chat: ChatRow, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.press(cardShape, onClick = onClick).padding(6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        TelegramImage(
            telegram, chat.photoFileId, Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(scheme.surfaceVariant),
        ) { Text(chat.title.take(1).uppercase()) }
        Text(
            chat.title, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun VideoCard(
    telegram: Telegram, entry: MediaEntry, progress: WatchProgress, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val watched = progress.fraction(entry.uniqueId)
    Column(modifier.height(CARD_HEIGHT).press(cardShape, zoom = true, onClick = onClick).background(CARD_COLOR)) {
        Box(Modifier.fillMaxWidth().height(118.dp)) {
            TelegramImage(telegram, entry.thumbnailFileId, Modifier.fillMaxSize().background(Color(0x33000000))) {
                Text(
                    when {
                        entry.playable -> "\u25B6\uFE0E"
                        else -> entry.title.substringAfterLast('.', "file").take(5).uppercase()
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (watched > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x80000000))) {
                Box(Modifier.fillMaxWidth(watched).height(4.dp).background(scheme.primary))
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
            Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details(entry), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
fun MediaScreen(
    telegram: Telegram, chat: ChatRow, progress: WatchProgress, enabled: EnabledChats, onPlay: (MediaEntry) -> Unit,
    onOpenChat: (ChatRow) -> Unit, startInChat: Boolean,
) {
    var inChat by rememberSaveable { mutableStateOf(startInChat) }
    val chatEnabled = chat.id in enabled
    var tab by rememberSaveable { mutableStateOf(MediaTab.Videos) }
    var typed by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var reloads by remember { mutableIntStateOf(0) }
    var entries by remember(tab, query, reloads) { mutableStateOf(emptyList<MediaEntry>()) }
    var next by remember(tab, query, reloads) { mutableStateOf<Cursor?>(Cursor.START) }
    var page by remember(tab, query, reloads) { mutableIntStateOf(0) }
    var notice by remember(tab, query, reloads) { mutableStateOf<String?>(null) }

    // Telegram only reports new messages of some chats while they are open.
    DisposableEffect(chat.id) {
        telegram.setOpen(chat.id, true)
        onDispose { telegram.setOpen(chat.id, false) }
    }
    val arrivals = remember { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(chat.id) {
        val listener: (Long) -> Unit = { if (it == chat.id) arrivals.trySend(Unit) }
        telegram.messageListeners += listener
        onDispose { telegram.messageListeners -= listener }
    }
    LaunchedEffect(tab, query, reloads) {
        for (arrival in arrivals) {
            delay(1_500) // several often arrive together
            try {
                val newest = telegram.searchMedia(chat.id, tab, query, Cursor.START).entries
                entries = (newest + entries).distinctBy { it.messageId }.sortedByDescending { it.messageId }
            } catch (e: TdException) {
                // The list stays as it was, and Refresh shows the reason.
            }
        }
    }
    LaunchedEffect(tab, query, page, reloads) {
        try {
            // A page of files may hold no videos, so continue until something can be shown.
            do {
                val result = telegram.searchMedia(chat.id, tab, query, next ?: return@LaunchedEffect)
                entries = (entries + result.entries).distinctBy { it.messageId }.sortedByDescending { it.messageId }
                next = result.next
            } while (result.entries.isEmpty())
        } catch (e: TdException) {
            notice = "Couldn't load this list: ${e.message}"
            next = null
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
        Text(
            chat.title, Modifier.padding(horizontal = edge), style = MaterialTheme.typography.headlineSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val showChat = chatEnabled && inChat
            MediaTab.entries.forEach { Pill(it.label, { tab = it; inChat = false }, filled = it == tab && !showChat) }
            if (chatEnabled) Pill("Chat", { inChat = true }, filled = showChat)
            Pill(if (chatEnabled) "Turn off chat" else "Enable chat", {
                enabled.set(chat.id, !chatEnabled)
                inChat = !chatEnabled
            })
            Pill("Refresh", {
                telegram.reconnect()
                reloads++
            })
            if (!showChat) InputField(typed, { typed = it }, "Search in this chat", { query = typed.trim() }, Modifier.weight(1f))
        }
        if (chatEnabled && inChat) {
            key(reloads) { ChatPane(telegram, chat, progress, onPlay, onOpenChat) }
            return@Column
        }
        notice?.let { Text(it, Modifier.padding(horizontal = edge)) }
        if (entries.isEmpty() && notice == null) Text(if (next == null) "Nothing here" else "Loading", Modifier.padding(horizontal = edge))
        LazyVerticalGrid(
            GridCells.Adaptive(200.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(start = edge, end = edge, top = 6.dp, bottom = 28.dp),
        ) {
            items(entries, key = { it.messageId }) { entry ->
                VideoCard(telegram, entry, progress) {
                    if (entry.playable) onPlay(entry) else notice = "This file type can't be opened yet: ${entry.title}"
                }
            }
            if (next != null && entries.isNotEmpty()) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(next) { page++ }
                Text("Loading more", Modifier.padding(16.dp))
            }
        }
    }
}

private const val ROWS_PER_LOAD = 6
private val CARD_HEIGHT = 190.dp
private val CARD_COLOR = Color(0x1FFFFFFF)

internal fun details(entry: MediaEntry): String {
    val size = if (entry.size >= 1L shl 30) "%.1f GB".format(entry.size / (1L shl 30).toDouble())
    else "%.1f MB".format(entry.size / (1L shl 20).toDouble())
    val s = entry.durationSeconds
    val time = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    return listOfNotNull(time.takeIf { s > 0 }, size).joinToString("  |  ")
}
