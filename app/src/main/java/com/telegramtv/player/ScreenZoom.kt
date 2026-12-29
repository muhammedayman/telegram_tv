package com.telegramtv.player

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** How much larger the picture is drawn than its normal size. */
data class Zoom(val width: Float = 1f, val height: Float = 1f)

/** Black bars inside a video, as the part of its height and width that each single bar takes. */
data class Bars(val height: Float = 0f, val width: Float = 0f) {
    /** Bars that are black in both. A subtitle or a brighter scene makes them smaller. */
    fun and(other: Bars) = Bars(minOf(height, other.height), minOf(width, other.width))
}

/** Remembers the choices that apply to every movie. */
class ScreenSettings(context: Context) {
    private val prefs = context.getSharedPreferences("screen", Context.MODE_PRIVATE)
    var auto by mutableStateOf(prefs.getBoolean("auto", false))
        private set
    /** The size used for every movie, or null if none is locked. */
    var locked by mutableStateOf(
        if (prefs.contains("width")) Zoom(prefs.getFloat("width", 1f), prefs.getFloat("height", 1f)) else null,
    )
        private set

    fun chooseAuto(on: Boolean) {
        auto = on
        prefs.edit().putBoolean("auto", on).apply()
        if (on) lock(null)
    }

    fun lock(zoom: Zoom?) {
        locked = zoom
        val edit = prefs.edit()
        if (zoom == null) edit.remove("width").remove("height") else edit.putFloat("width", zoom.width).putFloat("height", zoom.height)
        edit.apply()
    }
}

/**
 * Fills the screen when there is black above and below, which cuts off the sides a little. The widest
 * films are also made slightly taller, because the sides would lose too much otherwise. Black at
 * the sides only goes away as far as nothing is cut off, because subtitles are at the bottom.
 */
fun autoZoom(screenWidth: Int, screenHeight: Int, aspect: Float, bars: Bars): Zoom {
    if (screenWidth <= 0 || screenHeight <= 0 || aspect <= 0) return Zoom()
    val width = minOf(screenWidth.toFloat(), screenHeight * aspect)
    val widthRoom = screenWidth / (width * (1 - 2 * bars.width))
    val heightRoom = screenHeight / (width / aspect * (1 - 2 * bars.height))
    val scale = if (widthRoom < heightRoom) minOf(heightRoom, widthRoom * MAX_CUT) else heightRoom
    return Zoom(scale, minOf(maxOf(heightRoom, scale), scale * MAX_STRETCH))
}

private const val MAX_CUT = 1.36f // enough for most wide films on a TV
private const val MAX_STRETCH = 1.16f

/** Null when the picture is too dark to tell the bars from the scene. */
fun findBars(pixels: IntArray, width: Int, height: Int): Bars? {
    fun bright(x: Int, y: Int): Boolean {
        val color = pixels[y * width + x]
        return maxOf(color shr 16 and 0xFF, color shr 8 and 0xFF, color and 0xFF) > 36
    }
    if ((0 until height).sumOf { y -> (0 until width).count { bright(it, y) } } < width * height / 4) return null
    fun rowIsBlack(y: Int) = (0 until width).count { bright(it, y) } <= width / 100
    fun columnIsBlack(x: Int) = (0 until height).count { bright(x, it) } <= height / 100
    fun part(size: Int, isBlack: (Int) -> Boolean): Float {
        val bar = minOf((0 until size).takeWhile(isBlack).size, (size - 1 downTo 0).takeWhile(isBlack).size)
        return if (bar == 0) 0f else ((bar + 0.5f) / size).coerceAtMost(0.3f)
    }
    return Bars(part(height, ::rowIsBlack), part(width, ::columnIsBlack))
}

/** Looks at the frame on screen now. [supported] turns false if this device doesn't allow that. */
class BarFinder {
    var supported by mutableStateOf(Build.VERSION.SDK_INT >= 24)
        private set
    private var failures = 0

    @OptIn(UnstableApi::class)
    suspend fun look(view: PlayerView): Bars? {
        view.ownPicture()?.let { own ->
            if (!own.isAvailable) return null
            val copy = own.getBitmap(Bitmap.createBitmap(160, 180, Bitmap.Config.ARGB_8888))
            return bars(copy)
        }
        val surface = view.videoSurfaceView as? SurfaceView
        if (Build.VERSION.SDK_INT < 24 || surface == null || !surface.holder.surface.isValid) return null
        val bitmap = Bitmap.createBitmap(160, 180, Bitmap.Config.ARGB_8888)
        val result = suspendCancellableCoroutine { waiting ->
            try {
                PixelCopy.request(surface, bitmap, { waiting.resume(it) }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) { // the surface has just gone away
                waiting.resume(PixelCopy.ERROR_SOURCE_INVALID)
            }
        }
        if (result != PixelCopy.SUCCESS) {
            if (++failures >= 5) supported = false
            return null
        }
        failures = 0
        supported = true
        return bars(bitmap)
    }

    private fun bars(bitmap: Bitmap): Bars? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return findBars(pixels, bitmap.width, bitmap.height)
    }
}

private const val OWN_PICTURE = "own picture"
private fun PlayerView.ownPicture(): TextureView? = findViewWithTag(OWN_PICTURE)

/**
 * The hardware that normally shows video is best for quality, but on many TVs it can't show only a
 * part of the picture and ignores any zoom. The app draws a zoomed picture itself.
 */
@OptIn(UnstableApi::class)
private fun PlayerView.drawHere(frame: ViewGroup, here: Boolean) {
    val usual = videoSurfaceView as? SurfaceView ?: return
    val player = player ?: return
    val own = ownPicture()
    if (here && own == null) {
        val view = TextureView(context).apply { tag = OWN_PICTURE }
        frame.addView(view, frame.indexOfChild(usual) + 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        player.setVideoTextureView(view)
        usual.visibility = View.GONE
    } else if (!here && own != null) {
        usual.visibility = View.VISIBLE
        player.setVideoSurfaceView(usual)
        frame.removeView(own)
    }
}

/** Draws the picture larger than the screen where needed. Subtitles of the file stay on the screen. */
@OptIn(UnstableApi::class)
fun PlayerView.show(zoom: Zoom, aspect: Float) {
    val frame = findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    if (zoom == Zoom() || aspect <= 0 || width == 0 || height == 0) {
        drawHere(frame, false)
        frame.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        frame.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        return
    }
    drawHere(frame, true)
    val subtitles = subtitleView
    val overlay = overlayFrameLayout
    if (subtitles != null && overlay != null && subtitles.parent === frame) {
        frame.removeView(subtitles)
        overlay.addView(subtitles)
    }
    val normal = minOf(width.toFloat(), height * aspect)
    frame.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
    frame.layoutParams = FrameLayout.LayoutParams(
        (normal * zoom.width).toInt(), (normal / aspect * zoom.height).toInt(), Gravity.CENTER,
    )
}
