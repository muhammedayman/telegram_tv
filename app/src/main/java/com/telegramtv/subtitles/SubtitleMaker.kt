package com.telegramtv.subtitles

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodecList
import android.util.Base64
import android.util.Log
import com.telegramtv.ai.AiClient
import com.telegramtv.ai.AiException
import com.telegramtv.ai.AiSettings
import com.telegramtv.ai.Line
import com.telegramtv.player.MovieSource
import com.telegramtv.player.TelegramMediaSource
import com.telegramtv.telegram.MediaEntry
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.sendTextToSavedMessages
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** [PHONE_AND_AI] reads on the device and sends only the text to the AI, which costs far less than pictures. */
enum class Reader { AI, PHONE, PHONE_AND_AI }

/** [revision] rises whenever saved subtitles change. */
data class MakerState(
    val videoId: String = "", val running: Boolean = false, val reachedMs: Long = 0,
    val problem: String? = null, val revision: Int = 0,
    /** The AI model to use instead, if the chosen one is no longer offered. */
    val replacement: String? = null,
)

/** Something to tell the viewer for a moment. Each one counts as new, even with the same [text]. */
class Notice(val videoId: String, val text: String)

/**
 * Makes subtitles for one video at a time, saving after every batch. Original text and translations
 * are saved separately and line up entry by entry, so another language never needs a new scan.
 */
class SubtitleMaker(
    private val telegram: Telegram, private val store: SubtitleStore, private val settings: AiSettings, private val files: File,
    private val assets: AssetManager, val report: ReadingReport,
    private val movie: (MediaEntry) -> MovieSource = { TelegramMediaSource(telegram, it.fileId, it.size, report::waiting) },
    /** Replaces the AI in tests. */
    private val translator: (suspend (List<String>, String) -> List<Line>)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var source: MovieSource? = null
    private class Request(val video: MediaEntry, val reader: Reader, val atMs: Long, val own: OwnSubtitles?)
    private var current: Request? = null
    /** Set once the player turned out to need the hardware decoder for itself. */
    @Volatile private var softwareOnly = false
    /** Where the viewer is, so that those lines are translated first. */
    @Volatile private var watchingMs = 0L
    /** How far the current scan of the picture has come, or null while there is none. */
    @Volatile private var scannedMs: Long? = null
    /** Set while reading the part before the scene where reading started. */
    @Volatile private var fillingStart = false
    private var startedAt = 0L
    private var tested = false
    private val _state = MutableStateFlow(MakerState())
    val state: StateFlow<MakerState> = _state
    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice
    private val sentAt = HashMap<String, Long>()

    /** The text of the movie's own track, if that was used last, and otherwise what was read from the picture. */
    private fun source(videoId: String) = store.sources(videoId).firstOrNull { it.startsWith(OWN) } ?: SOURCE

    /** Which of the movie's own subtitle tracks the saved text is from, or null if it's from the picture. */
    fun ownTrack(videoId: String): Int? = source(videoId).takeIf { it.startsWith(OWN) }?.removePrefix(OWN)?.toIntOrNull()

    /** A finished reading without any lines doesn't count, or the movie could never be read again. */
    fun original(videoId: String): SavedSubtitles? =
        store.load(videoId, source(videoId), SubtitleStore.ORIGINAL)?.takeUnless { it.complete && it.cues.isEmpty() }

    /** The language in the picture: judged by what was already read, otherwise the one the user chose. */
    fun filmLanguage(videoId: String) = languageOf(original(videoId)?.cues.orEmpty(), settings.filmLanguage)

    fun hasTranslation(videoId: String, language: String) =
        store.load(videoId, IMPORTED, code(language)) != null || store.load(videoId, source(videoId), code(language)) != null

    /** What to display: translated entries, with the original text wherever a translation is missing. */
    fun shown(videoId: String, language: String): List<Cue> {
        store.load(videoId, IMPORTED, code(language))?.let { return it.cues }
        val translated = store.load(videoId, source(videoId), code(language))?.cues.orEmpty().associateBy { it.startMs }
        return original(videoId)?.cues.orEmpty().map { translated[it.startMs] ?: it }
    }

    fun import(videoId: String, language: String, text: String): Exchange.Result {
        val saved = original(videoId)
        val result = Exchange.import(saved?.cues.orEmpty(), store.load(videoId, source(videoId), code(language))?.cues.orEmpty(), text)
        when (result) {
            is Exchange.Result.Matched -> {
                store.delete(videoId, IMPORTED, code(language))
                store.save(videoId, source(videoId), code(language), result.cues, saved?.complete == true)
            }
            is Exchange.Result.Separate -> store.save(videoId, IMPORTED, code(language), result.cues, true)
            is Exchange.Result.Rejected -> return result
        }
        _state.update { it.copy(revision = it.revision + 1) }
        return result
    }

    fun deleteAll(videoId: String) {
        stop()
        store.delete(videoId)
        _state.update { it.copy(reachedMs = 0, problem = null, revision = it.revision + 1) }
    }

    /**
     * With [Reader.AI] this also translates, including lines the phone has already read. Reading starts
     * at [atMs], where the user is watching, because that part is downloaded and needed first. With [own]
     * the text comes from that track of the movie file, and otherwise from the picture.
     */
    @Synchronized
    fun start(video: MediaEntry, reader: Reader, atMs: Long = 0, own: OwnSubtitles? = null) {
        stop()
        current = Request(video, reader, atMs, own)
        watchingMs = atMs
        startedAt = System.currentTimeMillis()
        _state.update { MakerState(video.uniqueId, running = true, revision = it.revision + 1) }
        val media = movie(video)
        source = media
        val language = settings.language
        job = scope.launch {
            val problem = try {
                val id = video.uniqueId
                store.sources(id).filter { it.startsWith(OWN) && it != "$OWN${own?.index}" }.forEach { store.deleteSource(id, it) }
                if (own != null && ownTrack(id) == null) store.save(id, "$OWN${own.index}", SubtitleStore.ORIGINAL, emptyList(), false)
                val film = if (own != null) own.language else filmLanguage(id)
                report.begin()
                report.fact("Way", "${if (own != null) "Subtitle track ${own.index + 1} of the movie" else "Picture"}, $reader, from $film${if (reader == Reader.PHONE) "" else " to $language"}, movie ${video.size shr 20} MB")
                if (reader != Reader.PHONE && translator == null) ai() // says at once what is missing
                if (reader != Reader.PHONE && film == language) {
                    throw AiException("The subtitles are already in $language. Choose another language under Translate into.")
                }
                val scanned = original(video.uniqueId)?.complete == true
                if (!scanned && !hasSpace(video)) telegram.deleteOtherMedia(video.fileId)
                if (own != null) {
                    if (!scanned) readOwn(id, media, language.takeIf { reader != Reader.PHONE }, atMs, own)
                    else if (reader != Reader.PHONE) readWithAi(id, language, media, atMs)
                } else when (reader) {
                    Reader.AI -> readWithAi(video.uniqueId, language, media, atMs)
                    Reader.PHONE -> if (!scanned) readOnPhone(video.uniqueId, media, null, atMs)
                    Reader.PHONE_AND_AI ->
                        if (scanned) readWithAi(video.uniqueId, language, media, atMs) else readOnPhone(video.uniqueId, media, language, atMs)
                }
                _state.value.problem
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                Log.w("SubtitleMaker", "AI failed: ${e.message}")
                report.failed(e)
                if (e.replacement != null) _state.update { it.copy(replacement = e.replacement) }
                e.message
            } catch (e: IOException) {
                report.failed(e)
                e.message ?: "The video couldn't be read."
            } catch (e: LinkageError) {
                report.failed(e)
                "A part of the app doesn't work on this device: ${e.message}"
            } catch (e: OutOfMemoryError) {
                report.failed(e)
                "This device ran out of memory."
            } catch (e: RuntimeException) { // MediaCodec and MediaExtractor report failures this way
                report.failed(e)
                "This device can't go through this video: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                media.close()
                scannedMs = null
            }
            report.end(problem)
            _state.update { it.copy(running = false, problem = problem, revision = it.revision + 1) }
            if (problem != null) sendReport(video.uniqueId, problem)
        }
    }

    /** Sends the whole report to the user's own Saved Messages, but not the same problem again and again. */
    private fun sendReport(videoId: String, problem: String) {
        synchronized(sentAt) {
            val key = videoId + problem.takeLast(60)
            val now = System.currentTimeMillis()
            if (now - (sentAt[key] ?: 0) < 600_000) {
                _notice.value = Notice(videoId, "Subtitles: ${problem.take(140)}")
                return
            }
            sentAt[key] = now
        }
        val text = report.text.value.take(4000)
        scope.launch {
            val sent = try {
                telegram.sendTextToSavedMessages(text)
                true
            } catch (e: TdException) {
                false
            }
            _notice.value = Notice(
                videoId, "Subtitles: ${problem.take(140)}\n" + if (sent) "The full report is in your Saved Messages." else "Open Subtitles to see more.",
            )
        }
    }

    /** Checks the two parts that differ most between devices, without needing a movie. */
    suspend fun testDevice() {
        suspend fun check(name: String, block: suspend () -> String) = try {
            report.fact(name, block())
        } catch (e: IOException) {
            report.fact(name, "FAILED: ${e.message} ${e.cause?.message.orEmpty()}")
        } catch (e: RuntimeException) {
            if (e is CancellationException) throw e
            report.fact(name, "FAILED: $e")
        } catch (e: LinkageError) {
            report.fact(name, "FAILED: $e")
        }
        check("Text reader test") {
            PhoneReader.open(assets, File(files, "tesseract"), "English").use { reader ->
                val picture = Bitmap.createBitmap(640, 160, Bitmap.Config.ARGB_8888)
                Canvas(picture).drawText("HELLO 123", 60f, 100f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 70f })
                val pixels = IntArray(640 * 160).also { picture.getPixels(it, 0, 640, 0, 0, 640, 160) }
                val text = reader.read(Strip(640, 160, ByteArray(pixels.size) { (pixels[it] and 0xFF).toByte() }))
                if (text == "HELLO 123") "works" else "read '$text' and not 'HELLO 123', ${reader.confidence}% sure"
            }
        }
        check("Picture test") {
            withContext(Dispatchers.IO) {
                FrameReader().use { frames ->
                    val canvas = frames.surface.lockCanvas(null)
                    canvas.drawColor(Color.WHITE)
                    frames.surface.unlockCanvasAndPost(canvas)
                    if (!frames.next()) "FAILED: no picture arrived"
                    else frames.strip(16, 16).pixels.maxOf { it.toInt() and 0xFF }.let { if (it > 200) "works" else "too dark, $it" }
                }
            }
        }
        check("Decoders") {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { info -> !info.isEncoder && info.supportedTypes.any { it.equals("video/avc", true) || it.equals("video/hevc", true) } }
                .joinToString { it.name }
        }
        report.event("Device test finished")
    }

    /** Whether the rest of the video fits, not counting what is already downloaded. */
    private suspend fun hasSpace(video: MediaEntry): Boolean = try {
        files.usableSpace > video.size - telegram.send(TdApi.GetFile(video.fileId)).local.downloadedSize + SPARE_BYTES
    } catch (e: TdException) {
        true // reading reports a clearer problem
    }

    /** A TV often can't hold a whole film, so this reads as far as the storage allows. */
    private fun checkSpace() {
        if (files.usableSpace > SPARE_BYTES) return
        current?.let { telegram.stopDownload(it.video.fileId) }
        throw IOException("This device's storage is full. Everything read so far is saved. Free some space, then continue reading.")
    }

    /** Frees the hardware decoder for the player, and goes on with a slower one. False if that can't help. */
    @Synchronized
    fun giveUpDecoder(): Boolean {
        val now = current ?: return false
        if (now.own != null || softwareOnly || !_state.value.running) return false
        softwareOnly = true
        report.event("The player needs the hardware decoder")
        start(now.video, now.reader, now.atMs)
        return true
    }

    /** Call often with where the viewer is. Reading skips ahead when it's far behind, or the text would never be in time. */
    @Synchronized
    fun watching(videoId: String, ms: Long) {
        val now = current ?: return
        if (now.video.uniqueId != videoId) return
        watchingMs = ms
        val scanned = scannedMs ?: return
        if (!_state.value.running || System.currentTimeMillis() - startedAt < 45_000 || fillingStart || ms < scanned + 45_000) return
        report.event("Reading was behind, so it goes on from the scene being watched")
        start(now.video, now.reader, ms + 5_000, now.own)
    }

    @Synchronized
    fun stop() {
        source?.stop()
        source = null
        if (_state.value.running) report.end(null)
        job?.cancel()
        job = null
        _state.update { it.copy(running = false) }
    }

    /** Also translates into [language] along the way, unless it's null. */
    private suspend fun readOnPhone(videoId: String, media: MovieSource, language: String?, atMs: Long) = coroutineScope {
        val film = filmLanguage(videoId)
        val originals = withoutWrongEnd(original(videoId)?.cues.orEmpty(), film).toMutableList()
        val reading = AtomicBoolean(true)
        fun lines() = synchronized(originals) { originals.toList() }
        val translating = language?.let {
            // Beside the reading, because an answer can take long.
            launch { translate(videoId, it, ::lines, reading::get) }
        }
        if (!tested) {
            report.doing("Step 1 of 5: testing this device")
            testDevice()
            tested = true
        }
        report.doing("Step 2 of 5: starting the $film text reader")
        PhoneReader.open(assets, File(files, "tesseract"), film).use { reader ->
            var read = 0
            var unclear = 0
            scanAll(media, lines(), atMs, picture(media, 1280, {
                val text = reader.read(it.strip)
                if (text.isBlank()) unclear++ else read++
                report.fact("Text pictures", "$read read, $unclear unclear, last one ${reader.confidence}% sure")
                if (text.isNotBlank()) {
                    report.fact("Last text", text.replace('\n', ' ').take(60))
                    synchronized(originals) { addLine(originals, null, it.startMs, it.endMs, Line(text, "")) }
                    // At once, because the line may be needed on screen now.
                    save(videoId, lines(), false)
                }
            })) { checkSpace() }
        }
        if (originals.isEmpty()) throw IOException(NOTHING_FOUND)
        save(videoId, lines(), true)
        reading.set(false)
        if (translating?.isActive == true) report.doing("Translating the rest")
        translating?.join()
    }

    private fun picture(
        media: MovieSource, width: Int, onFound: suspend (SubtitlePicture) -> Unit,
    ): suspend (Long, Long, suspend (Long) -> Unit) -> Unit = { from, until, onProgress ->
        BurnedInScanner(media, width, softwareOnly, report = report).scan(from, onProgress, onFound, until)
    }

    /** Takes the text from the movie file. Also translates into [language] along the way, unless it's null. */
    private suspend fun readOwn(videoId: String, media: MovieSource, language: String?, atMs: Long, own: OwnSubtitles) = coroutineScope {
        val originals = original(videoId)?.cues.orEmpty().toMutableList()
        val reading = AtomicBoolean(true)
        fun lines() = synchronized(originals) { originals.toList() }
        val translating = language?.let { launch { translate(videoId, it, ::lines, reading::get) } }
        report.doing("Taking the ${own.name} subtitles from the movie file")
        var savedAt = 0L
        var changed = false
        val scan: suspend (Long, Long, suspend (Long) -> Unit) -> Unit = { from, until, onProgress ->
            EmbeddedSubtitles(media, own.index).scan(from, until, onProgress) {
                synchronized(originals) { addExact(originals, it) }
                changed = true
                report.fact("Last text", it.text.replace('\n', ' ').take(60))
            }
        }
        scanAll(media, lines(), atMs, scan) {
            report.fact("Reached", "%d:%02d:%02d".format(it / 3_600_000, it / 60_000 % 60, it / 1000 % 60))
            val now = System.currentTimeMillis()
            if (now - savedAt < 1_000) return@scanAll
            savedAt = now
            checkSpace()
            if (changed) save(videoId, lines(), false)
            changed = false
        }
        if (originals.isEmpty()) throw IOException("This subtitle track of the movie has no text.")
        save(videoId, lines(), true)
        reading.set(false)
        if (translating?.isActive == true) report.doing("Translating the rest")
        translating?.join()
    }

    /** Reads from the scene at [atMs] to the end, then what comes before it. */
    private suspend fun scanAll(
        media: MovieSource, known: List<Cue>, atMs: Long, scan: suspend (Long, Long, suspend (Long) -> Unit) -> Unit, onProgress: suspend (Long) -> Unit,
    ) {
        suspend fun scan(from: Long, until: Long) {
            scannedMs = from
            scan(from, until) {
                scannedMs = it
                reached(it)
                onProgress(it)
            }
            media.failure?.let { throw it }
        }
        fillingStart = false
        scan(readFrom(known, atMs), Long.MAX_VALUE)
        val start = readFrom(known, 0)
        if (start >= atMs) return
        fillingStart = true
        report.event("Reached the end. Now reading the part before minute ${atMs / 60_000}")
        scan(start, atMs)
    }

    /** Keeps translating what [lines] returns until everything is done. */
    private suspend fun translate(videoId: String, language: String, lines: () -> List<Cue>, reading: () -> Boolean) {
        val start = lines()
        val known = start.map { it.startMs }.toSet()
        val live = LiveTranslation(store.load(videoId, source(videoId), code(language))?.cues.orEmpty().filter { it.startMs in known }) { texts ->
            translator?.invoke(texts, language) ?: ai().let { (client, model) -> client.translate(model, texts, language) }
        }
        fun save(now: List<Cue>, complete: Boolean) {
            val done = live.translated(now)
            store.save(videoId, source(videoId), code(language), done, complete && done.size == now.size)
            report.fact("Translated", "${done.size} of ${now.size} lines")
            _state.update { it.copy(revision = it.revision + 1) }
        }
        while (true) {
            val still = reading() // asked first, so that no line can be missed
            val now = lines()
            if (!still && live.missing(now) == 0) return save(now, true)
            if (live.update(now, watchingMs, !still)) {
                save(now, false)
                live.problem?.let { report.event("Translation failed: $it") }
                _state.update { state ->
                    state.copy(replacement = live.replacement, problem = live.problem?.let { "Translating failed. $it" + if (live.stopped) "" else " Trying again soon." })
                }
            }
            if (!still && (live.stopped || live.failures >= 10)) {
                throw AiException("Not everything was translated. ${live.problem}", replacement = live.replacement)
            }
            delay(300)
        }
    }

    private suspend fun readWithAi(videoId: String, language: String, media: MovieSource, atMs: Long) {
        val before = original(videoId)
        val originals = before?.cues.orEmpty().toMutableList()
        // Lines that were already read, by the phone or for another language.
        if (originals.isNotEmpty()) {
            report.doing("Translating the lines that are already read")
            translate(videoId, language, { originals }, { false })
        }
        if (before?.complete == true) return

        val (client, model) = ai()
        val done = store.load(videoId, source(videoId), code(language))?.cues.orEmpty().associateBy { it.startMs }
        val translated = originals.map { done[it.startMs] ?: it }.toMutableList()
        val waiting = mutableListOf<SubtitlePicture>()
        suspend fun read() {
            if (waiting.isEmpty()) return
            val lines = client.read(model, waiting.map { Base64.encodeToString(it.strip.jpeg(), Base64.NO_WRAP) }, language)
            waiting.forEachIndexed { i, it -> addLine(originals, translated, it.startMs, it.endMs, lines[i]) }
            waiting.clear()
            save(videoId, originals, false, language, translated)
        }
        scanAll(media, originals.toList(), atMs, picture(media, 768, {
            waiting += it
            if (waiting.size >= 10) read()
        })) {
            checkSpace()
            // Don't leave a few early lines waiting for a full batch in a quiet scene.
            if (waiting.isNotEmpty() && (it - waiting.first().startMs > 60_000 || it < waiting.first().startMs)) read()
        }
        read()
        if (originals.isEmpty()) throw IOException(NOTHING_FOUND)
        save(videoId, originals, true, language, translated)
    }

    private fun ai(): Pair<AiClient, String> {
        val client = settings.client()
        val model = settings.model(settings.provider)
        if (client == null || model == null) throw AiException("Open AI settings, then add an API key and choose a model first.")
        return client to model
    }

    private fun reached(ms: Long) {
        if (ms / 5_000 != _state.value.reachedMs / 5_000) _state.update { it.copy(reachedMs = ms) }
    }

    private fun save(
        videoId: String, originals: List<Cue>, complete: Boolean, language: String? = null, translated: List<Cue> = emptyList(),
    ) {
        store.save(videoId, source(videoId), SubtitleStore.ORIGINAL, originals, complete)
        if (language != null) store.save(videoId, source(videoId), code(language), translated, complete && translated.size == originals.size)
        _state.update { it.copy(revision = it.revision + 1) }
    }

    companion object {
        private const val NOTHING_FOUND = "No subtitles were found in the picture. This movie may not have any burned into it."
        private const val OWN = "own-"
        private const val SOURCE = "burned-in"
        private const val IMPORTED = "imported"
        private const val SPARE_BYTES = 200L * 1024 * 1024
        internal fun code(language: String) =
            language.trim().lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").ifEmpty { "unknown" }
    }
}

/** Where to read from for someone who is at [atMs]: right there, or after the lines that are already read from there on. */
internal fun readFrom(cues: List<Cue>, atMs: Long): Long {
    var from = atMs
    for (cue in cues) if (cue.endMs > from) {
        if (cue.startMs > from + 60_000) break
        from = cue.endMs
    }
    return from
}

/** Puts a subtitle in its place, without empty ones and ones that are there already, and joins one that was found in two pieces. */
internal fun addLine(originals: MutableList<Cue>, translated: MutableList<Cue>?, startMs: Long, endMs: Long, line: Line) {
    if (line.original.isBlank()) return
    val at = originals.indexOfLast { it.startMs <= startMs } + 1
    val last = originals.getOrNull(at - 1)
    if (last != null && startMs - last.endMs < 1_000 && similar(last.text, line.original)) {
        val end = maxOf(last.endMs, endMs)
        originals[at - 1] = last.copy(endMs = end)
        if (translated != null) translated[at - 1] = translated[at - 1].copy(endMs = end)
        return
    }
    val covered = listOfNotNull(last, originals.getOrNull(at)).any {
        minOf(it.endMs, endMs) - maxOf(it.startMs, startMs) > minOf(it.endMs - it.startMs, endMs - startMs) / 2
    }
    if (covered || last?.startMs == startMs) return
    originals.add(at, Cue(startMs, endMs, line.original))
    translated?.add(at, Cue(startMs, endMs, line.translation.ifBlank { line.original }))
}
