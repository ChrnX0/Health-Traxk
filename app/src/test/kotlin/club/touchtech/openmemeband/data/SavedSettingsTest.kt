package club.touchtech.openmemeband.data

import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedSettingsTest {
    @Test
    fun `saving a setting waits for no other save`() {
        // What is left of another thread's save once Robolectric empties the queue: nobody will ever finish it.
        val never = Runnable { CountDownLatch(1).await() }
        Class.forName("android.app.QueuedWork").getDeclaredMethod("addFinisher", Runnable::class.java).apply { isAccessible = true }.invoke(null, never)
        val settings = RuntimeEnvironment.getApplication().getSharedPreferences("any", Context.MODE_PRIVATE)
        val saved = CountDownLatch(1)
        thread(isDaemon = true) {
            settings.edit().putInt("kept", 1).apply()
            saved.countDown()
        }
        assertTrue("still waiting", saved.await(5, TimeUnit.SECONDS))
        assertTrue(settings.contains("kept"))
    }
}
