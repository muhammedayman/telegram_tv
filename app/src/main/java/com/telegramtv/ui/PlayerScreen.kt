package com.telegramtv.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import android.media.MediaDataSource
import com.telegramtv.BuildConfig
import com.telegramtv.player.TelegramMediaSource
import com.telegramtv.subtitles.findBarsByDecoding
import kotlinx.coroutines.CancellationException
import java.io.IOException
import kotlin.math.roundToInt
import com.telegramtv.player.AudioChoice
import com.telegramtv.player.BarFinder
import com.telegramtv.player.Bars
import com.telegramtv.player.ScreenSettings
import com.telegramtv.player.Zoom
import com.telegramtv.player.autoZoom
import com.telegramtv.player.show
import com.telegramtv.player.TelegramDataSource
import com.telegramtv.player.WatchProgress
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.Telegram
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import android.view.FocusFinder
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.tv.material3.MaterialTheme
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.telegramtv.ai.AiSettings
import com.telegramtv.subtitles.Cue
import com.telegramtv.subtitles.OwnSubtitles
import com.telegramtv.subtitles.describeSubtitles
import com.telegramtv.subtitles.ownSubtitles
import com.telegramtv.subtitles.SubtitleMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Audio tracks are under the gear button and subtitles under the CC button of the controls. */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    telegram: Telegram, progress: WatchProgress, maker: SubtitleMaker, settings: AiSettings, entry: MediaEntry,
    videos: DataSource.Factory = TelegramDataSource.Factory(telegram),
    media: () -> MediaDataSource = { TelegramMediaSource(telegram, entry.fileId, entry.size) }, canCopyScreen: Boolean = true,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var problem by remember { mutableStateOf<String?>(null) }
    var own by remember(entry) { mutableStateOf(emptyList<OwnSubtitles>()) }
    var aspect by remember(entry) { mutableStateOf(0f) }
    val player = remember(entry) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(videos))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true,
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
    }
    DisposableEffect(player) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                aspect = if (size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
            }

            override fun onPlayerError(error: PlaybackException) {
                // Many TVs have one good video decoder, and reading subtitles may have taken it.
                val decoder = error.errorCode in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
                if (decoder && maker.giveUpDecoder()) {
                    player.prepare()
                    return
                }
                problem = "Can't play this: ${error.cause?.message ?: error.errorCodeName}"
            }

            override fun onTracksChanged(tracks: Tracks) {
                own = ownSubtitles(tracks)
                if (!tracks.isEmpty) maker.report.tracks = describeSubtitles(tracks)
                problem = when {
                    tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO) ->
                        "This device can't decode this video format."
                    tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO) ->
                        "This device can't decode this file's audio format."
                    else -> null
                }
            }
        })
        AudioChoice(context, player, entry.uniqueId).attach()
        player.setMediaItem(MediaItem.fromUri(TelegramDataSource.uriFor(entry.fileId)), progress.resumeAt(entry.uniqueId))
        player.prepare()
        player.playWhenReady = true
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            progress.save(entry.uniqueId, player.currentPosition, player.duration)
            player.release()
            telegram.stopDownload(entry.fileId)
        }
    }
    LifecycleStartEffect(player) {
        onStopOrDispose {
            progress.save(entry.uniqueId, player.currentPosition, player.duration)
            player.pause()
        }
    }

    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableStateOf(SubtitleView.TRANSLATED) }
    var aiSettings by remember { mutableStateOf(false) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val subtitlesButton = remember { FocusRequester() }
    val screen = remember { ScreenSettings(context) }
    val barFinder = remember(entry) { BarFinder() }
    var screenPanel by remember { mutableStateOf(false) }
    var bars by remember(entry) { mutableStateOf(Bars()) }
    var barStatus by remember(entry) { mutableStateOf("") }
    var chosenZoom by remember(entry) { mutableStateOf(screen.locked ?: Zoom()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val zoom = if (screen.auto) autoZoom(size.width, size.height, aspect, bars) else chosenZoom
    LaunchedEffect(playerView, zoom, aspect, size) { playerView?.show(zoom, aspect) }
    LaunchedEffect(playerView, screen.auto, entry) {
        val view = playerView
        if (!screen.auto || view == null) return@LaunchedEffect
        fun tell(text: String) {
            if (text != barStatus) maker.report.event("Auto maximize: $text")
            barStatus = text
        }
        var seen = 0
        var missed = 0
        var decoded = 0
        var found = Bars(1f, 1f)
        tell("Looking at the picture")
        while (true) {
            delay(if (seen < 3) 700 else 2_000)
            if (player.playbackState != Player.STATE_READY) continue
            val now = if (canCopyScreen) barFinder.look(view) else null
            if (now != null) {
                found = found.and(now)
                seen++
                // One look has to do while the movie is paused.
                if (seen >= 3 || !player.isPlaying) bars = found
            } else if (seen == 0 && ++missed >= 6 && decoded < 5) {
                // Many TVs keep the picture to themselves, so decode a few frames here instead.
                missed = 0
                decoded++
                tell("This device hides its picture. Decoding some frames instead, try $decoded")
                val source = media()
                try {
                    val measured = findBarsByDecoding(source, player.currentPosition)
                    if (measured != null) {
                        bars = measured
                        decoded = 5
                    }
                } catch (e: IOException) {
                    maker.report.failed(e)
                    tell("Failed: ${e.message}. Use the buttons below.")
                    continue
                } catch (e: RuntimeException) {
                    if (e is CancellationException) throw e
                    maker.report.failed(e)
                    tell("Failed: ${e.message ?: e.javaClass.simpleName}. Use the buttons below.")
                    continue
                } finally {
                    source.close()
                }
            }
            if (seen >= 3 || (seen > 0 && !player.isPlaying) || decoded == 5) tell(
                if (bars.height > 0 || bars.width > 0) "Black bars found: ${(bars.height * 100).roundToInt()}% above and below, ${(bars.width * 100).roundToInt()}% at the sides"
                else if (aspect > 1.9f) "This is a wide movie, so the sides are cut a little"
                else "No black bars found in this movie",
            )
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(1_000)
            maker.watching(entry.uniqueId, player.currentPosition)
        }
    }
    BackHandler(panel) { panel = false }
    BackHandler(screenPanel) { screenPanel = false }
    BackHandler(aiSettings) { aiSettings = false }

    Box(
        Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }.onPreviewKeyEvent {
            when {
                it.type != KeyEventType.KeyDown || aiSettings -> false
                it.key == Key.Menu || it.key == Key.Captions -> {
                    panel = !panel
                    screenPanel = false
                    true
                }
                panel || screenPanel || !controls -> false
                else -> playerView?.moveFocus(it.key) { subtitlesButton.requestFocus() } == true
            }
        },
    ) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    playerView = this
                    this.player = player
                    setShowSubtitleButton(true)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { shown -> controls = shown == View.VISIBLE })
                    isFocusable = true
                    isFocusableInTouchMode = true
                    post { focusPlayButton() }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (view != SubtitleView.OFF) SavedSubtitleText(
            player, maker, settings, entry.uniqueId, view,
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 48.dp).padding(bottom = if (controls) 96.dp else 20.dp),
        ) { playerView?.subtitleView?.visibility = if (it) View.INVISIBLE else View.VISIBLE }
        Column(Modifier.align(Alignment.TopStart).padding(24.dp).widthIn(max = 460.dp), Arrangement.spacedBy(8.dp)) {
            DownloadStatus(telegram, player, entry, controls, Modifier)
            if (!panel && !aiSettings) {
                if (settings.showReadingSteps) ReadingSteps(maker, entry.uniqueId) else ReadingNotice(maker, entry.uniqueId)
            }
        }
        if (!panel && !screenPanel) ReadingBadge(
            player, maker, entry.uniqueId, settings.showReadingBadge,
            // Below the Subtitles button while that is showing.
            Modifier.align(Alignment.TopEnd).padding(end = 24.dp, top = if (controls) 76.dp else 24.dp),
        )
        problem?.let { Text(it, Modifier.align(Alignment.TopCenter).padding(ScreenPadding)) }
        if (panel) SubtitlePanel(
            telegram, maker, settings, entry, player.duration, { player.currentPosition }, own, view, { view = it }, { panel = false }, { aiSettings = true }, Modifier.align(Alignment.CenterEnd),
        )
        else if (screenPanel) ScreenPanel(
            screen, zoom, barStatus,
            {
                if (screen.auto) screen.chooseAuto(false)
                chosenZoom = it
            },
            { screenPanel = false }, Modifier.align(Alignment.CenterEnd),
        )
        else if (controls && entry.isVideo) Row(
            Modifier.align(Alignment.TopEnd).padding(24.dp).onPreviewKeyEvent {
                val down = it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown
                if (down) playerView?.focusPlayButton()
                down
            },
            Arrangement.spacedBy(10.dp),
        ) {
            Pill("Screen", { screenPanel = true }, filled = true)
            Pill("Subtitles", { panel = true }, Modifier.focusRequester(subtitlesButton), filled = true)
        }
        // Otherwise the player's own controls take the remote away from an open panel, for example when the video ends.
        val covered = panel || screenPanel || aiSettings
        LaunchedEffect(playerView, covered) {
            val shown = playerView ?: return@LaunchedEffect
            shown.isFocusable = !covered
            shown.descendantFocusability = if (covered) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
            shown.useController = !covered
            if (!covered) shown.showController()
        }
        // Whatever had focus is gone once these close, and a remote needs something to act on.
        LaunchedEffect(controls, panel, screenPanel, aiSettings) {
            if (!panel && !screenPanel && !aiSettings && playerView?.hasFocus() == false) playerView?.focusPlayButton()
        }
        if (aiSettings) Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) { detectTapGestures {} },
        ) {
            Pill("Back to the movie", { aiSettings = false }, Modifier.padding(start = 48.dp, top = 20.dp))
            SettingsScreen(settings)
        }
    }
}

/** Without this the first button, which is the speed menu, would be the one that OK presses. */
private fun PlayerView.focusPlayButton() {
    if (findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus() != true) requestFocus()
}

/**
 * Arrow keys get stuck on one of the player's buttons when it's shown inside Compose, so this moves
 * between them. [onTop] runs when there is nothing further up.
 */
@OptIn(UnstableApi::class)
private fun PlayerView.moveFocus(key: Key, onTop: () -> Unit): Boolean {
    val current = findFocus() ?: return false
    val direction = when (key) {
        Key.DirectionUp -> View.FOCUS_UP
        Key.DirectionDown -> View.FOCUS_DOWN
        Key.DirectionLeft -> View.FOCUS_LEFT
        Key.DirectionRight -> View.FOCUS_RIGHT
        else -> return false
    }
    val sideways = key == Key.DirectionLeft || key == Key.DirectionRight
    if (sideways && current.id == androidx.media3.ui.R.id.exo_progress) return false // the time bar seeks
    showController() // keeps the controls up while they are in use
    val next = FocusFinder.getInstance().findNextFocus(this, current, direction)
    if (next != null && next !== current && next !== this) next.requestFocus(direction)
    else if (key == Key.DirectionUp) onTop()
    return true
}

/** Keeps the movie clear: only a problem is shown, and only for a few seconds. */
@Composable
private fun ReadingNotice(maker: SubtitleMaker, videoId: String) {
    val notice by maker.notice.collectAsStateWithLifecycle()
    // One from before this screen opened is old news.
    val old = remember { maker.notice.value }
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        shown = notice?.takeIf { it !== old && it.videoId == videoId }?.text
        delay(8_000)
        shown = null
    }
    shown?.let {
        Text(
            it, Modifier.background(Color(0xB3000000), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            color = Color.White, style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** What reading is doing now. A problem stays until Back is pressed, so that there is time to photograph it. */
@Composable
private fun ReadingSteps(maker: SubtitleMaker, videoId: String) {
    val state by maker.state.collectAsStateWithLifecycle()
    val step by maker.report.step.collectAsStateWithLifecycle()
    if (state.videoId != videoId) return
    val problem = state.problem
    var closed by remember(problem, state.running) { mutableStateOf(false) }
    val failed = problem != null && !closed
    BackHandler(failed) { closed = true }
    if (!failed && !state.running) return
    Text(
        listOfNotNull(
            "Chat TV ${BuildConfig.VERSION_NAME}, reading subtitles", step,
            if (failed) "PROBLEM: $problem\nPress Back to close this. More is under Subtitles, Reading report." else null,
        ).joinToString("\n"),
        Modifier.background(if (failed) Color(0xE6701020) else Color(0xB3000000), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        color = Color.White, style = MaterialTheme.typography.bodyMedium,
    )
}

/** A faint sign that subtitles are being read. It pulses slowly to show that the work is still going on. */
@Composable
private fun ReadingBadge(player: Player, maker: SubtitleMaker, videoId: String, show: Boolean, modifier: Modifier) {
    val state by maker.state.collectAsStateWithLifecycle()
    if (state.videoId != videoId) return
    if (!state.running || !show) return
    val opacity by rememberInfiniteTransition(label = "reading").animateFloat(
        0.25f, 0.55f, infiniteRepeatable(tween(1_200), RepeatMode.Reverse), label = "opacity",
    )
    val percent = if (player.duration > 0) (state.reachedMs * 100 / player.duration).coerceIn(0, 100) else 0
    Text(
        "CC  $percent%",
        modifier.graphicsLayer { alpha = opacity }.background(Color.Black, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        color = Color.White, fontSize = 12.sp,
    )
}

/** Has a solid background so that it covers the subtitle in the picture. */
@Composable
private fun SavedSubtitleText(
    player: Player, maker: SubtitleMaker, settings: AiSettings, videoId: String, view: SubtitleView, modifier: Modifier,
    /** Gets whether this text takes the place of the player's own subtitles, which would show below it. */
    onShown: (Boolean) -> Unit,
) {
    val state by maker.state.collectAsStateWithLifecycle()
    val cues by produceState(emptyList<Cue>(), state.revision, settings.language, view) {
        value = withContext(Dispatchers.IO) {
            if (view == SubtitleView.ORIGINAL) maker.original(videoId)?.cues.orEmpty() else maker.shown(videoId, settings.language)
        }
    }
    DisposableEffect(Unit) { onDispose { onShown(false) } }
    val text by produceState("", cues) {
        while (cues.isNotEmpty()) {
            val now = player.currentPosition
            val found = cues.binarySearch { it.startMs.compareTo(now) }
            val cue = cues.getOrNull(if (found >= 0) found else -found - 2)
            value = if (cue != null && now < cue.endMs) cue.text else ""
            val next = cues.getOrNull((if (found >= 0) found else -found - 2) + 1)
            onShown(value.isNotEmpty() || next != null && next.startMs - now < 500)
            delay(80)
        }
        value = ""
        onShown(false)
    }
    if (text.isNotEmpty()) Text(
        text, modifier.background(Color(0xE6000000), RoundedCornerShape(6.dp)).padding(horizontal = 18.dp, vertical = 8.dp),
        color = Color.White, textAlign = TextAlign.Center, fontSize = 22.sp, lineHeight = 29.sp,
    )
}
