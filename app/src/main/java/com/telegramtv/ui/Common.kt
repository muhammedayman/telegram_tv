package com.telegramtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Keeps content clear of TV screen edges, which some sets crop. */
val ScreenPadding = PaddingValues(horizontal = 48.dp, vertical = 28.dp)

@Composable
fun Message(title: String, detail: String) {
    Box(Modifier.fillMaxSize().padding(ScreenPadding), Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * With a remote, moving onto the field only highlights it, and OK opens the keyboard. Otherwise the
 * keyboard would cover the screen whenever someone passes the field on the way to another button.
 */
@Composable
fun InputField(
    value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit,
    modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text,
) {
    val password = keyboard == KeyboardType.Password
    val remote = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val screenKeyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val outside = remember { FocusRequester() }
    val inside = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    LaunchedEffect(editing) {
        if (editing) {
            inside.requestFocus()
            screenKeyboard?.show()
        }
    }
    fun finish() {
        onDone()
        if (editing) {
            screenKeyboard?.hide()
            outside.requestFocus()
        }
    }
    Box(
        modifier.focusRequester(outside).onFocusChanged { focused = it.hasFocus }
            .then(if (remote) Modifier.clickable(remember { MutableInteractionSource() }, null) { editing = true } else Modifier),
        propagateMinConstraints = true,
    ) {
        var hadFocus by remember { mutableStateOf(false) }
        BasicTextField(
            value,
            // Copied text often ends with a line break, which would be hidden in a one-line field.
            { onChange(it.trimEnd('\r', '\n').replace('\n', ' ')) },
            Modifier.focusRequester(inside).focusProperties { canFocus = !remote || editing }.onFocusChanged {
                if (hadFocus && !it.isFocused) editing = false
                hadFocus = it.isFocused
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboard,
                imeAction = if (keyboard == KeyboardType.Text) ImeAction.Search else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { finish() }, onSearch = { finish() }),
            decorationBox = { field ->
                Box(
                    Modifier.background(scheme.surfaceVariant, shape)
                        .border(2.dp, if (focused) scheme.primary else scheme.surfaceVariant, shape)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (value.isEmpty()) Text(label, color = scheme.onSurfaceVariant)
                    field()
                }
            },
        )
    }
}
