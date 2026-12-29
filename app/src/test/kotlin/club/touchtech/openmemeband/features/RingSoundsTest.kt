package club.touchtech.openmemeband.features

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.media.RingtoneManager
import android.provider.Settings
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

/** What rings to find the phone. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RingSoundsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `a ringtone set to none is skipped for the alarm`() {
        Settings.System.putString(context.contentResolver, Settings.System.RINGTONE, null)
        Settings.System.putString(context.contentResolver, Settings.System.ALARM_ALERT, "content://media/internal/audio/media/7")
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), ringSounds(context).first())
        Settings.System.putString(context.contentResolver, Settings.System.RINGTONE, "content://media/internal/audio/media/3")
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), ringSounds(context).first())
    }

    /** It plays as an alarm, and nobody may take it for the phone's alarm clock. */
    @Test
    fun `that it rings is known before the first sound`() {
        Settings.System.putString(context.contentResolver, Settings.System.RINGTONE, "content://media/internal/audio/media/3")
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)), ShadowMediaPlayer.MediaInfo())
        val find = FindAndSilent(context, FakeBandLink(), CoroutineScope(Dispatchers.Unconfined)) { FeatureState() }
        val known = mutableListOf<Boolean>()
        ShadowMediaPlayer.setCreateListener { _, _ -> known += find.phoneRinging.value }
        find.onBand(Incoming.FindPhone(start = true))
        find.stopRinging(tellBand = false)
        assertEquals(listOf(true), known)
    }

    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val alarm get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)

    /** The app as Android starts it: nothing of the one before is in its memory. */
    private fun started() = FindAndSilent(context, FakeBandLink(), CoroutineScope(Dispatchers.Unconfined)) { FeatureState() }.apply { start() }

    /** Raised to its loudest so that the phone is found, the alarm would wake its owner like that from then on. */
    @Test
    fun `an app closed while the phone rang puts the alarm back to how loud it was`() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        started().onBand(Incoming.FindPhone(start = true))
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), alarm)
        val find = started()
        assertEquals(2, alarm)
        assertEquals("a notice whose button does nothing", 0, shadowOf(context.getSystemService(NotificationManager::class.java)).size())

        // It was only for that time: an alarm at its loudest because someone wants it so stays there.
        val loudest = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, loudest, 0)
        started()
        assertEquals(loudest, alarm)
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 4, 0)
        find.onBand(Incoming.FindPhone(start = true))
        find.onBand(Incoming.FindPhone(start = false))
        assertEquals(4, alarm)
    }

    @Test
    fun `an alarm that someone turned down since then stays as it is`() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        started().onBand(Incoming.FindPhone(start = true))
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 5, 0)
        started()
        assertEquals(5, alarm)
    }
}
