package com.telegramtv

import android.app.Application
import com.telegramtv.ai.AiSettings
import com.telegramtv.player.WatchProgress
import com.telegramtv.subtitles.ReadingReport
import com.telegramtv.subtitles.SubtitleMaker
import com.telegramtv.subtitles.SubtitleStore
import com.telegramtv.telegram.EnabledChats
import com.telegramtv.telegram.Telegram
import java.io.File

class App : Application() {
    lateinit var telegram: Telegram
        private set
    lateinit var settings: AiSettings
        private set
    lateinit var subtitles: SubtitleMaker
        private set
    lateinit var progress: WatchProgress
        private set

    lateinit var enabledChats: EnabledChats
        private set

    override fun onCreate() {
        super.onCreate()
        progress = WatchProgress(this)
        enabledChats = EnabledChats(this)
        telegram = Telegram(this)
        settings = AiSettings(this)
        // filesDir, not cacheDir: Android may clear cacheDir whenever storage runs low.
        subtitles = SubtitleMaker(telegram, SubtitleStore(File(filesDir, "subtitles")), settings, filesDir, assets, ReadingReport(this))
        if (Telegram.isConfigured) telegram.start()
    }
}
