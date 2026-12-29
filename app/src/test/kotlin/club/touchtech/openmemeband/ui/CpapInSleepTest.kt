package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The night of the CPAP on the page of the sleep that the band recorded, and the way from one to the other. */
class CpapInSleepTest : RealCpap() {
    private val chart = "Cada pausa e a máscara, hora a hora"
    private val toNight = "Ver a noite do CPAP"
    private val toSleep = "Ver o sono desta noite"

    private fun sleep(ago: Long) = Route.Sleep(LocalDate.now().minusDays(ago))

    private fun page(ago: Long) {
        open(height = 9_000)
        go(sleep(ago))
    }

    /** The sleep page says all it has to say of a night. */
    private fun whole() {
        assertSees("Perguntar sobre esta noite")
        waitForReaders()
    }

    @Test
    fun `a night slept with the CPAP says what it noted in each stage`() {
        used(ago = 1)
        sleptInStages(ago = 1)
        signedIn()
        page(ago = 1)
        // The mask is in the chart just below, and in full on the page of the night.
        assertEquals(listOf("Eventos por hora 0,5", "Tempo de uso 7h 20m", "Obstrutiva"), under("CPAP", 3))
        assertEquals(
            listOf(
                "Hipopneia · 00:35 · 14 s · Leve", "Apneia obstrutiva · 02:10 · 18 s · Profundo", "Apneia central · 04:05 · 11 s · Leve",
                "Apneia obstrutiva · 04:50 · 26 s · REM", "RERA · 06:30 · 12 s · Leve",
            ),
            tips(chart),
        )
        assertEquals(listOf("Profundo 1 evento em 1h 30m", "Leve 2 eventos em 5h 00m", "REM 1 evento em 50 min"), under("Em cada estágio do sono", 3))
    }

    @Test
    fun `an afternoon with the mask on is told apart from the night, and the night's chart leaves it out`() {
        sleptInStages(ago = 1)
        // As at the end of the night before, which is when the CPAP's day still was this one.
        val nap = at("14:54", 1, "07:30")
        val times = listOf(nap to nap + 30 * 60, nap + 7_200 to nap + 7_200 + 47 * 60, at("23:50", 1, "07:30") to at("03:10", 1, "07:30"), at("03:20", 1, "07:30") to at("07:20", 1, "07:30"))
        val machine = times.flatMap { (on, off) -> listOf(MachineEvent("maskOn", on), MachineEvent("maskOff", off)) }
        val pause = BreathingEvent("hypopnea", nap + 600, nap + 614, 14)
        app.features.health.store.putCpap(listOf(CpapNight(evening(1), usageMinutes = 440 + 77, ahi = 0.1, breathing = listOf(pause), machine = machine)))
        val told = "Em outras horas do dia, mais 1h 17m. A ResMed soma tudo, 8h 37m, e os eventos por hora são dessa soma."
        page(ago = 1)
        assertSees(told)
        assertEquals(listOf("em teste", "Eventos por hora 0,1", "Uso nesta noite 7h 20m"), under("CPAP", 3))
        assertSees("O CPAP não anotou nenhum evento nesta noite.")
        assertEquals(listOf("Máscara · 23:50 – 03:10 · 3h 20m", "Máscara · 03:20 – 07:20 · 4h 00m"), tips(chart))
        go(Route.CpapNight(evening(1)))
        assertSees(told)
        assertSees("Uso nesta noite")
        assertSees("23:50 – 07:20")
        // All that the CPAP noted is still on its own page.
        assertSees("14:54 – 15:24")
        assertSees("1 evento")
    }

    @Test
    fun `when myAir gave neither the use nor the events an hour, the card has when the mask was on`() {
        slept(ago = 1)
        val on = at("23:50", 1, "07:30")
        app.features.health.store.putCpap(listOf(CpapNight(evening(1), machine = listOf(MachineEvent("maskOn", on), MachineEvent("maskOff", on + 7 * 3600)))))
        page(ago = 1)
        assertEquals(listOf("em teste", "Máscara 23:50 – 06:50"), under("CPAP", 2))
    }

    @Test
    fun `the card is in testing until the way that its night came by has shown one that adds up`() {
        used(ago = 2)
        sleptInStages(ago = 2)
        sleptInStages(ago = 1)
        signedIn()
        // Too short for an event, so nothing in it shows that the machine is read right.
        bed.slept(ago = 1, "23:50" to 30)
        paired()
        page(ago = 1)
        assertEquals(listOf("em teste", "Eventos por hora 0,9", "Tempo de uso 30 min"), under("CPAP", 3))
        go(sleep(2))
        assertSees("Tempo de uso 7h 20m")
        assertEquals(listOf("Eventos por hora 0,5", "Tempo de uso 7h 20m"), under("CPAP", 2))
    }

    @Test
    fun `a night without the CPAP says nothing of it, and one that comes shows up`() {
        slept(ago = 1)
        slept(ago = 2)
        used(ago = 2)
        signedIn()
        page(ago = 1)
        whole()
        assertFalse("the night of another evening", sees(toNight) || sees(chart))
        used(ago = 1)
        readAgain()
        assertSees(toNight)
        assertSees(chart)
    }

    @Test
    fun `the sleep and the night of the CPAP lead to each other, and going back leaves both`() {
        used(ago = 1)
        used(ago = 2)
        sleptInStages(ago = 1)
        sleptInStages(ago = 2)
        signedIn()
        open(height = 9_000)
        go(Route.Sleep())
        whole()
        val last = nightNames().first()
        // The page goes from one night to another on its own, so its place in the pile doesn't say which one it shows.
        tap("Dia anterior")
        assertTrue(await { nightNames().first() != last })
        val name = nightNames().first()
        repeat(2) {
            tap(toNight)
            assertSees("Os números do CPAP")
            assertEquals(Route.CpapNight(evening(2)), pages().last())
            tap(toSleep)
            assertGone("Os números do CPAP")
            assertSees("Perguntar sobre esta noite")
            assertEquals(name, nightNames().first())
        }
        assertEquals(listOf<Route>(Route.Sleep()), pages())

        back()
        go(Route.CpapNight(evening(2)))
        repeat(2) {
            tap(toSleep)
            assertGone("Os números do CPAP")
            tap(toNight)
            assertSees("Os números do CPAP")
        }
        assertEquals(listOf<Route>(Route.CpapNight(evening(2))), pages())
    }

    /** The band was charging that night, and back on the wrist for a nap: the day has a page, and the CPAP was used in the night that it ended. */
    @Test
    fun `a day with only a nap has the night of the CPAP, without the nap's stages`() {
        val store = app.features.health.store
        val start = at("14:00", 1, "14:40")
        store.putSleep(HealthStore.Sleep(start, start + 2_400, -10_800, 0, 40, 0, 0, null, 55, 96, true), emptyList(), "nap")
        used(ago = 1)
        signedIn()
        page(ago = 1)
        assertTrue(tips(chart).let { it.size == 5 && it.first() == "Hipopneia · 00:35 · 14 s" })
        tap(toNight)
        assertSees("Os números do CPAP")
        assertFalse("a nap isn't the sleep of this night", sees(toSleep))
    }
}
