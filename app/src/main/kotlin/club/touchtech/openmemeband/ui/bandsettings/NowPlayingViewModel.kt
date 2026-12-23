package club.touchtech.openmemeband.ui.bandsettings

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.features.PhonePlayer
import club.touchtech.openmemeband.features.VOLUME_CHANGED
import club.touchtech.openmemeband.features.musicVolume
import club.touchtech.openmemeband.features.plays
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the phone is playing, for the Weather & music screen. Shown on screen only; never logged. */
data class NowPlayingUi(val title: String, val artist: String, val playing: Boolean, val volumePercent: Int)

/**
 * Watches the phone's media sessions while the Weather & music screen is open, the same way the
 * band's music feature does (it needs notification access), and drives play / pause / skip.
 */
class NowPlayingViewModel(application: Application) : AndroidViewModel(application) {
    private val audio = application.getSystemService(AudioManager::class.java)
    private val player = PhonePlayer(application) { publish() }
    private var watching = false

    private val _now = MutableStateFlow<NowPlayingUi?>(null)
    val now: StateFlow<NowPlayingUi?> = _now.asStateFlow()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = publish()
    }

    /** Starts watching; safe to call again. Does nothing useful without notification access. */
    fun start() {
        if (watching) return
        watching = true
        ContextCompat.registerReceiver(getApplication(), volumeReceiver, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        player.start()
    }

    fun stop() {
        if (watching) getApplication<Application>().unregisterReceiver(volumeReceiver)
        watching = false
        player.stop()
        _now.value = null
    }

    fun playPause() {
        val c = player.current ?: return
        if (c.playbackState.plays()) c.transportControls.pause() else c.transportControls.play()
    }

    fun previous() {
        player.current?.transportControls?.skipToPrevious()
    }

    fun next() {
        player.current?.transportControls?.skipToNext()
    }

    private fun publish() {
        val c = player.current
        val meta = c?.metadata
        val playing = c?.playbackState.plays()
        if (meta == null && !playing) {
            _now.value = null
            return
        }
        _now.value = NowPlayingUi(
            title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
            playing = playing,
            volumePercent = audio.musicVolume(),
        )
    }

    override fun onCleared() = stop()
}
