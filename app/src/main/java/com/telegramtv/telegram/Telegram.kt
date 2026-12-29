package com.telegramtv.telegram

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.telegramtv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TdException(val code: Int, message: String) : Exception(message)

sealed interface AuthState {
    data object Loading : AuthState
    data class Qr(val link: String) : AuthState
    data object PhoneNumber : AuthState
    data class Code(val sentTo: String) : AuthState
    data class Password(val hint: String) : AuthState
    data object Ready : AuthState
    data class Unsupported(val reason: String) : AuthState
}

class Telegram(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clientLock = Any()

    /** A phone can't scan a code on its own screen, so only TVs start with the QR code. */
    @Volatile private var preferQr = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    @Volatile private lateinit var client: Client

    private val _auth = MutableStateFlow<AuthState>(AuthState.Loading)
    val auth: StateFlow<AuthState> = _auth
    private val allChats = ChatFolder(ChatFolder.ALL, "All chats")
    private val _folders = MutableStateFlow(listOf(allChats))
    val folders: StateFlow<List<ChatFolder>> = _folders
    private val _chats = MutableStateFlow<Map<Int, List<ChatRow>>>(emptyMap())
    /** Chats by folder ID. */
    val chats: StateFlow<Map<Int, List<ChatRow>>> = _chats

    private val chatLists = ChatLists()
    private val chatsChanged = Channel<Unit>(Channel.CONFLATED)

    /** Called on TDLib's thread for every file change; must return quickly. */
    val fileListeners = CopyOnWriteArraySet<(TdApi.File) -> Unit>()

    /** Called with the chat's ID when its messages change. */
    val messageListeners = CopyOnWriteArraySet<(Long) -> Unit>()

    /** Called with the chat's ID when a video arrives in it. */
    val videoListeners = CopyOnWriteArraySet<(Long) -> Unit>()
    private val openCounts = HashMap<Long, Int>()

    fun start() {
        Client.execute(TdApi.SetLogVerbosityLevel(1))
        scope.launch {
            // Updates come in bursts while chats load, so publish at most ten times a second.
            for (change in chatsChanged) {
                _chats.value = chatLists.snapshot()
                delay(100)
            }
        }
        createClient()
    }

    private fun createClient() {
        synchronized(clientLock) { client = Client.create(::onUpdate, null, null) }
    }

    suspend fun <T : TdApi.Object> send(query: TdApi.Function<T>): T =
        suspendCancellableCoroutine { cont ->
            client.send(query) { result ->
                if (!cont.isActive) return@send
                @Suppress("UNCHECKED_CAST")
                if (result is TdApi.Error) cont.resumeWithException(TdException(result.code, result.message))
                else cont.resume(result as T)
            }
        }

    suspend fun submitPhoneNumber(number: String) {
        send(TdApi.SetAuthenticationPhoneNumber(number, null))
    }

    suspend fun submitCode(code: String) {
        send(TdApi.CheckAuthenticationCode(code))
    }

    fun useQrCode() {
        preferQr = true
        request { send(TdApi.RequestQrCodeAuthentication(LongArray(0))) }
    }

    /** TDLib can't leave a pending QR sign-in, so this starts the sign-in again. */
    fun usePhoneNumber() {
        preferQr = false
        request { send(TdApi.LogOut()) }
    }

    suspend fun submitPassword(password: String) {
        send(TdApi.CheckAuthenticationPassword(password))
    }

    suspend fun logOut() {
        send(TdApi.LogOut())
    }

    /** Two parts of a screen can have the same chat open, so it's closed after the last one. */
    @Synchronized
    fun setOpen(chatId: Long, open: Boolean) {
        val before = openCounts[chatId] ?: 0
        val now = if (open) before + 1 else maxOf(before - 1, 0)
        openCounts[chatId] = now
        if (before == 0 && now == 1) client.send(TdApi.OpenChat(chatId)) {}
        if (before == 1 && now == 0) client.send(TdApi.CloseChat(chatId)) {}
    }

    /** A connection can be dead without anyone noticing, mostly after a TV was asleep. */
    fun reconnect() {
        if (auth.value == AuthState.Ready) client.send(TdApi.SetNetworkType(TdApi.NetworkTypeOther())) {}
    }

    fun stopDownload(fileId: Int) {
        client.send(TdApi.CancelDownloadFile(fileId, false)) {}
    }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> onAuth(update.authorizationState)
            is TdApi.UpdateFile -> fileListeners.forEach { it(update.file) }
            is TdApi.UpdateNewMessage -> arrived(update.message)
            is TdApi.UpdateMessageSendSucceeded -> messagesChanged(update.message.chatId)
            is TdApi.UpdateMessageSendFailed -> messagesChanged(update.message.chatId)
            is TdApi.UpdateMessageContent -> messagesChanged(update.chatId)
            is TdApi.UpdateMessageEdited -> messagesChanged(update.chatId)
            is TdApi.UpdateDeleteMessages -> if (!update.fromCache) messagesChanged(update.chatId)
            is TdApi.UpdateNewChat -> {
                chatLists.setTitle(update.chat.id, update.chat.title)
                chatLists.setPhoto(update.chat.id, update.chat.photo?.small?.id)
                setPositions(update.chat.id, *update.chat.positions)
            }
            is TdApi.UpdateChatTitle -> {
                chatLists.setTitle(update.chatId, update.title)
                chatsChanged.trySend(Unit)
            }
            is TdApi.UpdateChatPhoto -> {
                chatLists.setPhoto(update.chatId, update.photo?.small?.id)
                chatsChanged.trySend(Unit)
            }
            is TdApi.UpdateChatLastMessage -> {
                setPositions(update.chatId, *update.positions)
                // The only sign of messages that came while the app was offline.
                update.lastMessage?.let { arrived(it) }
            }
            is TdApi.UpdateChatDraftMessage -> setPositions(update.chatId, *update.positions)
            is TdApi.UpdateChatPosition -> setPositions(update.chatId, update.position)
            is TdApi.UpdateChatFolders -> {
                val folders = update.chatFolders.map { ChatFolder(it.id, it.name.text.text) }.toMutableList()
                folders.add(update.mainChatListPosition.coerceIn(0, folders.size), allChats)
                _folders.value = folders
            }
        }
    }

    private fun arrived(message: TdApi.Message) {
        messagesChanged(message.chatId)
        if (message.toEntry()?.isVideo == true) videoListeners.forEach { it(message.chatId) }
    }

    private fun messagesChanged(chatId: Long) = messageListeners.forEach { it(chatId) }

    private fun setPositions(chatId: Long, vararg positions: TdApi.ChatPosition) {
        for (position in positions) {
            val folder = when (val list = position.list) {
                is TdApi.ChatListMain -> ChatFolder.ALL
                is TdApi.ChatListFolder -> list.chatFolderId
                else -> continue
            }
            chatLists.setOrder(folder, chatId, position.order)
        }
        chatsChanged.trySend(Unit)
    }

    private fun onAuth(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> request { send(parameters()) }
            is TdApi.AuthorizationStateWaitPhoneNumber ->
                if (preferQr) useQrCode() else _auth.value = AuthState.PhoneNumber
            is TdApi.AuthorizationStateWaitCode -> _auth.value = AuthState.Code(
                when (state.codeInfo.type) {
                    is TdApi.AuthenticationCodeTypeTelegramMessage -> "Telegram sent a code to your Telegram app."
                    is TdApi.AuthenticationCodeTypeSms -> "Telegram sent a code by SMS."
                    is TdApi.AuthenticationCodeTypeCall -> "Telegram will call you with a code."
                    is TdApi.AuthenticationCodeTypeFragment -> "Telegram sent a code to fragment.com."
                    else -> "Enter the code Telegram sent you."
                }
            )
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> _auth.value = AuthState.Qr(state.link)
            is TdApi.AuthorizationStateWaitPassword -> _auth.value = AuthState.Password(state.passwordHint)
            is TdApi.AuthorizationStateReady -> {
                _auth.value = AuthState.Ready
                request { loadChats(ChatFolder.ALL) }
                request { trimStorage() }
            }
            is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing ->
                _auth.value = AuthState.Loading
            is TdApi.AuthorizationStateClosed -> {
                chatLists.clear()
                chatsChanged.trySend(Unit)
                _folders.value = listOf(allChats)
                createClient()
            }
            else -> _auth.value = AuthState.Unsupported(
                "Telegram needs an extra step this app can't show. Finish it in the official Telegram app, then restart."
            )
        }
    }

    private fun request(block: suspend () -> Unit) {
        scope.launch {
            // The first update can arrive before Client.create has returned.
            synchronized(clientLock) {}
            try {
                block()
            } catch (e: TdException) {
                if (_auth.value != AuthState.Ready) _auth.value = AuthState.Unsupported("Telegram error: ${e.message}")
            }
        }
    }

    private fun parameters() = TdApi.SetTdlibParameters(
        false,
        File(context.filesDir, "tdlib").path,
        File(context.filesDir, "tdlib-files").path,
        ByteArray(0),
        true, true, true, false,
        BuildConfig.TG_API_ID,
        BuildConfig.TG_API_HASH,
        java.util.Locale.getDefault().toLanguageTag(),
        "${Build.MANUFACTURER} ${Build.MODEL}",
        Build.VERSION.RELEASE,
        BuildConfig.VERSION_NAME,
    )

    /** Returns once every chat in the folder has been loaded into [chats]. */
    suspend fun loadChats(folderId: Int) {
        val list = if (folderId == ChatFolder.ALL) TdApi.ChatListMain() else TdApi.ChatListFolder(folderId)
        try {
            while (true) send(TdApi.LoadChats(list, 100))
        } catch (e: TdException) {
            if (e.code != 404) throw e // 404 means every chat is loaded
        }
    }

    /** Removes downloaded copies, which stay in Telegram, except for those from the last hour and [keepFileId]. */
    suspend fun deleteOtherMedia(keepFileId: Int) {
        try {
            // TDLib goes by the file's date. If that can't be set, don't risk the film being watched.
            val path = send(TdApi.GetFile(keepFileId)).local.path
            if (path.isNotEmpty() && !java.io.File(path).setLastModified(System.currentTimeMillis())) return
            send(TdApi.OptimizeStorage(0, -1, -1, 3_600, emptyArray(), LongArray(0), LongArray(0), false, 0))
        } catch (e: TdException) {
            // Reading goes as far as the free storage allows.
        }
    }

    /** Streamed videos stay on disk, so drop the least recently used ones at startup. */
    private suspend fun trimStorage() {
        val limit = minOf(MAX_MEDIA_BYTES, context.filesDir.usableSpace / 2)
        send(TdApi.OptimizeStorage(limit, -1, -1, 0, emptyArray(), LongArray(0), LongArray(0), false, 0))
    }

    companion object {
        private const val MAX_MEDIA_BYTES = 5L * 1024 * 1024 * 1024
        val isConfigured get() = BuildConfig.TG_API_ID != 0 && BuildConfig.TG_API_HASH.isNotBlank()
    }
}
