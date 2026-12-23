package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** One morning notification a night. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MorningNotificationTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val night = 1_795_212_600L

    private fun told(start: Long, end: Long): Boolean {
        manager.cancelAll()
        MorningNotification.postIfNew(app, start, end, "slept")
        return manager.activeNotifications.isNotEmpty()
    }

    @Test
    fun `a night sent again with other times isn't told twice, the next one is`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        MorningNotification.setEnabled(app, true)
        assertEquals(true, told(night, night + 25_000))
        assertEquals(false, told(night + 300, night + 26_000))
        assertEquals(false, told(night - 600, night + 25_000))
        assertEquals(true, told(night + 86_400, night + 110_000))
    }
}
