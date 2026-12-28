package club.touchtech.openmemeband.features

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlin.math.roundToInt

/**
 * The media app the user means: the one that plays, else the last that did. Android says when its list of players changes,
 * not when another one of them starts to play, so each of them is watched and the choice is made again every time.
 *
 * Needs notification access: the system only shows other apps' players to a notification listener. Main thread only.
 */
internal class PhonePlayer(context: Context, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, BandNotificationListener::class.java)
    private val listChanged = MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    /** In Android's order: the one that last started to play comes first. */
    private var players = emptyList<Watched>()
    private var chosen: Watched? = null

    val current: MediaController? get() = chosen?.player

    /** Safe to call again: with the access taken away Android forgets the listener, but would still take a second one for a repeat. */
    fun start() {
        runCatching {
            manager.removeOnActiveSessionsChangedListener(listChanged)
            manager.addOnActiveSessionsChangedListener(listChanged, listener, main)
        }.onFailure { LogBook.w("Can't watch media sessions", it) }
        refresh()
    }

    fun stop() {
        runCatching { manager.removeOnActiveSessionsChangedListener(listChanged) }
        players.forEach { it.player.unregisterCallback(it) }
        players = emptyList()
        chosen = null
    }

    fun refresh() {
        val now = runCatching { manager.getActiveSessions(listener) }.getOrElse { emptyList() }
        val before = players
        players = now.map { p -> before.firstOrNull { it.player.sessionToken == p.sessionToken } ?: Watched(p).also { p.registerCallback(it, main) } }
        (before - players.toSet()).forEach { it.player.unregisterCallback(it) }
        players.forEach { it.plays = it.player.playbackState.plays() }
        val best = players.firstOrNull { it.plays } ?: players.firstOrNull()
        if (best !== chosen) {
            chosen = best
            LogBook.i("Media session: ${best?.player?.packageName ?: "none"}")
        }
        changed()
    }

    private inner class Watched(val player: MediaController) : MediaController.Callback() {
        var plays = false

        override fun onPlaybackStateChanged(state: PlaybackState?) = if (state.plays() != plays) refresh() else tell()
        override fun onMetadataChanged(metadata: MediaMetadata?) = tell()

        /** It went to a television or came back from one, or was made louder there. */
        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = tell()
        override fun onSessionDestroyed() = refresh()

        private fun tell() {
            if (this === chosen) changed()
        }
    }
}

/** Playing, or about to. */
internal fun PlaybackState?.plays(): Boolean = this?.state == PlaybackState.STATE_PLAYING || this?.state == PlaybackState.STATE_BUFFERING

/** The name of what plays, and whose it is. Some players only fill what is meant for a display. */
internal val MediaMetadata?.title: String get() = first(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
internal val MediaMetadata?.artist: String
    get() = first(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)

private fun MediaMetadata?.first(vararg keys: String) = keys.firstNotNullOfOrNull { key -> this?.getString(key)?.takeIf { it.isNotBlank() } }.orEmpty()

/** Unofficial but long-standing broadcast; if it ever stops, the volume just follows with the next change. */
internal const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

/** How loud it plays, in percent: by the volume of the television or speaker that it plays on, else by the [phone]'s for music. */
internal fun MediaController?.volume(phone: AudioManager): Int {
    val there = this?.elsewhere()
    val now = there?.currentVolume ?: phone.getStreamVolume(AudioManager.STREAM_MUSIC)
    return (100.0 * now / (there?.maxVolume ?: phone.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).coerceAtLeast(1)).roundToInt()
}

/** Makes it as loud as [percent], there where it plays. */
internal fun MediaController?.turnTo(percent: Int, phone: AudioManager) {
    val there = this?.elsewhere()
    val now = there?.currentVolume ?: phone.getStreamVolume(AudioManager.STREAM_MUSIC)
    val max = there?.maxVolume ?: phone.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val step = percent.compareTo(volume(phone)).coerceIn(-1, 1)
    // A speaker with few steps would round a small change away.
    val level = (percent * max / 100.0).roundToInt().let { if (it == now) it + step else it }.coerceIn(0, max)
    when (there?.volumeControl) {
        null -> runCatching { phone.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
        VolumeProvider.VOLUME_CONTROL_ABSOLUTE -> setVolumeTo(level, 0)
        // It only takes louder and quieter.
        VolumeProvider.VOLUME_CONTROL_RELATIVE -> if (step != 0) adjustVolume(if (step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        // Only its own remote control turns it.
        else -> Unit
    }
}

/** What Android says of a television or a speaker of the house, with a volume of its own, when it plays there. */
private fun MediaController.elsewhere(): MediaController.PlaybackInfo? {
    val info: MediaController.PlaybackInfo? = playbackInfo
    return info?.takeIf { it.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE }
}
