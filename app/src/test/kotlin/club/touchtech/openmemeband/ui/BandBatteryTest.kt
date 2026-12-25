package club.touchtech.openmemeband.ui

import android.text.format.DateUtils
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import java.time.Duration
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/** The band's battery has to be the same on Hoje, in the notification and in the widget, and as new as the band's own. */
class BandBatteryTest : RealUse() {
    private fun everywhere(level: Int) {
        assertSees("$level%")
        assertTrue("notification: ${shade()}", await { shade().any { "$level%" in it } })
        assertTrue("widget: ${widget()}", await { "$level%" in widget() })
    }

    /** Asks counted from now on; the app looks at the battery's age every five seconds. */
    private fun assertAskedSoon() {
        val before = band.commands.count { it == "2/1" }
        val limit = DelayClock.now() + Duration.ofSeconds(12).toNanos()
        await { band.commands.count { it == "2/1" } > before || DelayClock.now() > limit }
        assertTrue("the app didn't ask for the level", band.commands.count { it == "2/1" } > before)
    }

    @Test
    fun `the level the band tells reaches every place`() {
        use()
        everywhere(72)
    }

    @Test
    fun `after a night asleep the phone doesn't show the evening's level`() {
        use()
        everywhere(72)
        band.battery = BatteryStatus(64, false)
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(8))
        assertAskedSoon()
        everywhere(64)
    }

    @Test
    fun `on the charger the level goes up on the screen too`() {
        use()
        everywhere(72)
        assertTrue("the app didn't ask how the band is", await { app.features.bandState.state.value != null })
        band.charge(true)
        assertTrue("${app.lastSeen.value.value}", await { app.lastSeen.value.value.charging == true })
        band.battery = BatteryStatus(74, true)
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(65))
        assertAskedSoon()
        everywhere(74)
    }

    /** Carried to the charger beside the phone: it connects, and is charging before it answered how it is. */
    @Test
    fun `a band put on the charger as it connects is seen charging`() {
        band.deafTo += "2/78"
        use()
        everywhere(72)
        band.battery = BatteryStatus(70, false)
        band.charge(true)
        everywhere(70)
        assertTrue("${app.lastSeen.value.value}", app.lastSeen.value.value.charging == true)
    }

    /** A strength workout that says nothing of itself: the level is one of the figures in its notification. */
    @Test
    fun `the level that falls during a workout falls everywhere`() {
        use()
        everywhere(72)
        band.startWorkout(308, Telling.NOTHING)
        assertTrue("${shade()}", await { shade().any { "Treino de força" in it && "72%" in it } })
        leave()
        band.battery = BatteryStatus(69, false)
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(16))
        assertAskedSoon()
        comeBack()
        everywhere(69)
        assertTrue("${shade()}", shade().single().startsWith("Treino de força"))
    }

    @Test
    fun `the time of the reading is the last one's, also when the level is the same`() {
        use()
        everywhere(72)
        val first = checkNotNull(app.lastSeen.value.value.batteryAt)
        settle(1200)
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(8))
        assertAskedSoon()
        assertTrue("still ${DateUtils.formatElapsedTime((System.currentTimeMillis() - first) / 1000)} old", await { checkNotNull(app.lastSeen.value.value.batteryAt) > first })
    }
}
