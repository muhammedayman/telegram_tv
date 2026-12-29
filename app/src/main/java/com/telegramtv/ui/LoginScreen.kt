package com.telegramtv.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.telegramtv.telegram.AuthState
import com.telegramtv.telegram.TdException
import com.telegramtv.telegram.Telegram
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.ui.text.input.KeyboardType

@Composable
fun LoginScreen(telegram: Telegram, state: AuthState) {
    when (state) {
        is AuthState.Qr -> QrLogin(state.link, telegram::usePhoneNumber)
        // The key gives each step its own empty field.
        is AuthState.PhoneNumber -> key("phone") {
            LoginForm(
                "Sign in to Telegram", "Enter your number with its country code, such as +91.", "Phone number",
                KeyboardType.Phone, "Next", telegram::submitPhoneNumber,
            ) { Pill("Use a QR code", telegram::useQrCode) }
        }
        is AuthState.Code -> key("code") {
            LoginForm("Enter the code", state.sentTo, "Code", KeyboardType.Number, "Next", telegram::submitCode)
        }
        is AuthState.Password -> key("password") {
            LoginForm(
                "Enter your two-step password", if (state.hint.isBlank()) "" else "Hint: ${state.hint}", "Password",
                KeyboardType.Password, "Sign in", telegram::submitPassword,
            )
        }
        is AuthState.Unsupported -> Message("Can't sign in", state.reason)
        else -> Message("Connecting to Telegram", "This can take a few seconds.")
    }
}

@Composable
private fun QrLogin(link: String, onUsePhone: () -> Unit) {
    val code = remember(link) { qrBitmap(link).asImageBitmap() }
    Row(
        Modifier.fillMaxSize().padding(ScreenPadding),
        Arrangement.spacedBy(56.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Image(code, "Telegram sign-in QR code", Modifier.size(300.dp), filterQuality = FilterQuality.None)
        Column(Modifier.widthIn(max = 380.dp), Arrangement.spacedBy(14.dp)) {
            Text("Sign in with your phone", style = MaterialTheme.typography.headlineMedium)
            Text("1. Open Telegram on your phone")
            Text("2. Go to Settings, then Devices")
            Text("3. Choose Link Desktop Device and scan this code")
            Pill("Use a phone number", onUsePhone)
        }
    }
}

/** Sits at the top so an on-screen keyboard doesn't cover it. */
@Composable
private fun LoginForm(
    title: String, detail: String, label: String, keyboard: KeyboardType, action: String,
    submit: suspend (String) -> Unit, alternative: (@Composable () -> Unit)? = null,
) {
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun send() {
        if (busy || value.isBlank()) return
        busy = true
        scope.launch {
            error = try {
                submit(value)
                null
            } catch (e: TdException) {
                explain(e.message.orEmpty())
            } finally {
                busy = false
            }
        }
    }
    Box(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(ScreenPadding), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (detail.isNotBlank()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            InputField(value, { value = it }, label, ::send, Modifier.fillMaxWidth().focusRequester(focus), keyboard)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(if (busy) "Please wait" else action, ::send, filled = true, enabled = !busy)
                alternative?.invoke()
            }
        }
    }
}

private fun explain(error: String) = when {
    error.startsWith("PHONE_NUMBER_INVALID") -> "That phone number isn't valid. Include the country code."
    error.startsWith("PHONE_CODE_INVALID") -> "That code is incorrect."
    error.startsWith("PHONE_CODE_EXPIRED") -> "That code has expired. Restart the app to get a new one."
    error.startsWith("PASSWORD_HASH_INVALID") -> "That password is incorrect."
    error.startsWith("Too Many Requests") -> "Too many attempts. Telegram asks you to wait before trying again."
    else -> error
}

private fun qrBitmap(text: String): Bitmap {
    // Black on white with the default quiet zone, so phones can scan it on the dark screen.
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(matrix.width * matrix.height) {
        if (matrix[it % matrix.width, it / matrix.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}
