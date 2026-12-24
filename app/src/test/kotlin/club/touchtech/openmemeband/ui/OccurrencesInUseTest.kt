package club.touchtech.openmemeband.ui

import android.app.NotificationManager
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

/** What the band notices by itself, from the wrist to the phone: its file of a day grows until midnight, and each sync reads it again. */
class OccurrencesInUseTest : RealUse() {
    private val syncer get() = app.features.health.syncer
    private val notices get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun at(hour: Int, minute: Int) = LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The band notices an irregular rhythm from one time of today to another. */
    private fun rhythm(from: Long, to: Long) = band.memory.kept.add(BandOccurrence(kind = 5, start = from, end = to))

    private fun read(since: Long?) =
        assertTrue("never read: ${syncer.status.value}", await { runServices(); syncer.status.value.let { !it.running && it.lastSyncMillis != since } })

    private fun sync() {
        val before = syncer.status.value.lastSyncMillis
        assertTrue(syncer.sync(background = false))
        read(before)
    }

    private fun told() = shade().filter { it.startsWith("Ritmo irregular") }

    private fun useInTheAfternoon() {
        atHour(15)
        for (minute in 0..50) band.memory.add(at(14, minute), BandMinute(heartRate = 70 + minute % 5))
        use()
        read(null)
    }

    @Test
    fun `the open page of the heart follows what the band notices all day`() {
        useInTheAfternoon()
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("Ao longo do dia")
        assertGone("Ritmo irregular")
        rhythm(at(14, 2), at(14, 20))
        sync()
        assertSees("Ritmo irregular")
        assertSees("14:02 – 14:20")
        // The same file, with one more in it.
        rhythm(at(14, 40), at(14, 48))
        sync()
        assertSees("14:40 – 14:48")
        assertSees("14:02 – 14:20")
    }

    @Test
    fun `an irregular rhythm is told on the phone, and a tap opens its page`() {
        useInTheAfternoon()
        assertEquals(emptyList<String>(), told())
        rhythm(at(14, 2), at(14, 20))
        sync()
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        assertTrue(told().single(), "14:02 – 14:20" in told().single() && "Não é um diagnóstico" in told().single())
        // Hoje, which is open, has it too. The tap opens the page that says the rest.
        assertSees("14:02 – 14:20")
        assertGone("Não é um diagnóstico")
        RouteRequest.take(shadowOf(notices.single { it.extras.getCharSequence("android.title") == "Ritmo irregular" }.contentIntent).savedIntent)
        assertSees("Não é um diagnóstico")
        assertSees("14:02 – 14:20")
        rhythm(at(14, 40), at(14, 48))
        sync()
        assertTrue("still ${told()}", await { "14:40 – 14:48" in told().single() })
        assertTrue(told().single(), "Foram 2 vezes nos últimos 7 dias." in told().single())
    }
}
