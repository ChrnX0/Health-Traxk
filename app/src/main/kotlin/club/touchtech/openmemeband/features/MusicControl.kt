package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.protocol.features.NowPlaying
import club.touchtech.openmemeband.protocol.features.PlayState
import kotlin.math.roundToInt

/**
 * Now playing on the band and its media buttons, through Android media sessions. Needs
 * notification access (the system only shows other apps' sessions to a notification listener).
 * Track titles are never logged.
 */
class MusicControl(
    private val context: Context,
    private val connection: BandLink,
    private val settings: () -> FeatureState,
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val player = PhonePlayer(context) { schedulePush() }
    private var lastSent: NowPlaying? = null
    private var lastSentAt = 0L
    private var buttons = 0

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = schedulePush()
    }

    private val pushNow = Runnable { push(force = false) }

    fun start() {
        ContextCompat.registerReceiver(context, volumeReceiver, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }

    /** Called by the listener once notification access is live. */
    fun onListenerConnected() {
        main.post { player.start() }
    }

    fun onBand(event: Incoming) {
        when (event) {
            Incoming.MusicRequest -> main.post {
                if (player.current == null) player.refresh()
                push(force = true)
            }
            is Incoming.MediaButton -> main.post { press(event) }
            else -> Unit
        }
    }

    private fun press(event: Incoming.MediaButton) {
        if (!settings().musicOn) return
        buttons++
        val controls = player.current?.transportControls
        LogBook.i("Media button ${event.key} from the band")
        when (event.key) {
            Music.KEY_PLAY -> controls?.play()
            Music.KEY_PAUSE -> controls?.pause()
            Music.KEY_TOGGLE -> if (player.current?.playbackState.plays()) controls?.pause() else controls?.play()
            Music.KEY_PREVIOUS -> controls?.skipToPrevious()
            Music.KEY_NEXT -> controls?.skipToNext()
            Music.KEY_VOLUME -> event.volume?.let(::setVolume)
        }
        schedulePush()
    }

    private fun setVolume(percent: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (percent.coerceIn(0, 100) * max / 100.0).roundToInt()
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
    }

    /** Counted from the first change: a player that says where it is several times a second would put it off for good. */
    private fun schedulePush() {
        if (!main.hasCallbacks(pushNow)) main.postDelayed(pushNow, GATHER_MS)
    }

    private fun push(force: Boolean) {
        if (!settings().musicOn || !connection.isReady) return
        val np = nowPlaying()
        // Position changes on every state callback; only resend for a real change, or when asked.
        val at = SystemClock.elapsedRealtime()
        if (!force && np.copy(positionSeconds = 0) == lastSent?.copy(positionSeconds = 0) && !jumped(lastSent!!, np, at - lastSentAt)) return
        if (connection.send(Music.nowPlaying(np), "now playing (${np.state.name.lowercase()}, vol ${np.volumePercent})")) {
            lastSent = np
            lastSentAt = at
        }
    }

    private fun nowPlaying(): NowPlaying {
        val volume = audio.musicVolume()
        val c = player.current ?: return NowPlaying(PlayState.NOTHING, volume)
        val state = when (c.playbackState?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> PlayState.PLAYING
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED, PlaybackState.STATE_CONNECTING -> PlayState.PAUSED
            else -> if (c.metadata != null) PlayState.PAUSED else PlayState.NOTHING
        }
        if (state == PlayState.NOTHING) return NowPlaying(PlayState.NOTHING, volume)
        val meta = c.metadata
        val wrist = context.wristText
        return NowPlaying(
            state = state,
            volumePercent = volume,
            title = wrist.name(meta.title),
            artist = wrist.name(meta.artist),
            positionSeconds = seconds(c.playbackState?.let { positionAt(it, SystemClock.elapsedRealtime()) }),
            durationSeconds = seconds(meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)),
        )
    }

    fun report(): List<String> = listOf(
        "Music on: ${settings().musicOn}; session: ${player.current?.packageName ?: "none"}; buttons from band: $buttons; last state sent: ${lastSent?.state}",
    )

    internal companion object {
        private const val GATHER_MS = 300L
        private const val JUMP_SECONDS = 3

        /** A player that doesn't know how long the track is writes 0, -1, or the lowest number there is. */
        private fun seconds(ms: Long?): Int = ((ms ?: 0) / 1000).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

        /** Whether [now] is somewhere the track would not have reached by itself in [elapsedMs]: someone moved it. */
        fun jumped(before: NowPlaying, now: NowPlaying, elapsedMs: Long): Boolean {
            val expected = before.positionSeconds + if (before.state == PlayState.PLAYING) elapsedMs / 1000 else 0L
            return kotlin.math.abs(now.positionSeconds - expected) > JUMP_SECONDS
        }

        /**
         * Where the track is at [now] (elapsed realtime), in ms. Players say the position only when something
         * changes (play, pause, seek), so while playing the time since then has to be added.
         */
        fun positionAt(state: PlaybackState, now: Long): Long {
            val said = state.position.coerceAtLeast(0L)
            if (state.state != PlaybackState.STATE_PLAYING || state.lastPositionUpdateTime <= 0L) return said
            val since = (now - state.lastPositionUpdateTime).coerceAtLeast(0L)
            return (said + (since * state.playbackSpeed).toLong()).coerceAtLeast(0L)
        }
    }
}
