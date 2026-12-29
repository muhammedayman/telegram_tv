package com.telegramtv.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

/**
 * Works with touch, mouse and a remote. The androidx.tv buttons only react to a remote, so this app
 * uses them nowhere.
 */
@Composable
fun Modifier.press(
    shape: Shape, enabled: Boolean = true, zoom: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused && zoom) 1.04f else 1f, label = "focus")
    return scale(scale)
        .border(if (focused) 3.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else Color(0x40FFFFFF), shape)
        .clip(shape)
        .combinedClickable(source, null, enabled, onLongClick = onLongClick, onClick = onClick)
}

@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = false, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.press(RoundedCornerShape(50), enabled, onClick = onClick)
            .background(if (filled) scheme.onSurface else Color.Transparent)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        Alignment.Center,
    ) {
        Text(
            text, maxLines = 1, style = MaterialTheme.typography.labelLarge,
            color = if (filled) scheme.surface else scheme.onSurface,
        )
    }
}

private val images = object : LruCache<Int, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: Int, value: ImageBitmap) = value.width * value.height * 4
}

/** Shows a small Telegram image, or [placeholder] while it loads or if there isn't one. */
@Composable
fun TelegramImage(telegram: Telegram, fileId: Int?, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit) {
    val image by produceState(fileId?.let { images[it] }, fileId) {
        value = fileId?.let { images[it] }
        if (fileId != null && value == null) value = try {
            val file = telegram.send(TdApi.DownloadFile(fileId, 1, 0, 0, true))
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.local.path)?.asImageBitmap() }
                ?.also { images.put(fileId, it) }
        } catch (e: TdException) {
            null
        }
    }
    Box(modifier, Alignment.Center) {
        val loaded = image
        if (loaded == null) placeholder() else Image(loaded, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}
