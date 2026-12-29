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
import club.touchtech.openmemeband.ui.hometest.BalancePage.Turn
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
    private fun tried(day: LocalDate, seconds: Double, eyes: OneLegStand.Eyes = OPEN, minute: Int = 0, leg: OneLegStand.Leg = RIGHT, sway: Double? = null) =
        OneLegTry(at(minute, day), eyes, leg, seconds, sway)

    private fun at(minute: Int, day: LocalDate = this.day) = day.atTime(22, minute).atZone(zone).toEpochSecond()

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

    @Test
    fun `the swaying is that of the best try, beside the last time that it was told`() {
        val before = tried(day.minusDays(9), 40.0, sway = 0.114)
        val another = tried(day.minusDays(3), 41.0)
        val page = page(before, another, tried(day, 30.0, sway = 0.2), tried(day, 42.0, minute = 3, sway = 0.0951))
        assertEquals(BalancePage.Swayed(0.0951, 0.114, day.minusDays(9)), page.swayed(page.sessions[0], OPEN))
        assertNull("nobody held the phone against the chest", page.swayed(page.sessions[1], OPEN))
        assertEquals(BalancePage.Swayed(0.114, null, null), page.swayed(page.sessions[2], OPEN))
        assertNull(page.swayed(page.sessions[0], CLOSED))
    }

    @Test
    fun `whoever stopped halfway can go on with the test for half an hour`() {
        val made = arrayOf(tried(day, 20.0), tried(day, 21.0, minute = 2))
        assertEquals(BalancePage.Next.Begin, page().next(at(0)))
        assertEquals(BalancePage.Next.GoOn, page(*made).next(at(3)))
        assertEquals(BalancePage.Next.GoOn, page(*made).next(at(32)))
        assertEquals(BalancePage.Next.Begin, page(*made).next(at(33)))
    }

    @Test
    fun `a test that is complete waits half an hour for the next one`() {
        val made = Array(6) { tried(day, 20.0, if (it < 3) OPEN else CLOSED, minute = 2 * it) }
        assertEquals("the last try was at ten past", BalancePage.Next.Rest(until = at(41)), page(*made).next(at(12)))
        assertEquals(BalancePage.Next.Rest(until = at(41)), page(*made).next(at(40)))
        assertEquals(BalancePage.Next.Begin, page(*made).next(at(41)))
    }

    @Test
    fun `the tries of a test are counted for each kind of eyes`() {
        val now = at(20)
        assertEquals("nobody has begun", Turn(1, OPEN), page().turn(now))
        assertEquals("the last test is over", Turn(1, OPEN), page(tried(day.minusDays(1), 20.0), tried(day.minusDays(1), 20.0, minute = 2)).turn(now))
        val open = listOf(tried(day, 20.0), tried(day, 25.0, minute = 2), tried(day, 22.0, minute = 4))
        assertEquals(Turn(3, OPEN), page(*open.take(2).toTypedArray()).turn(now))
        assertEquals(Turn(1, CLOSED), page(*open.toTypedArray()).turn(now))
        assertEquals("after a whole minute there is nothing left to try", Turn(1, CLOSED), page(tried(day, 60.0)).turn(now))
        val closed = List(3) { tried(day, 5.0, CLOSED, minute = 6 + it) }
        assertEquals(Turn(3, CLOSED), page(*open.toTypedArray(), *closed.take(2).toTypedArray()).turn(now))
        assertNull(page(*open.toTypedArray(), *closed.toTypedArray()).turn(now))
    }

    @Test
    fun `a try is told by its number among those of its kind`() {
        val open = List(3) { tried(day, 20.0, minute = it) }
        val closed = List(2) { tried(day, 5.0, CLOSED, minute = 6 + it) }
        val page = page(tried(day.minusDays(1), 20.0), *closed.toTypedArray(), *open.toTypedArray())
        assertEquals(listOf(1, 2, 3), open.map(page::number))
        assertEquals(listOf(1, 2), closed.map(page::number))
    }

    @Test
    fun `a try counts before the file has it, and once when it does`() {
        val before = page(tried(day, 20.0))
        val made = tried(day, 25.0, minute = 2)
        assertEquals(Turn(3, OPEN), before.with(made).turn(at(3)))
        assertEquals(before.with(made), before.with(made).with(made))
    }
}
