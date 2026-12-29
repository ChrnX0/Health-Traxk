package club.touchtech.openmemeband.ui

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

/** What the band notices by itself, from the wrist to the phone: its file of a day grows until midnight, and each sync reads it again. */
class OccurrencesInUseTest : RealUse() {
    private val spare by lazy { SimulatedBand(app, "AA:BB:CC:DD:EE:02") }
    private val syncer get() = app.features.health.syncer
    private val notices get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun at(hour: Int, minute: Int) = LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The band notices an irregular rhythm from one time of today to another. */
    private fun rhythm(from: Long, to: Long) = band.memory.kept.add(BandOccurrence(kind = 5, start = from, end = to))

    private fun read(since: Long?) =
        assertTrue("never read: ${syncer.status.value}", await { runServices(); syncer.status.value.let { !it.running && it.lastSyncMillis != since } })

    /** A no from the syncer only says that the pass before, whose result is out already, is still ending: the one asked for follows it. */
    private fun sync() {
        val before = syncer.status.value.lastSyncMillis
        syncer.sync(background = false)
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

    private fun buzzes() = band.commands.count { it == "7/0" }

    /** A Band 10 sold outside China writes it down and says nothing, so the phone tells it on the wrist too. */
    @Test
    fun `an irregular rhythm is told on the wrist too, and opens its page on the phone from there`() {
        registered()
        useInTheAfternoon()
        rhythm(at(14, 2), at(14, 20))
        sync()
        assertTrue("not on the wrist: ${band.commands}", await { band.notices.size == 1 })
        val (id, notice) = band.notices.entries.single()
        assertEquals("Ritmo irregular", notice.title)
        val said = notice.body.replace('\u00a0', ' ')
        assertTrue(said, "14:02 – 14:20" in said && "Não é um diagnóstico" in said)
        while (shadowOf(app).nextStartedActivity != null) Unit
        band.openOnPhone(id)
        val opened = mutableListOf<Intent>()
        assertTrue(await { shadowOf(app).nextStartedActivity?.let(opened::add) == true })
        RouteRequest.take(opened.single())
        assertSees("Não é um diagnóstico")
        assertSees("14:02 – 14:20")
        // The next one of the day is said on the phone without a sound, and the wrist stays quiet.
        rhythm(at(14, 40), at(14, 48))
        sync()
        assertTrue("still ${told()}", await { "14:40 – 14:48" in told().single() })
        settle(1_000)
        assertEquals(1, buzzes())
    }

    @Test
    fun `at night the wrist isn't woken`() {
        atHour(3)
        for (minute in 0..50) band.memory.add(at(2, minute), BandMinute(heartRate = 60 + minute % 5))
        use()
        read(null)
        rhythm(at(2, 2), at(2, 20))
        sync()
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        settle(1_000)
        assertEquals(0, buzzes())
    }

    /** Of another model nobody knows that it keeps quiet: told by both, it would buzz twice. */
    @Test
    fun `a band that isn't known to keep quiet is left to tell it by itself`() {
        band.model = SimulatedBand.ANOTHER
        useInTheAfternoon()
        rhythm(at(14, 2), at(14, 20))
        sync()
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        settle(1_000)
        assertEquals(0, buzzes())
    }

    /** Turns the check on in the settings of the heart, which stay open. */
    private fun turnOn() {
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees("Verificar ritmo irregular")
        assertSees("em teste")
        choose("true")
        assertSees("A pulseira aceitou, mas não devolve o valor")
    }

    /** Presses the switch of the check, and waits for the band to take the choice, which is to be [what]. */
    private fun choose(what: String) {
        find("Verificar ritmo irregular") { it.config.contains(SemanticsProperties.ToggleableState) }.config[SemanticsActions.OnClick].action!!()
        assertTrue(await { app.features.settingMemory.takenBy(BandSettingsSync.IRREGULAR_RHYTHM)?.second?.what == what })
    }

    @Test
    fun `the check is being tested until the band notices something after it was turned on`() {
        useInTheAfternoon()
        turnOn()
        // It was looking already, so this doesn't tell whether it took the choice.
        rhythm(at(14, 2), at(14, 20))
        sync()
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        settle(1_000)
        assertTrue(sees("em teste"))
        val now = System.currentTimeMillis() / 1000
        rhythm(now + 1, now + 600)
        sync()
        assertGone("em teste")
        assertSees("A pulseira aceitou, mas não devolve o valor")
    }

    @Test
    fun `what another band notices is no proof for the one that was asked`() {
        useInTheAfternoon()
        turnOn()
        val now = System.currentTimeMillis() / 1000
        spare.memory.kept.add(BandOccurrence(kind = 5, start = now + 1, end = now + 600))
        // Nothing is told of before it begins, and the phone reads it as soon as the band is there.
        assertTrue(await { System.currentTimeMillis() / 1000 > now })
        spare.takesOver(band)
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        band.takesOver(spare)
        assertSees("A pulseira aceitou, mas não devolve o valor")
        settle(1_000)
        assertTrue(sees("em teste"))
    }

    @Test
    fun `nor is what the band notices after it was told to stop`() {
        useInTheAfternoon()
        turnOn()
        choose("false")
        val now = System.currentTimeMillis() / 1000
        rhythm(now, now + 600)
        sync()
        assertTrue("not told: ${shade()}", await { told().size == 1 })
        settle(1_000)
        assertTrue(sees("em teste"))
    }

    private fun SimulatedBand.takesOver(other: SimulatedBand) {
        val before = syncer.status.value.lastSyncMillis
        other.carryAway()
        turnOn()
        read(before)
    }
}
