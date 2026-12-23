package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.work.Configuration
import androidx.work.WorkManager
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

/** The reminder rings once a night, unless its time is moved ahead. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BedtimeReminderTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun at(hour: Int, minute: Int) = ZonedDateTime.of(2026, 12, 23, hour, minute, 0, 0, ZoneId.of("America/Sao_Paulo"))

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        BedtimeReminder.set(app, true, 21 * 60, at(20, 0))
        BedtimeReminder.deliver(app, at(21, 5))
        assertEquals(1, notifications.size())
        app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @Test
    fun `a later time rings again the same night`() {
        BedtimeReminder.set(app, true, 22 * 60, at(21, 10))
        BedtimeReminder.deliver(app, at(22, 5))
        assertEquals(1, notifications.size())
    }

    @Test
    fun `the same time, or one that is already running, doesn't`() {
        BedtimeReminder.set(app, true, 21 * 60, at(21, 10))
        BedtimeReminder.deliver(app, at(21, 15))
        BedtimeReminder.set(app, true, 21 * 60 + 5, at(21, 12))
        BedtimeReminder.deliver(app, at(21, 20))
        assertEquals(0, notifications.size())
    }
}
