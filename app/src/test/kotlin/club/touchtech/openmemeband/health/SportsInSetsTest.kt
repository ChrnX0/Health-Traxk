package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.Sports.Category
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.workouts.mayHaveSets
import club.touchtech.openmemeband.ui.workouts.tellsItsEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** After which workouts somebody is asked for the sets. A strength sport that comes new to the table has to be told apart here too. */
class SportsInSetsTest {
    @Test
    fun `every strength sport is done in sets but three, and no other sport is`() {
        val (strength, others) = SportCodes.all.partition { it.category == Category.STRENGTH }
        assertEquals(listOf("Battle rope", "Gymnastics", "Indoor rock climbing"), strength.filter { !it.inSets }.map { it.name }.sorted())
        assertEquals(emptyList<String>(), others.filter { it.inSets }.map { it.name })
    }

    @Test
    fun `nobody is asked after a sport that the table has no name for`() {
        assertEquals(listOf(Category.STRENGTH to false), listOfNotNull(SportCodes.byCode(350)).map { it.category to it.inSets })
    }

    /** For as long as they may, that the workout before has ended doesn't make a session over. */
    @Test
    fun `sets may be done in what goes on, unless it is known to be something else`() {
        fun mayHaveSets(sport: Int?, running: Boolean = true, lostAt: Long? = null) = PhoneGps.State(running = running, sport = sport, lostAt = lostAt).mayHaveSets()
        assertEquals(listOf(true, true, true), listOf(308, Sports.FREESTYLE, null).map { mayHaveSets(it) })
        assertEquals("a run, and one of a sport with no sets", listOf(false, false), listOf(1, 300).map { mayHaveSets(it) })
        assertTrue("out of reach it may still go on", mayHaveSets(308, running = false, lostAt = 5))
        assertFalse(mayHaveSets(308, running = false))
    }

    /** Then nobody has to end the session by hand: it is over with the workout. */
    @Test
    fun `the end of a workout done in sets is told for as long as somebody hears it`() {
        fun tellsItsEnd(sport: Int?, running: Boolean = true, lostAt: Long? = null, byPhone: Boolean = false) =
            PhoneGps.State(running = running, sport = sport, lostAt = lostAt, byPhone = byPhone).tellsItsEnd()
        assertTrue(tellsItsEnd(308))
        assertTrue("one that the band says no more of than that it goes on", tellsItsEnd(null))
        assertFalse("a run says nothing of the sets", tellsItsEnd(1))
        assertFalse("nothing goes on", tellsItsEnd(308, running = false))
        assertFalse("out of reach nobody knows whether it still does", tellsItsEnd(308, running = false, lostAt = 5))
        assertTrue("one begun on the phone goes on there", tellsItsEnd(308, lostAt = 5, byPhone = true))
    }

    @Test
    fun `the strength log is told when a workout went on, and whether it had sets`() {
        fun workout(sport: Int) = HealthStore.Workout(1_000, 4_600, -12, sport, Sports.FREESTYLE, 3_500, null, 200, 118, 160, 80, null, null, null, null, null, null, null)
        assertEquals(StrengthLog.Recorded(1_000, 4_600, sets = true), workout(308).recorded())
        assertEquals(StrengthLog.Recorded(1_000, 4_600, sets = false), workout(1).recorded())
    }
}
