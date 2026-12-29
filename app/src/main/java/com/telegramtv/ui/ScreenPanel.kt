package com.telegramtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.player.ScreenSettings
import com.telegramtv.player.Zoom
import kotlin.math.roundToInt

/** Kept small so that the picture stays visible while its size changes. */
@Composable
fun ScreenPanel(
    settings: ScreenSettings, zoom: Zoom, status: String, onZoom: (Zoom) -> Unit, onClose: () -> Unit, modifier: Modifier,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val locked = settings.locked != null
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }

    @Composable
    fun Size(name: String, percent: Float, change: (Float) -> Zoom) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f))
            Pill("\u2212", { onZoom(change(-STEP)) }, enabled = !locked)
            Text("${(percent * 100).roundToInt()}%", Modifier.width(48.dp))
            Pill("+", { onZoom(change(STEP)) }, enabled = !locked)
        }
    }

    Column(
        modifier.padding(20.dp).width(300.dp).background(Color(0xD90A1B52), RoundedCornerShape(16.dp))
            .verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        val wide = Modifier.fillMaxWidth()
        Pill(
            if (settings.auto) "Auto maximize: On" else "Auto maximize: Off", { settings.chooseAuto(!settings.auto) },
            wide.focusRequester(first), filled = settings.auto,
        )
        if (settings.auto) Text(status, color = quiet)
        Size("Height", zoom.height) { zoom.copy(height = limit(zoom.height + it)) }
        Size("Width", zoom.width) { zoom.copy(width = limit(zoom.width + it)) }
        Size("Both", minOf(zoom.width, zoom.height)) { Zoom(limit(zoom.width + it), limit(zoom.height + it)) }
        if (!settings.auto) Pill(
            if (locked) "Locked for every movie. Unlock" else "Lock this size", { settings.lock(if (locked) null else zoom) }, wide, filled = locked,
        )
        if (!locked) Pill("Normal size", { onZoom(Zoom()) }, wide)
        Pill("Close", onClose, wide)
    }
}

private const val STEP = 0.05f
private fun limit(size: Float) = ((size * 100).roundToInt() / 100f).coerceIn(0.7f, 2f)
