package com.telegramtv.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Chat TV", text))
    // Newer versions of Android show their own notice.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

fun copiedText(context: Context): String? =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()

/** Text such as an error, which a long press copies. */
@Composable
fun CopyableText(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Text(text, modifier.combinedClickable(onLongClick = { copy(context, text) }) {})
}

/** A text field after a button that pastes, for text nobody wants to type with a remote. */
@Composable
fun PasteField(
    value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit, modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    val context = LocalContext.current
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Pill("Paste", {
            // The fields have one line, and copied keys often end with a line break.
            val text = copiedText(context)?.trim()?.replace(Regex("\\s*\\n\\s*"), " ")
            if (text.isNullOrEmpty()) Toast.makeText(context, "Nothing is copied yet", Toast.LENGTH_SHORT).show()
            else onChange(if (keyboard == KeyboardType.Text) value + text else text)
        })
        InputField(value, onChange, label, onDone, Modifier.weight(1f), keyboard)
    }
}
