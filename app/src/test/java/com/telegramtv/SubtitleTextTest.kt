package com.telegramtv

import com.telegramtv.ai.Line
import com.telegramtv.player.DownloadMeter
import com.telegramtv.player.secondsToStart
import com.telegramtv.subtitles.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SubtitleTextTest {
    private val originals = (0 until 130).map { Cue(it * 3000L, it * 3000L + 2000, "line $it") }

    @Test fun aPartTranslatedInAChatGoesBackInPlace() {
        assertEquals(2, Exchange.parts(originals))
        val part = Exchange.part(originals, 1, "Hindi")
        assertTrue(part.contains("121\n00:06:00,000 --> 00:06:02,000\nline 120"))
        val answer = "Sure!\n```srt\n" + Srt.format(originals.drop(120).map { it.copy(text = "अनुवाद") }, 121) + "```\nAnything else?"
        val result = Exchange.import(originals, emptyList(), answer) as Exchange.Result.Matched
        assertEquals(10, result.changed)
        assertEquals(120, result.untranslated)
        assertEquals("line 119", result.cues[119].text)
        assertEquals("अनुवाद", result.cues[129].text)
        // The other part must not undo this one.
        val first = Srt.format(originals.take(120).map { it.copy(text = "पहला") })
        val both = Exchange.import(originals, result.cues, first) as Exchange.Result.Matched
        assertEquals(0, both.untranslated)
        assertEquals("अनुवाद", both.cues[129].text)
    }

    @Test fun chatsMayDropBlankLinesAndNumbers() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03,000 -> 00:00:04,000\nB1\nB2\n00:00:05,000 --> 00:00:06,000\nC"
        assertEquals(listOf("A", "B1\nB2", "C"), Srt.parse(text).map { it.text })
    }

    @Test fun wrongTextIsRejectedAndWholeFilesAreAccepted() {
        assertTrue(Exchange.import(originals, emptyList(), "hello") is Exchange.Result.Rejected)
        val stray = Srt.format(listOf(Cue(100, 200, "x")))
        assertTrue(Exchange.import(originals, emptyList(), stray) is Exchange.Result.Rejected)
        assertTrue(Exchange.import(emptyList(), emptyList(), stray) is Exchange.Result.Separate)
    }

    @Test fun splitSubtitlesAreJoinedAndEmptyOnesSkipped() {
        val from = mutableListOf<Cue>()
        val to = mutableListOf<Cue>()
        addLine(from, to, 0, 1000, Line("Where are you going", "A"))
        addLine(from, to, 1200, 2000, Line("Where are you goinq", "B"))
        addLine(from, to, 2500, 3000, Line("", ""))
        addLine(from, to, 3000, 4000, Line("Home", ""))
        assertEquals(listOf(Cue(0, 2000, "Where are you going"), Cue(3000, 4000, "Home")), from)
        assertEquals(listOf("A", "Home"), to.map { it.text })
    }

    @Test fun detectorFindsSteadyTextOverAMovingScene() {
        val random = Random(1)
        fun strokes(text: Int?) = LongArray(64) { i ->
            val scene = random.nextLong() and random.nextLong() and random.nextLong() and random.nextLong()
            scene or if (text != null && i in 20..40) Random(text * 100 + i).nextLong() else 0
        }
        val detector = SubtitleDetector<String>()
        val found = mutableListOf<SubtitleDetector.Found<String>>()
        for (n in 0 until 40) {
            val text = when (n) { in 5..12 -> 1; in 13..20 -> 2; in 28..34 -> 3; else -> null }
            detector.add(n * 320L, strokes(text)) { "text $text" }?.let { found += it }
        }
        detector.finish()?.let { found += it }
        assertEquals(listOf("text 1", "text 2", "text 3"), found.map { it.picture })
        assertEquals(5 * 320L, found[0].startMs)
        assertTrue(found[0].endMs in 12 * 320L..13 * 320L)
    }

    @Test fun downloadSpeedAndStartTime() {
        val meter = DownloadMeter()
        meter.add(0, 0)
        assertEquals(2_000_000, meter.add(1000, 2_000_000))
        for (t in 2..8) meter.add(t * 1000L, 2_000_000)
        assertEquals(0, meter.add(9000, 2_000_000))
        // 1 MB for each second of video, at 0.5 MB/s: 2 seconds of video take 4 seconds.
        assertEquals(5L, secondsToStart(0, 2000, 100_000_000, 100_000, 500_000))
        assertNull(secondsToStart(0, 2000, 100, 1000, 0))
    }

    @Test fun liveTranslationStartsWhereTheViewerIs() = kotlinx.coroutines.runBlocking {
        val read = (0 until 200).map { Cue(it * 10_000L, it * 10_000L + 2000, "$it") }
        val asked = mutableListOf<List<String>>()
        var now = 0L
        val live = LiveTranslation(listOf(Cue(0, 1, "T 0")), { now }) { texts -> asked += texts; texts.map { Line(it, "T $it") } }
        assertTrue(live.update(read, 1_000_000)) // line 100
        assertEquals((99..118).map { "$it" }, asked[0])
        assertFalse(live.update(read, 1_000_000)) // not too many requests
        while (live.missing(read) > 0) {
            now += 6_000
            live.update(read, 1_000_000, finished = true)
        }
        assertEquals(read.map { "T ${it.text}" }, live.translated(read).map { it.text })
        val later = read + Cue(9_000_000, 9_001_000, "x")
        now += 6_000
        assertFalse(live.update(later, 1_000_000)) // one line that isn't needed yet waits for others
        assertTrue(live.update(later, 8_950_000))
    }

    @Test fun liveTranslationSurvivesFailures() = kotlinx.coroutines.runBlocking {
        var now = 0L
        var error: com.telegramtv.ai.AiException? = com.telegramtv.ai.AiException("limit")
        val read = (0 until 20).map { Cue(it * 1000L, it * 1000L + 900, "$it") }
        val live = LiveTranslation(emptyList(), { now }) { texts ->
            error?.let { throw it }
            if ("7" in texts) throw com.telegramtv.ai.AiException("declined", aboutText = true)
            texts.map { Line(it, "T $it") }
        }
        repeat(12) { // far longer than before, and it still doesn't give up
            now += 200_000
            assertTrue(live.update(read, 0))
            assertEquals("limit", live.problem)
        }
        assertFalse(live.update(read, 0)) // waits before asking again
        error = null
        repeat(40) { now += 200_000; live.update(read, 0, finished = true) }
        assertNull(live.problem)
        assertEquals(read.map { if (it.text == "7") "7" else "T ${it.text}" }, live.translated(read).map { it.text })
        error = com.telegramtv.ai.AiException("wrong key", permanent = true)
        now += 200_000
        assertTrue(live.update(read + Cue(90_000, 91_000, "new"), 0, finished = true))
        assertTrue(live.stopped)
    }

    @Test fun signsFromTheSceneAreNotText() {
        assertEquals("", com.telegramtv.subtitles.cleanReading(">\u00bb NN /"))
        assertEquals("- Go! No?", com.telegramtv.subtitles.cleanReading("- Go! No?"))
        assertEquals("നീ എവിടെ പോകുന്നു", com.telegramtv.subtitles.cleanReading("നീ എവിടെ പോകുന്നു"))
    }

    @Test fun linesReadLaterGoInTheirPlace() {
        val lines = mutableListOf(Cue(100_000, 102_000, "later"))
        com.telegramtv.subtitles.addLine(lines, null, 5_000, 7_000, Line("early", ""))
        com.telegramtv.subtitles.addLine(lines, null, 100_200, 102_100, Line("1ater", ""))
        com.telegramtv.subtitles.addLine(lines, null, 99_800, 102_000, Line("something else", ""))
        com.telegramtv.subtitles.addLine(lines, null, 110_000, 112_000, Line("last", ""))
        assertEquals(listOf("early", "later", "last"), lines.map { it.text })
    }

    @Test fun recognisesTheFilmLanguageAndDropsAWrongEnd() {
        val cues = listOf(Cue(0, 1, "നീ എവിടെ? OK"), Cue(1, 2, "ശരി."), Cue(2, 3, "oes Bajoamo, aoe"), Cue(3, 4, "Go"))
        assertEquals("Malayalam", languageOf(cues, "English"))
        assertEquals(cues.take(2), withoutWrongEnd(cues, "Malayalam"))
        assertEquals("Marathi", languageOf(listOf(Cue(0, 1, "नमस्कार")), "Marathi"))
        assertEquals("Spanish", languageOf(listOf(Cue(0, 1, "Hola")), "Spanish"))
        assertEquals("Tamil", languageOf(emptyList(), "Tamil"))
    }

    @Test fun readingStartsWhereTheUserIsWatching() {
        val from = { cues: List<Cue>, at: Long -> com.telegramtv.subtitles.readFrom(cues, at) }
        val saved = listOf(Cue(1_000, 50_000, "a"), Cue(60_000, 100_000, "b"), Cue(900_000, 901_000, "c"))
        assertEquals(2_400_000L, from(emptyList(), 2_400_000))
        assertEquals(2_400_000L, from(saved, 2_400_000))
        assertEquals(100_000L, from(saved, 0))
        assertEquals(500_000L, from(saved, 500_000))
        assertEquals(901_000L, from(saved, 890_000))
    }
}
