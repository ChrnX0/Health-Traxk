package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Average
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg.LEFT
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg.RIGHT
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Place
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BalancePageTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val birthday = LocalDate.of(1970, 5, 20)
    private val man = UserProfile(heightCm = 178, weightKg = 82f, birthday = birthday, sex = 1)
    private val day = LocalDate.of(2026, 12, 25)

    /** Late in the evening, when it is another day already in Greenwich. */
    private fun tried(day: LocalDate, seconds: Double, eyes: OneLegStand.Eyes = OPEN, minute: Int = 0, leg: OneLegStand.Leg = RIGHT) =
        OneLegTry(day.atTime(22, minute).atZone(zone).toEpochSecond(), eyes, leg, seconds)

    private fun page(vararg tries: OneLegTry, profile: UserProfile? = man) = BalancePage(tries.toList(), profile, zone)

    private fun BalancePage.latest(eyes: OneLegStand.Eyes = OPEN) = sessions.first().let { held(it, eyes) }

    @Test
    fun `a time stands among the people of the age that the person had on that day`() {
        val turned = birthday.withYear(2026)
        val page = page(tried(turned.minusDays(1), 45.0), tried(turned, 45.0))
        assertEquals(listOf(Place(25, 25), Place(20, 20)), page.sessions.map { page.held(it, OPEN)?.place })
        assertEquals("women hold for less long", listOf(20, 25), listOf(1, 2).map { page(tried(turned, 40.0), profile = man.copy(sex = it)).latest()?.place?.least })
    }

    @Test
    fun `the best try of a session is the one that is told`() {
        val best = tried(day, 31.0, minute = 2, leg = LEFT)
        val page = page(tried(day, 20.0), best, tried(day, 25.5, minute = 4), tried(day, 6.1, CLOSED, minute = 6))
        assertEquals(best, page.latest()?.tried)
        assertEquals(6.1, page.latest(CLOSED)?.tried?.seconds)
        assertNull("nobody tried it with closed eyes", page(best).latest(CLOSED))
    }

    @Test
    fun `where nobody measured the places it is told by the average of the age`() {
        val closed = page(tried(day, 6.0, CLOSED)).latest(CLOSED)
        assertNull(closed?.place)
        assertEquals(Average(50..59, 8.3), closed?.average)
        val young = page(tried(day, 45.0), profile = man.copy(birthday = LocalDate.of(1990, 1, 1))).latest()
        assertNull(young?.place)
        assertEquals(Average(18..39, 44.7), young?.average)
        assertNull("one of the two is enough", page(tried(day, 45.0)).latest()?.average)
    }

    @Test
    fun `how many of that age cannot hold ten seconds goes with open eyes alone`() {
        assertEquals(8, page(tried(day, 45.0)).latest()?.unable)
        assertNull(page(tried(day, 6.0, CLOSED)).latest(CLOSED)?.unable)
    }

    @Test
    fun `without a profile there is the time alone`() {
        val held = page(tried(day, 45.0), profile = null).latest()
        assertEquals(BalancePage.Held(tried(day, 45.0), place = null, average = null, unable = null, change = null), held)
    }

    @Test
    fun `the change is from the last session that has a try with the same eyes`() {
        val first = tried(day.minusDays(30), 20.4)
        val closed = tried(day.minusDays(7), 5.0, CLOSED)
        val page = page(first, closed, tried(day, 23.1), tried(day, 4.4, CLOSED, minute = 3))
        assertEquals(Change(2.7, day.minusDays(30), sure = false), page.latest()?.change)
        assertEquals(Change(-0.6, day.minusDays(7), sure = false), page.latest(CLOSED)?.change)
        assertNull("nothing came before the first", page.held(page.sessions.last(), OPEN)?.change)
    }

    @Test
    fun `only a change that chance alone doesn't make is a sure one`() {
        assertEquals(true, page(tried(day.minusDays(1), 20.0), tried(day, 44.2)).latest()?.change?.sure)
        assertEquals(false, page(tried(day.minusDays(1), 20.0), tried(day, 44.0)).latest()?.change?.sure)
        assertEquals(true, page(tried(day.minusDays(1), 44.2), tried(day, 20.0)).latest()?.change?.sure)
    }

    @Test
    fun `the chart begins with the oldest of the last twelve sessions`() {
        val page = page(*Array(15) { tried(day.minusDays(it.toLong()), 10.0 + it) })
        assertEquals((21 downTo 10).map { it.toDouble() }, page.charted.map { it.best(OPEN)?.seconds })
    }

    @Test
    fun `the leg is offered that was stood on last`() {
        assertEquals(LEFT, page(tried(day, 9.0, leg = LEFT), tried(day.minusDays(1), 9.0)).leg)
        assertEquals(RIGHT, page().leg)
    }
}
