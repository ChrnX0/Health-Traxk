package club.touchtech.openmemeband.data

import android.app.Application
import android.app.NotificationManager
import android.media.AudioManager
import android.provider.Settings
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

/**
 * The phone's ringer as measured on Android 17, where Robolectric's knows no tie between the mode, the volume and the mute of the ringer.
 * Muted by an app it is at 0 and the phone stays on normal, until an app gives the sound back or the mode is changed and back.
 * On vibrate or silent it is at 0 as well, a mute changes nothing, and giving the sound back puts the phone on normal.
 * With Do Not Disturb on, apps are told "silent" whatever the phone is on.
 */
@Implements(AudioManager::class)
class ShadowRinger : ShadowAudioManager() {
    init {
        super.setStreamVolume(AudioManager.STREAM_RING, 5, 0) // Robolectric's own starts at 0
    }

    private val chosen get() = super.getRingerMode()

    @Implementation
    public override fun adjustStreamVolume(streamType: Int, direction: Int, flags: Int) {
        val ringer = streamType == AudioManager.STREAM_RING
        when {
            ringer && direction == AudioManager.ADJUST_MUTE -> if (chosen == AudioManager.RINGER_MODE_NORMAL) muted = true
            ringer && direction == AudioManager.ADJUST_UNMUTE -> setRingerMode(AudioManager.RINGER_MODE_NORMAL)
            else -> super.adjustStreamVolume(streamType, direction, flags)
        }
    }

    @Implementation
    public override fun isStreamMute(streamType: Int): Boolean =
        if (streamType == AudioManager.STREAM_RING) muted || chosen != AudioManager.RINGER_MODE_NORMAL else super.isStreamMute(streamType)

    @Implementation
    public override fun getStreamVolume(streamType: Int): Int =
        if (streamType == AudioManager.STREAM_RING && isStreamMute(streamType)) 0 else super.getStreamVolume(streamType)

    @Implementation
    public override fun setRingerMode(ringerMode: Int) {
        super.setRingerMode(ringerMode)
        muted = false
        Settings.Global.putInt(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.MODE_RINGER, ringerMode)
    }

    @Implementation
    public override fun getRingerMode(): Int {
        val filter = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return if (filter > NotificationManager.INTERRUPTION_FILTER_ALL) AudioManager.RINGER_MODE_SILENT else chosen
    }

    private companion object {
        /** The phone whose ringer an app has muted: each test has one of its own. */
        var phone: Application? = null

        var muted: Boolean
            get() = phone === RuntimeEnvironment.getApplication()
            set(value) {
                phone = if (value) RuntimeEnvironment.getApplication() else null
            }
    }
}
