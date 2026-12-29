package com.telegramtv.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.ai.AiSettings
import com.telegramtv.subtitles.Exchange
import com.telegramtv.subtitles.OwnSubtitles
import com.telegramtv.subtitles.Reader
import com.telegramtv.subtitles.SavedSubtitles
import com.telegramtv.subtitles.Srt
import com.telegramtv.subtitles.SubtitleMaker
import com.telegramtv.subtitles.languageOf
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import com.telegramtv.telegram.savedSubtitleFiles
import com.telegramtv.telegram.sendTextToSavedMessages
import com.telegramtv.telegram.sendToSavedMessages
import androidx.compose.foundation.focusable
import androidx.compose.ui.unit.sp
import com.telegramtv.telegram.downloadBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class SubtitleView(val label: String) { TRANSLATED("Translated"), ORIGINAL("Original"), OFF("Off") }

private enum class Page { MAIN, TARGET, READ, READ_AGAIN, SAVED, REPORT }

@Composable
fun SubtitlePanel(
    telegram: Telegram, maker: SubtitleMaker, settings: AiSettings, entry: MediaEntry, durationMs: Long, positionMs: () -> Long, own: List<OwnSubtitles>,
    view: SubtitleView, onView: (SubtitleView) -> Unit, onClose: () -> Unit, onSettings: () -> Unit, modifier: Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by maker.state.collectAsStateWithLifecycle()
    val language = settings.language
    var page by remember { mutableStateOf(Page.MAIN) }
    var reader by remember { mutableStateOf(Reader.PHONE) }
    /** Set while languages are being chosen for a live translation. */
    var startNext by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var nextPart by remember { mutableIntStateOf(0) }
    var savedFiles by remember { mutableStateOf(emptyList<MediaEntry>()) }
    val original by produceState<SavedSubtitles?>(null, state.revision) {
        value = withContext(Dispatchers.IO) { maker.original(entry.uniqueId) }
    }
    val cues = original?.cues.orEmpty()
    val film = remember(cues, settings.filmLanguage) { languageOf(cues, settings.filmLanguage) }
    val running = state.running && state.videoId == entry.uniqueId
    val fileName = entry.title.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{M}\\p{N} ()-]"), " ").trim().take(80).ifEmpty { "subtitles" } + ".srt"
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    fun load(text: String) {
        scope.launch {
            message = when (val result = withContext(Dispatchers.IO) { maker.import(entry.uniqueId, language, text) }) {
                is Exchange.Result.Matched -> {
                    onView(SubtitleView.TRANSLATED)
                    "Added ${result.changed} translated lines." +
                        if (result.untranslated > 0) " ${result.untranslated} still show the original text." else " All lines are translated."
                }
                is Exchange.Result.Separate -> {
                    onView(SubtitleView.TRANSLATED)
                    "Added ${result.cues.size} subtitles with their own timings."
                }
                is Exchange.Result.Rejected -> result.reason
            }
        }
    }

    fun <T> attempt(block: suspend () -> T) = scope.launch {
        try {
            block()
        } catch (e: TdException) {
            message = "Telegram error: ${e.message}"
        } catch (e: IOException) {
            message = "That file couldn't be used. ${e.message.orEmpty()}"
        }
    }

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri: Uri? ->
        if (uri != null) attempt {
            withContext(Dispatchers.IO) {
                (context.contentResolver.openOutputStream(uri) ?: throw IOException()).use { it.write(Srt.format(cues).toByteArray()) }
            }
            message = "Saved ${cues.size} subtitles."
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) attempt {
            load(withContext(Dispatchers.IO) {
                val bytes = (context.contentResolver.openInputStream(uri) ?: throw IOException()).use { it.readBytes() }
                if (bytes.size > MAX_IMPORT) throw IOException("It's too large to be a subtitle file.")
                Exchange.decode(bytes)
            })
        }
    }
    fun withPicker(open: () -> Unit) = try {
        open()
    } catch (e: ActivityNotFoundException) {
        message = "This device has no file picker. Use Saved Messages instead."
    }

    /** Reads from just before the current scene, or from the start when the movie is nearly over. */
    fun start(reader: Reader, own: OwnSubtitles? = null) {
        val at = positionMs() - 5_000
        maker.start(entry, reader, if (at < 60_000 || durationMs > 0 && at > durationMs - 120_000) 0 else at, own)
    }

    /** The movie's own track that is offered, first the one the player shows. */
    var pick by remember { mutableIntStateOf(0) }
    val track = own.sortedByDescending { it.selected }.let { it.getOrNull(pick % maxOf(it.size, 1)) }
    var fromPicture by remember { mutableStateOf(false) }
    /** The track that the next translation uses, or null for the text in the picture. */
    var chosen by remember { mutableStateOf<OwnSubtitles?>(null) }

    val savedTrack = remember(state.revision, state.running) { maker.ownTrack(entry.uniqueId) }
    /** What the saved text is from. A movie with subtitles of its own never needs its picture read, unless the user says so. */
    fun usual(): OwnSubtitles? = when {
        fromPicture -> null
        savedTrack != null -> own.find { it.index == savedTrack } ?: OwnSubtitles(savedTrack, null, "track ${savedTrack + 1}", false)
        else -> track
    }

    fun translateNow(from: OwnSubtitles?) {
        chosen = from
        if (language == (if (from != null) from.language else film)) {
            startNext = true
            page = Page.TARGET
        } else {
            start(Reader.PHONE_AND_AI, from)
            onView(SubtitleView.TRANSLATED)
        }
    }

    val first = remember { FocusRequester() }
    LaunchedEffect(page) { first.requestFocus() }
    Column(
        modifier.width(380.dp).fillMaxHeight().background(Color(0xF20A1B52)).verticalScroll(rememberScrollState()).padding(20.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        val wide = Modifier.fillMaxWidth()
        Pill(if (page == Page.MAIN) "Close" else "Back", { startNext = false; if (page == Page.MAIN) onClose() else page = Page.MAIN }, Modifier.focusRequester(first))
        when (page) {
            Page.TARGET -> {
                if (language == (chosen?.language ?: film)) Text("The subtitles are already in $language, so choose a different language.")
                LanguageChoice("Which language do you WANT to read?", language, {
                    settings.chooseLanguage(it)
                    page = Page.MAIN
                    if (startNext) {
                        startNext = false
                        start(Reader.PHONE_AND_AI, chosen)
                        onView(SubtitleView.TRANSLATED)
                    }
                }, anyLanguage = true)
            }
            // Asked every time, because reading in the wrong language gives nonsense.
            Page.READ, Page.READ_AGAIN -> {
                if (page == Page.READ_AGAIN) Text("This replaces the subtitles and translations saved for this movie.")
                LanguageChoice("Which language do you SEE in the movie now?", film, {
                    if (page == Page.READ_AGAIN) maker.deleteAll(entry.uniqueId)
                    settings.chooseFilmLanguage(it)
                    if (reader == Reader.PHONE_AND_AI) {
                        chosen = null
                        startNext = true
                        page = Page.TARGET
                    } else {
                        start(reader)
                        page = Page.MAIN
                    }
                })
            }
            Page.SAVED -> {
                Text("Subtitle files in Saved Messages", style = MaterialTheme.typography.titleMedium)
                if (savedFiles.isEmpty()) Text("No .srt files were found there.", color = quiet)
                savedFiles.forEach { file ->
                    Pill(file.title, {
                        page = Page.MAIN
                        attempt { load(Exchange.decode(telegram.downloadBytes(file, MAX_IMPORT))) }
                    }, wide)
                }
            }
            Page.REPORT -> {
                val report by maker.report.text.collectAsStateWithLifecycle()
                message?.let { CopyableText(it) }
                Pill("Send to my Saved Messages", {
                    attempt {
                        telegram.sendTextToSavedMessages(report.take(4000))
                        message = "Sent. Open Telegram on your phone, then Saved Messages."
                    }
                }, wide)
                if (!state.running) Pill("Test this device", { attempt { maker.testDevice() } }, wide)
                // Pieces that can have focus, because a remote scrolls no other way.
                report.lines().chunked(4).forEach { part ->
                    Text(part.joinToString("\n"), wide.focusable(), fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
            Page.MAIN -> {
                message?.let { CopyableText(it) }
                val better = state.replacement.takeIf { state.videoId == entry.uniqueId }
                if (better != null) {
                    Text("${settings.provider.label} no longer offers the chosen model, and recommends $better.")
                    Pill("Use $better and translate again", {
                        settings.setModel(settings.provider, better)
                        translateNow(usual())
                    }, wide, filled = true)
                }
                // Also while the picture is being read, because that is the wrong way for such a movie.
                if (track != null && !(running && savedTrack != null)) {
                    Pill("Translate this movie's ${track.name} subtitles" + if (track.language == language) "" else " to $language", {
                        track.language?.let(settings::chooseFilmLanguage)
                        translateNow(track)
                    }, wide, filled = true)
                    Pill("Get their text only, free", {
                        track.language?.let(settings::chooseFilmLanguage)
                        start(Reader.PHONE, track)
                    }, wide)
                    if (own.size > 1) Pill("Use another track (${own.size} in this movie)", { pick++ }, wide)
                }
                val model = remember(settings.provider, settings.version) { settings.model(settings.provider) }
                val ready = remember(settings.provider, settings.version) { settings.key(settings.provider) != null } && model != null
                Pill(if (ready) "AI settings: ${settings.provider.label}" else "AI settings: add your API key", onSettings, wide)
                Text("Show", style = MaterialTheme.typography.titleMedium)
                SubtitleView.entries.forEach { Pill(it.label, { onView(it) }, wide, filled = it == view) }

                Text("1. Read the subtitles", style = MaterialTheme.typography.titleMedium)
                if (running) {
                    val percent = if (durationMs > 0) (state.reachedMs * 100 / durationMs).coerceIn(0, 100) else 0
                    Text("Reading: $percent% done, ${cues.size} lines found. Keep the app open.")
                    val step by maker.report.step.collectAsStateWithLifecycle()
                    Text(step, color = quiet)
                    state.problem?.let { CopyableText(it) }
                    Pill("Stop", maker::stop, wide)
                } else {
                    if (state.videoId == entry.uniqueId) state.problem?.let { CopyableText(it) }
                    if (own.isNotEmpty() && !fromPicture) {
                        if (cues.isNotEmpty()) Text("${cues.size} lines are saved.", color = quiet)
                        Text("This movie has its own subtitles, so use the buttons at the top.")
                    } else if (original?.complete == true) Text("${cues.size} lines are read and saved, from minute ${cues.firstOrNull()?.let { it.startMs / 60_000 } ?: 0} to the end.")
                    else {
                        if (cues.isNotEmpty()) Text("${cues.size} lines are saved. Reading continues from the scene you are watching.", color = quiet)
                        Pill("Live translation: read here, translate with AI", {
                            reader = Reader.PHONE_AND_AI
                            if (cues.isEmpty()) page = Page.READ else translateNow(null)
                        }, wide)
                        Pill("AI reads the pictures too (costs more)", { start(Reader.AI); onView(SubtitleView.TRANSLATED) }, wide)
                        if (cues.isEmpty()) Pill("Read here only, free", { reader = Reader.PHONE; page = Page.READ }, wide)
                        else Pill("Continue reading $film, free", { start(Reader.PHONE) }, wide)
                    }
                    if (original != null && (own.isEmpty() || fromPicture)) Pill("Read again in another language", { reader = Reader.PHONE; page = Page.READ_AGAIN }, wide)
                }

                Pill(
                    if (settings.showReadingBadge) "Hide the icon while reading" else "Show an icon while reading",
                    { settings.chooseReadingBadge(!settings.showReadingBadge) }, wide,
                )

                Pill(
                    if (settings.showReadingSteps) "Hide the reading steps on screen" else "Show the reading steps on screen",
                    { settings.chooseReadingSteps(!settings.showReadingSteps) }, wide,
                )
                Pill("Reading report", { message = null; page = Page.REPORT }, wide)

                Text("2. Translate", style = MaterialTheme.typography.titleMedium)
                Pill("Translate into: $language", { page = Page.TARGET }, wide)
                if (cues.isNotEmpty()) {
                    if (!running) Pill("Translate ${usual()?.name ?: film} to $language with AI", { translateNow(usual()) }, wide)
                    Text("Or use any free AI chat: copy each part into it, then copy its answer and paste it here.", color = quiet)
                    val parts = Exchange.parts(cues)
                    val part = nextPart % parts
                    Pill("Copy part ${part + 1} of $parts", {
                        clipboard(context).setPrimaryClip(ClipData.newPlainText("Subtitles", Exchange.part(cues, part, language)))
                        message = "Part ${part + 1} of $parts is copied, with instructions for the AI."
                        nextPart = part + 1
                    }, wide)
                }
                Pill("Paste translation", {
                    val text = copiedText(context)
                    if (text.isNullOrBlank()) message = "Nothing is copied yet." else load(text)
                }, wide)

                if (own.isNotEmpty() && !fromPicture && !running) Pill("Not for this movie: read text in the picture", { fromPicture = true }, wide)

                Text("Files", style = MaterialTheme.typography.titleMedium)
                if (cues.isNotEmpty()) {
                    Pill("Export .srt file", { withPicker { saveFile.launch(fileName) } }, wide)
                    Pill("Send .srt to Saved Messages", {
                        attempt {
                            val file = withContext(Dispatchers.IO) {
                                File(context.cacheDir, "export").apply { mkdirs() }.resolve(fileName).apply { writeText(Srt.format(cues)) }
                            }
                            telegram.sendToSavedMessages(file, Exchange.prompt(language).trim())
                            message = "Sent to your Saved Messages, with instructions for the AI."
                        }
                    }, wide)
                }
                Pill("Import .srt file", { withPicker { openFile.launch(arrayOf("*/*")) } }, wide)
                Pill("Import from Saved Messages", {
                    attempt {
                        savedFiles = telegram.savedSubtitleFiles()
                        page = Page.SAVED
                    }
                }, wide)
                if (cues.isNotEmpty() && !running) {
                    var sure by remember { mutableStateOf(false) }
                    Pill(if (sure) "Tap again to delete everything" else "Delete this movie's subtitles", {
                        if (sure) maker.deleteAll(entry.uniqueId)
                        sure = !sure
                    }, wide)
                }
            }
        }
    }
}

private const val MAX_IMPORT = 5 * 1024 * 1024
private fun clipboard(context: Context) = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
