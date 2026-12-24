package club.touchtech.openmemeband.features

import android.content.Context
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
}
