package com.telegramtv.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks

/** Restores the audio track picked for a video, and otherwise prefers the last language picked. */
class AudioChoice(context: Context, private val player: Player, private val videoId: String) : Player.Listener {
    private val prefs = context.getSharedPreferences("audio", Context.MODE_PRIVATE)
    private var restored = false

    fun attach() {
        prefs.getString(LANGUAGE, null)?.let {
            player.trackSelectionParameters =
                player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(it).build()
        }
        player.addListener(this)
    }

    override fun onTracksChanged(tracks: Tracks) {
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (restored || audio.isEmpty()) return
        restored = true
        val index = prefs.getInt(videoId, -1)
        val group = audio.getOrNull(index)?.takeIf { it.isSupported } ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        if (!restored) return
        val audio = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val index = audio.indexOfFirst { parameters.overrides.containsKey(it.mediaTrackGroup) }
        if (index < 0) return
        val format: Format = audio[index].getTrackFormat(0)
        prefs.edit().putInt(videoId, index).apply {
            format.language?.let { putString(LANGUAGE, it) }
        }.apply()
    }

    private companion object { const val LANGUAGE = "preferred language" }
}
