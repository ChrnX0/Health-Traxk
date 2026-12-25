package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import club.touchtech.openmemeband.diagnostics.LogBook

/**
 * The phone's ringer, for a call muted on the wrist. Android keeps it mute until someone gives the sound back, also once the app
 * that muted it has ended: what there is to undo is written down before it is done.
 */
internal class Ringer(private val context: Context) {
    private val prefs = context.getSharedPreferences("calls", Context.MODE_PRIVATE)
    private val audio get() = context.getSystemService(AudioManager::class.java)

    /** The app keeps it mute. */
    val hushed: Boolean get() = prefs.getBoolean(HUSHED, false)

    /** On vibrate or on silent it makes no sound to take away, and what isn't taken needn't be given back. */
    @SuppressLint("ApplySharedPref") // the app may be closed at any moment after this
    fun hush() {
        if (audio.getStreamVolume(AudioManager.STREAM_RING) == 0) return
        prefs.edit().putBoolean(HUSHED, true).commit()
        adjust(AudioManager.ADJUST_MUTE)
    }

    /**
     * Gives back the sound that [hush] took. On a phone put on vibrate or on silent since then, that would make it ring aloud from
     * now on; Android gives it back by itself once the phone is on normal again.
     */
    fun letSound() {
        if (!hushed) return
        if (mode() == AudioManager.RINGER_MODE_NORMAL) adjust(AudioManager.ADJUST_UNMUTE)
        prefs.edit().remove(HUSHED).apply()
    }

    /** What the phone is on. With Do Not Disturb on, Android tells every app "silent", and only its own setting still says it. */
    private fun mode(): Int {
        val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        if (filter <= NotificationManager.INTERRUPTION_FILTER_ALL) return audio.ringerMode
        return Settings.Global.getInt(context.contentResolver, Settings.Global.MODE_RINGER, AudioManager.RINGER_MODE_NORMAL)
    }

    /** TelecomManager.silenceRinger needs a system permission. */
    private fun adjust(direction: Int) {
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_RING, direction, 0) }
            .onSuccess { LogBook.i("Ringer ${if (direction == AudioManager.ADJUST_MUTE) "muted from the band" else "heard again"}") }
            .onFailure { LogBook.w("Couldn't change the ringer", it) }
    }

    private companion object {
        const val HUSHED = "hushed"
    }
}
