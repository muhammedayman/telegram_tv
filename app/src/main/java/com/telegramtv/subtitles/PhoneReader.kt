package com.telegramtv.subtitles

import android.content.res.AssetManager
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Reads subtitles with Tesseract on the device. It's free and needs no key, but makes more mistakes than AI. */
class PhoneReader private constructor(private val tesseract: TessBaseAPI) : Closeable {

    /** How sure the last reading was, from 0 to 100. */
    var confidence = 0
        private set

    /** Returns an empty string when the picture has no readable text. */
    fun read(strip: Strip): String {
        // Bright letters become black on white, which removes most of the scene behind them.
        val colors = IntArray(strip.pixels.size) {
            if ((strip.pixels[it].toInt() and 0xFF) >= 165) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = Bitmap.createBitmap(colors, strip.width, strip.height, Bitmap.Config.ARGB_8888)
        tesseract.setImage(bitmap)
        val text = tesseract.utF8Text.orEmpty()
        confidence = tesseract.meanConfidence()
        val sure = confidence >= 45
        tesseract.clear()
        bitmap.recycle()
        return if (sure) cleanReading(text) else ""
    }

    override fun close() = tesseract.recycle()

    companion object {
        /** The same files from two places, because some networks block the first. */
        private val sources = listOf(
            "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0",
            "https://cdn.jsdelivr.net/gh/tesseract-ocr/tessdata_fast@4.1.0",
        )

        /** Some languages come with the app. Others are downloaded the first time they are used. */
        suspend fun open(assets: AssetManager, folder: File, language: String): PhoneReader = withContext(Dispatchers.IO) {
            val code = readableLanguages[language] ?: throw IOException("The phone can't read $language subtitles.")
            val data = File(folder, "tessdata").apply { mkdirs() }
            val file = File(data, "$code.traineddata")
            if (!file.exists()) {
                if ("$code.traineddata" in assets.list("tessdata").orEmpty()) {
                    val temp = File(file.path + ".tmp")
                    assets.open("tessdata/$code.traineddata").use { input -> temp.outputStream().use { input.copyTo(it) } }
                    if (!temp.renameTo(file)) throw IOException("The language file couldn't be saved.")
                } else try {
                    try {
                        download("${sources[0]}/$code.traineddata", file)
                    } catch (e: IOException) {
                        download("${sources[1]}/$code.traineddata", file)
                    }
                } catch (e: IOException) {
                    throw IOException("The file for reading $language couldn't be downloaded. Check the internet connection. (${e.message})", e)
                }
            }
            val tesseract = TessBaseAPI()
            if (!tesseract.init(folder.path, code)) {
                tesseract.recycle()
                file.delete() // a damaged file is downloaded again next time
                throw IOException("The $language reader couldn't start. Try again.")
            }
            tesseract.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
            PhoneReader(tesseract)
        }

        private fun download(address: String, target: File) {
            val temp = File(target.path + ".tmp")
            val connection = URL(address).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 60_000
                if (connection.responseCode != 200) throw IOException("The language file couldn't be downloaded.")
                val expected = connection.contentLength
                connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
                if (expected > 0 && temp.length() != expected.toLong()) throw IOException("The language file download was cut off.")
                if (!temp.renameTo(target)) throw IOException("The language file couldn't be saved.")
            } finally {
                temp.delete()
                connection.disconnect()
            }
        }
    }
}

/** Vowel signs of Indian scripts, which don't count as letters. */
private val marks = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)

/** Drops lines that are only specks and stray marks. */
internal fun cleanReading(text: String): String =
    text.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { line -> 
        // Most of a real line is letters, while things in the scene give mostly signs.
        val good = line.count { it.isLetterOrDigit() || Character.getType(it).toByte() in marks }
        line.count { it.isLetterOrDigit() } >= 2 && good * 2 > line.count { !it.isWhitespace() }
    }
        .joinToString("\n")
