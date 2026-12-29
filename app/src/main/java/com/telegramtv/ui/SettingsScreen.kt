package com.telegramtv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.telegramtv.ai.AiException
import com.telegramtv.ai.AiModel
import com.telegramtv.ai.AiSettings
import com.telegramtv.ai.Provider
import com.telegramtv.subtitles.readableLanguages
import kotlinx.coroutines.launch
import org.json.JSONException

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(settings: AiSettings) {
    val scope = rememberCoroutineScope()
    val provider = settings.provider
    val version = settings.version
    val hasKey = remember(provider, version) { settings.key(provider) != null }
    val model = remember(provider, version) { settings.model(provider) }
    var key by remember(provider) { mutableStateOf("") }
    var url by remember(provider) { mutableStateOf(settings.baseUrl(provider)) }
    var models by remember(provider) { mutableStateOf(emptyList<AiModel>()) }
    var filter by remember(provider) { mutableStateOf("") }
    var status by remember(provider) { mutableStateOf<String?>(null) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    fun loadModels() {
        val client = settings.client(provider) ?: return
        status = "Checking the key"
        scope.launch {
            status = try {
                models = client.models()
                if (provider == Provider.CLAUDE && settings.model(provider) == null && models.any { it.id == CLAUDE_DEFAULT }) {
                    settings.setModel(provider, CLAUDE_DEFAULT)
                }
                "The key works. Choose a model below."
            } catch (e: AiException) {
                e.message
            } catch (e: JSONException) {
                "That address didn't return a list of models."
            }
        }
    }

    fun saveKey() {
        if (provider == Provider.CUSTOM) {
            if (!url.trim().startsWith("https://")) {
                status = "The address has to start with https://"
                return
            }
            settings.setCustomUrl(url)
        }
        if (key.isNotBlank()) settings.setKey(provider, key)
        key = ""
        loadModels()
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        Arrangement.spacedBy(14.dp),
    ) {
        Text("AI settings", style = MaterialTheme.typography.headlineMedium)
        Text(
            "A key is optional. Without one, the phone can read subtitles for free, and you can translate them in any AI chat.",
            color = quiet,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Provider.entries.forEach { Pill(it.label, { settings.choose(it) }, filled = it == provider) }
        }
        if (provider == Provider.CUSTOM) PasteField(
            url, { url = it }, "https://openrouter.ai/api/v1", ::saveKey, Modifier.widthIn(max = 520.dp).fillMaxWidth(), KeyboardType.Uri,
        )
        PasteField(
            key, { key = it }, if (hasKey) "Key saved. Enter a new one to replace it" else "API key from ${provider.keyPage}",
            ::saveKey, Modifier.widthIn(max = 520.dp).fillMaxWidth(), KeyboardType.Password,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(if (hasKey && key.isBlank()) "Show models" else "Save key", ::saveKey, filled = true)
            if (hasKey) Pill("Remove key", { settings.removeKey(provider); models = emptyList(); status = "Key removed" })
        }
        status?.let { CopyableText(it) }
        model?.let { Text("Model: $it", color = quiet) }
        if (models.isNotEmpty()) {
            if (models.size > 15) InputField(filter, { filter = it }, "Filter models", {}, Modifier.widthIn(max = 520.dp).fillMaxWidth())
            val shown = models.filter { it.name.contains(filter.trim(), true) || it.id.contains(filter.trim(), true) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shown.take(40).forEach { Pill(it.name, { settings.setModel(provider, it.id) }, filled = it.id == model) }
            }
            if (shown.size > 40) Text("${shown.size - 40} more. Use the filter to find them.", color = quiet)
            Text("Choose one that can read images. Smaller models usually cost less but make more mistakes.", color = quiet)
        }
        LanguageChoice("Translate into (the language you want to read)", settings.language, settings::chooseLanguage, anyLanguage = true)
        LanguageChoice("Translate from (the language you see in movies)", settings.filmLanguage, settings::chooseFilmLanguage)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageChoice(title: String, chosen: String, onChoose: (String) -> Unit, anyLanguage: Boolean = false) {
    var other by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val names = readableLanguages.keys.toList()
            (if (chosen in names) names else listOf(chosen) + names).forEach { Pill(it, { onChoose(it) }, filled = it == chosen) }
        }
        if (anyLanguage) InputField(
            other, { other = it }, "Another language", { if (other.isNotBlank()) onChoose(other.trim()); other = "" },
            Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        )
    }
}

private const val CLAUDE_DEFAULT = "claude-opus-5-6"
