package com.telegramtv.subtitles

/** Languages the phone can read, with the name of each Tesseract data file. */
val readableLanguages = linkedMapOf(
    "English" to "eng", "Malayalam" to "mal", "Hindi" to "hin", "Tamil" to "tam", "Telugu" to "tel",
    "Kannada" to "kan", "Bengali" to "ben", "Marathi" to "mar", "Urdu" to "urd", "Arabic" to "ara",
    "Persian" to "fas", "Spanish" to "spa", "French" to "fra", "German" to "deu", "Portuguese" to "por",
    "Italian" to "ita", "Russian" to "rus", "Turkish" to "tur", "Indonesian" to "ind",
    "Chinese (Simplified)" to "chi_sim", "Japanese" to "jpn", "Korean" to "kor",
)

private val scripts = mapOf(
    "Malayalam" to Character.UnicodeBlock.MALAYALAM, "Hindi" to Character.UnicodeBlock.DEVANAGARI,
    "Marathi" to Character.UnicodeBlock.DEVANAGARI, "Tamil" to Character.UnicodeBlock.TAMIL,
    "Telugu" to Character.UnicodeBlock.TELUGU, "Kannada" to Character.UnicodeBlock.KANNADA,
    "Bengali" to Character.UnicodeBlock.BENGALI, "Arabic" to Character.UnicodeBlock.ARABIC,
    "Urdu" to Character.UnicodeBlock.ARABIC, "Persian" to Character.UnicodeBlock.ARABIC,
    "Russian" to Character.UnicodeBlock.CYRILLIC, "Korean" to Character.UnicodeBlock.HANGUL_SYLLABLES,
)

/** The language that subtitles were read in, judged by their letters. [chosen] decides where letters can't. */
fun languageOf(cues: List<Cue>, chosen: String): String {
    // Counts lines and not letters, because lines misread as another language are full of Latin letters.
    val main = scripts.values.distinct().map { block -> block to cues.count { cue -> cue.text.any { Character.UnicodeBlock.of(it) == block } } }
        .maxBy { it.second }.takeIf { it.second > 0 && it.second * 4 >= cues.size }?.first
    val possible = scripts.filterValues { it == main }.keys
    return if (possible.isEmpty() || chosen in possible) chosen else possible.first()
}

/** Drops lines at the end that were read with the wrong language chosen, so they are read again. */
fun withoutWrongEnd(cues: List<Cue>, language: String): List<Cue> {
    val script = scripts[language] ?: return cues
    return cues.dropLastWhile { cue -> cue.text.none { Character.UnicodeBlock.of(it) == script } }
}
