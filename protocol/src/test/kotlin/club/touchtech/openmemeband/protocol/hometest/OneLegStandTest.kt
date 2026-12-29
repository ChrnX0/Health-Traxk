package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OneLegStandTest {
    private fun place(seconds: Double, sex: Int, age: Int): Place = assertNotNull(OneLegStand.place(seconds, sex, age), "$seconds s, sex $sex, $age years")

    /** Lines of the tables 5 and 6 of the study's appendix, for 5, 10, 20, 25, 50, 75, 80, 90 and 95 in 100. */
    @Test
    fun `each time of the study stands where the study says`() {
        fun check(sex: Int, age: Int, vararg marks: Pair<Int, Double>) = marks.forEach { (share, seconds) ->
            assertEquals(share, place(seconds, sex, age).least, "$seconds s, sex $sex, $age years")
        }
        check(MAN, 45, 5 to 15.7, 10 to 45.5)
        check(MAN, 54, 5 to 8.6, 10 to 18.2, 20 to 44.6, 25 to 56.2)
        check(MAN, 65, 5 to 3.5, 10 to 5.7, 20 to 13.5, 25 to 17.7, 50 to 52.4)
        check(MAN, 78, 5 to 1.9, 10 to 2.7, 20 to 4.2, 25 to 5.1, 50 to 12.9, 75 to 34.9, 80 to 41.5, 90 to 57.7)
        check(WOMAN, 45, 5 to 11.8, 10 to 27.9)
        check(WOMAN, 60, 5 to 5.7, 10 to 11.1, 20 to 24.2, 25 to 29.9)
        check(WOMAN, 71, 5 to 2.8, 10 to 3.8, 20 to 7.0, 25 to 8.3, 50 to 23.7, 75 to 52.8, 80 to 59.8)
        check(WOMAN, 83, 5 to 0.9, 10 to 1.5, 20 to 1.8, 25 to 2.5, 50 to 5.1, 75 to 12.2, 80 to 18.0, 90 to 46.9)
    }

    @Test
    fun `between two times of the study it stands between them, and no closer than by fives`() {
        // Of the men of 65, 25 in 100 hold for less than 17.7 s and 50 for less than 52.4 s.
        assertEquals(Place(35, 35), place(30.0, MAN, 65))
        assertEquals(Place(45, 45), place(45.0, MAN, 65))
    }

    @Test
    fun `under the lowest time it tells only that fewer than five in a hundred do worse`() {
        assertEquals(Place(0, 5), place(3.4, MAN, 65))
        assertEquals(Place(0, 5), place(0.4, WOMAN, 85))
    }

    @Test
    fun `whoever holds to the end is told between how many and how many don't`() {
        assertEquals(Place(50, 75), place(60.0, MAN, 65))
        assertEquals(Place(10, 20), place(60.0, MAN, 45))
        assertEquals(Place(25, 50), place(60.0, WOMAN, 55))
        assertEquals(Place(90, 95), place(60.0, WOMAN, 80))
    }

    /** At the oldest ages the study's own lines cross, each having been fitted by itself. */
    @Test
    fun `a longer time never stands lower, at any age`() = listOf(MAN, WOMAN).forEach { sex ->
        OneLegStand.COMPARED_AGES.forEach { age ->
            val places = (1..600).map { place(it / 10.0, sex, age) }
            assertEquals(places.map { it.least }.sorted(), places.map { it.least }, "sex $sex, $age years")
            assertEquals(places.map { it.most }.sorted(), places.map { it.most }, "sex $sex, $age years")
            assertTrue(places.all { it.least <= it.most && it.least % 5 == 0 && it.most % 5 == 0 })
        }
    }

    @Test
    fun `the older the people, the higher the same time stands`() = listOf(MAN, WOMAN).forEach { sex ->
        val places = OneLegStand.COMPARED_AGES.map { place(20.0, sex, it).least }
        assertEquals(places.sorted(), places)
        assertTrue(places.first() <= 10 && places.last() >= 75, "$places")
    }

    @Test
    fun `people whom the study doesn't tell of have no place`() {
        assertNull(OneLegStand.place(30.0, MAN, 44))
        assertNull(OneLegStand.place(30.0, MAN, 86))
        assertNull(OneLegStand.place(30.0, 0, 60))
        assertNull(OneLegStand.place(30.0, 3, 60))
    }

    @Test
    fun `what healthy people of an age hold on average`() {
        assertEquals(OneLegStand.Average(18..39, 44.7), OneLegStand.average(Eyes.OPEN, 18))
        assertEquals(OneLegStand.Average(40..49, 41.9), OneLegStand.average(Eyes.OPEN, 44))
        assertEquals(OneLegStand.Average(80..99, 9.4), OneLegStand.average(Eyes.OPEN, 90))
        assertEquals(OneLegStand.Average(18..39, 15.2), OneLegStand.average(Eyes.CLOSED, 39))
        assertEquals(OneLegStand.Average(50..59, 8.3), OneLegStand.average(Eyes.CLOSED, 50))
        assertEquals(OneLegStand.Average(70..79, 3.1), OneLegStand.average(Eyes.CLOSED, 79))
        assertNull(OneLegStand.average(Eyes.CLOSED, 17))
        assertNull(OneLegStand.average(Eyes.OPEN, 100))
    }

    @Test
    fun `ten seconds are told of between 51 and 75 years`() {
        assertEquals(listOf(null, 5, 5, 8, 18, 37, 54, 54, null), listOf(50, 51, 55, 56, 65, 66, 71, 75, 76).map(OneLegStand::unableToHoldTen))
    }

    @Test
    fun `two times of the same person differ by chance up to what was measured`() {
        assertEquals(false, OneLegStand.differ(20.0, 44.0))
        assertEquals(listOf(true, true), listOf(OneLegStand.differ(20.0, 44.1), OneLegStand.differ(3.2, 27.3)), "24.1 is what was measured, and is over 24")
        assertEquals(true, OneLegStand.differ(50.0, 20.0))
    }

    private companion object {
        const val MAN = 1
        const val WOMAN = 2
    }
}
