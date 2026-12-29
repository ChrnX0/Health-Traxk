package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkDone.Course
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.ui.hometest.WalkPage.Stands
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WalkPageTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val man = UserProfile(heightCm = 178, weightKg = 78f, birthday = LocalDate.of(1986, 12, 25), sex = 1)
    private val day = LocalDate.of(2026, 12, 25)

    /** Late in the evening, when it is another day already in Greenwich. */
    private fun at(day: LocalDate, hour: Int = 22, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()

    private fun walk(at: Long, metres: Double, course: Course? = null, steps: Int? = null, effort: Int? = null) = WalkDone(
        at,
        Walked(metres, List(6) { metres / 6 }, stops = 0, stoppedS = 0, hilly = false, MetricQuality(MetricQuality.Grade.GOOD, 300, 98)),
        WalkBody.Told(before = 70, end = 110, highest = 114, drop = null, steps = steps),
        course,
        effort,
    )

    private fun page(vararg walks: WalkDone, profile: UserProfile? = man, weighed: Map<Long, Double> = emptyMap()) = WalkPage(walks.toList(), profile, weighed, zone)

    private fun WalkPage.latest() = result(sessions.first().best)

    @Test
    fun `the longest walk of a session is its result`() {
        val best = walk(at(day, 10), 602.0)
        val page = page(best, walk(at(day, 11), 588.0), walk(at(day.minusDays(1)), 640.0))
        assertEquals(best, page.latest().walk)
        assertEquals("of two, it is the one that counts", 2 to true, page.latest().let { it.walks to it.counts })
        val other = page.result(page.walks[1])
        assertEquals(2 to false, other.walks to other.counts)
        assertEquals("640 metres the day before", -38.0, page.latest().change?.by)
        assertNull("only what counts is held against the last time", other.change)
        assertNotNull(other.expected)
        assertEquals("alone on its day", 1 to true, page.result(page.walks[2]).let { it.walks to it.counts })
    }

    @Test
    fun `what is expected goes by the age and the weight of that day`() {
        val before = at(day.minusDays(1))
        val then = at(day)
        val page = page(walk(before, 600.0), walk(then, 600.0), weighed = mapOf(before to 90.0))
        assertEquals("the birthday changes the age, and the profile tells the weight", SixMinuteWalk.expected(1, 40, 178.0, 78.0), page.latest().expected)
        assertEquals(SixMinuteWalk.expected(1, 39, 178.0, 90.0), page.result(page.walks.first()).expected)
        assertNull(page(walk(then, 600.0), profile = null).latest().expected)
    }

    @Test
    fun `a walk is a share of what is expected, and stands within what nine in ten walk or outside it`() {
        fun of(metres: Double) = page(walk(at(day), metres)).latest().let { it.percent to it.stands }
        assertEquals("from 503 to 757 metres, and 630 on average", listOf(503, 757, 630), page(walk(at(day), 600.0)).latest().expected?.run { listOf(least, most, metres).map { it.roundToInt() } })
        assertEquals(100 to Stands.WITHIN, of(630.0))
        assertEquals(95 to Stands.WITHIN, of(600.0))
        // By the metres that are shown: nobody reads that 503 is under 503.
        assertEquals(listOf(Stands.BELOW, Stands.WITHIN, Stands.WITHIN, Stands.ABOVE), listOf(502.4, 502.6, 757.4, 757.6).map { of(it).second })
        assertEquals(null to null, page(walk(at(day), 600.0), profile = null).latest().let { it.percent to it.stands })
    }

    @Test
    fun `the change is that of the metres that are shown, from the last session measured alike`() {
        val page = page(
            walk(at(day.minusDays(60)), 590.6), walk(at(day.minusDays(30)), 480.0, Course(30.0, 16)), walk(at(day), 612.4),
        )
        assertEquals("612 and 591", Change(21.0, day.minusDays(60), sure = false), page.latest().change)
        assertNull("the first on a course", page.result(page.walks[1]).change)
        assertNull(page.result(page.walks.first()).change)
        assertEquals(true, page(walk(at(day.minusDays(1)), 500.0), walk(at(day), 598.0)).latest().change?.sure)
        assertEquals(false, page(walk(at(day.minusDays(1)), 500.0), walk(at(day), 597.0)).latest().change?.sure)
        // Nobody reads that 98 metres are fewer than 97.
        assertEquals("590 and 688", Change(98.0, day.minusDays(1), sure = true), page(walk(at(day.minusDays(1)), 590.4), walk(at(day), 687.6)).latest().change)
    }

    @Test
    fun `the first walk of all asks for a second one, after half an hour of rest and on the same afternoon`() {
        val first = at(day, 14)
        val page = page(walk(first, 590.0))
        val rested = first + 36 * 60
        assertEquals(rested, page.again(now = first + 7 * 60))
        assertEquals("it may be late for it", rested, page.again(now = first + 3 * 3600))
        assertNull("then it would be another session", page.again(now = first + 3 * 3600 + 1))
        assertNull("the clock was put back", page.again(now = first - 60))
        assertNull("two were done", page(walk(first, 590.0), walk(rested, 610.0)).again(now = rested + 600))
        assertNull("not the first time", page(walk(at(day.minusDays(9)), 590.0), walk(first, 590.0)).again(now = first + 600))
        assertNull(page().again(first))
    }

    @Test
    fun `the chart has the last twelve sessions measured as the latest one was, the oldest first`() {
        val outdoors = Array(15) { walk(at(day.minusDays(2L * it)), 600.0 - it) }
        val page = page(*outdoors, walk(at(day.minusDays(1)), 480.0, Course(30.0, 16)))
        assertEquals((589..600).map { it.toDouble() }, page.charted.map { it.best.walked.metres })
        assertEquals("the one on a course", true, page.otherwise)
        val course = page(*outdoors, walk(at(day.plusDays(1)), 480.0, Course(30.0, 16)))
        assertEquals(listOf(480.0), course.charted.map { it.best.walked.metres })
        assertEquals("older ones have no room, and that needs no word", false, page(*outdoors).otherwise)
    }

    @Test
    fun `how hard it was is asked of the newest walk, for two weeks`() {
        val old = walk(at(day.minusDays(3)), 590.0)
        val new = walk(at(day), 600.0)
        assertEquals(new, page(old, new).unrated(now = new.at + 14 * 86_400))
        assertNull(page(old, new).unrated(now = new.at + 14 * 86_400 + 361))
        assertNull("the older one is left in peace", page(old, new.copy(effort = 4)).unrated(now = new.at + 600))
        assertNull(page().unrated(new.at))
    }

    @Test
    fun `the distance tells the speed, and steps the cadence and the length of each`() {
        assertEquals(6.12, walk(at(day), 612.0).kmh, 1e-9)
        assertEquals(120, walk(at(day), 612.0, steps = 720).cadence)
        assertEquals(0.85, walk(at(day), 612.0, steps = 720).stepM!!, 1e-9)
        assertNull(walk(at(day), 612.0).cadence)
        assertNull(walk(at(day), 612.0).stepM)
        assertNull("no step taken", walk(at(day), 612.0, steps = 0).stepM)
    }
}
