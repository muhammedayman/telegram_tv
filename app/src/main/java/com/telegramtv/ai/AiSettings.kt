package com.telegramtv.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps one key and model per provider. Keys are encrypted with a key that never leaves the device's keystore. */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ai", Context.MODE_PRIVATE)

    var provider by mutableStateOf(Provider.entries.find { it.name == prefs.getString("provider", null) } ?: Provider.CLAUDE)
        private set
    var language by mutableStateOf(prefs.getString("language", null) ?: "English")
        private set
    /** The language of the subtitles in the picture, which the phone's reader has to know. */
    var filmLanguage by mutableStateOf(prefs.getString("film language", null) ?: "English")
        private set
    /** Whether the player shows a small sign while subtitles are being read. */
    var showReadingBadge by mutableStateOf(prefs.getBoolean("reading badge", true))
        private set
    /** Whether the player shows each step of reading. Otherwise problems go to the user's Saved Messages. */
    var showReadingSteps by mutableStateOf(prefs.getBoolean("steps on screen", false))
        private set
    /** Changes whenever a key, model or address is saved, so screens refresh. */
    var version by mutableStateOf(0)
        private set

    fun choose(provider: Provider) {
        this.provider = provider
        prefs.edit().putString("provider", provider.name).apply()
    }

    fun chooseLanguage(name: String) {
        language = name
        prefs.edit().putString("language", name).apply()
    }

    fun chooseReadingBadge(show: Boolean) {
        showReadingBadge = show
        prefs.edit().putBoolean("reading badge", show).apply()
    }

    fun chooseReadingSteps(show: Boolean) {
        showReadingSteps = show
        prefs.edit().putBoolean("steps on screen", show).apply()
    }

    fun chooseFilmLanguage(name: String) {
        filmLanguage = name
        prefs.edit().putString("film language", name).apply()
    }

    fun model(provider: Provider): String? = prefs.getString("model ${provider.name}", null)

    fun setModel(provider: Provider, model: String) {
        prefs.edit().putString("model ${provider.name}", model).apply()
        version++
    }

    fun baseUrl(provider: Provider): String =
        if (provider == Provider.CUSTOM) prefs.getString("custom url", null).orEmpty() else provider.baseUrl

    fun setCustomUrl(url: String) {
        prefs.edit().putString("custom url", url.trim().trimEnd('/')).apply()
        version++
    }

    fun key(provider: Provider): String? = prefs.getString("key ${provider.name}", null)?.let {
        try {
            decrypt(it)
        } catch (e: GeneralSecurityException) {
            null // the keystore was reset, so the key has to be entered again
        }
    }

    fun setKey(provider: Provider, key: String) {
        prefs.edit().putString("key ${provider.name}", encrypt(key.trim())).apply()
        version++
    }

    fun removeKey(provider: Provider) {
        prefs.edit().remove("key ${provider.name}").apply()
        version++
    }

    /** Null until the chosen provider has everything it needs. */
    fun client(provider: Provider = this.provider): AiClient? {
        val url = baseUrl(provider)
        return AiClient(provider, url, key(provider) ?: return null).takeIf { url.isNotEmpty() }
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "ai keys"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}
