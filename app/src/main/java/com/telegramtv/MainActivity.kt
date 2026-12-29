package com.telegramtv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.telegramtv.telegram.AuthState
import com.telegramtv.telegram.ChatRow
import com.telegramtv.telegram.HomeRows
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.Telegram
import com.telegramtv.ui.HomeScreen
import com.telegramtv.ui.LoginScreen
import com.telegramtv.ui.MediaScreen
import com.telegramtv.ui.Message
import com.telegramtv.ui.PlayerScreen
import com.telegramtv.ui.SettingsScreen
import kotlinx.coroutines.launch

internal val colors = darkColorScheme(
    primary = Color(0xFF4DE3FF), onPrimary = Color(0xFF00222B),
    background = Color(0xFF0A1B52), onBackground = Color(0xFFF2F6FF),
    surface = Color(0xFF0A1B52), onSurface = Color(0xFFF2F6FF),
    surfaceVariant = Color(0xFF1B3478), onSurfaceVariant = Color(0xFFB9C8EE),
)
private val backdrop = Brush.linearGradient(listOf(Color(0xFF07133F), Color(0xFF0D3A94)))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        // Phones only: a swipe from the edge brings the system bars back briefly.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            MaterialTheme(colorScheme = colors) {
                CompositionLocalProvider(LocalContentColor provides colors.onBackground) {
                    Box(Modifier.fillMaxSize().background(backdrop)) { Root(app) }
                }
            }
        }
    }
}

@Composable
private fun Root(app: App) {
    val telegram = app.telegram
    val progress = app.progress
    if (!Telegram.isConfigured) {
        Message(
            "Telegram API details are missing",
            "Create an API ID and hash at my.telegram.org, add them to local.properties, then rebuild the app.",
        )
        return
    }
    val auth by telegram.auth.collectAsStateWithLifecycle()
    if (auth != AuthState.Ready) {
        LoginScreen(telegram, auth)
        return
    }
    // More than one when a button in a chat has led to another chat.
    var openChats by remember { mutableStateOf(emptyList<ChatRow>()) }
    val scope = rememberCoroutineScope()
    var inSettings by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<MediaEntry?>(null) }
    val home = remember { HomeRows(telegram) }
    LaunchedEffect(home) { home.watch() }
    LifecycleStartEffect(telegram) {
        telegram.reconnect()
        onStopOrDispose {}
    }
    // Keeps each list's scroll position while another screen covers it.
    val saved = rememberSaveableStateHolder()
    val openChat = openChats.lastOrNull()
    val media = playing
    when {
        media != null -> {
            BackHandler { playing = null }
            PlayerScreen(telegram, progress, app.subtitles, app.settings, media)
        }
        inSettings -> {
            BackHandler { inSettings = false }
            SettingsScreen(app.settings)
        }
        openChat != null -> {
            BackHandler {
                openChats = openChats.dropLast(1)
                scope.launch { home.refresh(openChat.id) }
            }
            saved.SaveableStateProvider("chat-${openChat.id}") {
                MediaScreen(
                    telegram, openChat, progress, app.enabledChats, onPlay = { playing = it },
                    // Reached by pressing a button in a chat that is switched on, so its reply has to be visible.
                    onOpenChat = {
                        app.enabledChats.set(it.id, true)
                        openChats = openChats.filter { open -> open.id != it.id } + it
                    },
                    startInChat = openChats.size > 1,
                )
            }
        }
        else -> saved.SaveableStateProvider("chats") { 
            HomeScreen(telegram, home, progress, onOpen = { openChats = listOf(it) }, onPlay = { playing = it }, onSettings = { inSettings = true })
        }
    }
}
