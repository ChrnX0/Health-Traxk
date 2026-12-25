package club.touchtech.openmemeband.protocol.omron

import club.touchtech.openmemeband.protocol.hex
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class OmronMemoryTest {
    private val weighing = hex("a06c5b948a6c401a6327503a6d290e1f1255324612b4c0000019a060ffff9e61")
    private val pressure = hex("5b781a4819d71b42000014006996")

    /** The real weighing, on another day of October and with another number. */
    private fun weighed(number: Int, day: Int, minute: Int = 39) = weighing.withBits(192, 16, number).withBits(96, 5, day).withBits(74, 6, minute)

    private fun measured(day: Int) = pressure.withBits(38, 5, day)

    private val nothing = ByteArray(32) { -1 }

    private fun places(count: Int, vararg records: Pair<Int, ByteArray?>): List<ByteArray?> =
        List(count) { place -> records.firstOrNull { it.first == place }.let { if (it == null) nothing.copyOf(records.first { r -> r.second != null }.second!!.size) else it.second } }

    private fun numbers(found: OmronFound) = found.records.map { (it.reading as BodyReading).number }

    @Test
    fun `what a person has comes from the oldest to the newest, also when the memory went round`() {
        // The 31st took the first place, and the 32nd the second one.
        val all = List(30) { place -> if (place < 2) weighed(31 + place, 20 + place) else weighed(1 + place, 1 + place / 2, place) }
        val found = OmronModel.SCALE.find(OmronShelf(1, 30), all)
        assertEquals((3..32).toList(), numbers(found))
        assertEquals(1, found.records.last().place)
        assertContentEquals(all[1], found.records.last().bytes)
        assertEquals(0, found.broken)
    }

    @Test
    fun `two in the same minute keep the order that they were taken in`() {
        assertEquals(listOf(8, 9), numbers(OmronModel.SCALE.find(OmronShelf(0, 30), places(30, 29 to weighed(8, 5), 0 to weighed(9, 5)))))
    }

    @Test
    fun `a spoiled one is counted, and takes nothing from the others`() {
        val found = OmronModel.SCALE.find(OmronShelf(2, 30), places(30, 0 to weighed(1, 1), 1 to weighed(2, 2).withBits(0, 12, 900), 2 to weighed(3, 3)))
        assertEquals(listOf(1, 3), numbers(found))
        assertEquals(1, found.broken)
    }

    @Test
    fun `a place that wasn't read is neither empty nor spoiled`() {
        val found = OmronModel.SCALE.find(OmronShelf(1, 30), places(30, 0 to null, 1 to weighed(2, 2)))
        assertEquals(listOf(2), numbers(found))
        assertEquals(0, found.broken)
        assertEquals(1, found.unread)
    }

    @Test
    fun `weighings that somebody deleted on the scale stay out, although they are still written there`() {
        // Somebody took six, deleted all of them, and then came two more.
        val left = places(30, 0 to weighed(1, 20), 1 to weighed(2, 21), 2 to weighed(3, 3), 3 to weighed(4, 4), 4 to weighed(5, 5), 5 to weighed(6, 6))
        assertEquals(listOf(1, 2), numbers(OmronModel.SCALE.find(OmronShelf(1, 30), left)))
        assertEquals(emptyList(), numbers(OmronModel.SCALE.find(OmronShelf(null, 0), left)))
    }

    @Test
    fun `older ones stay when the clock of the scale went back, as it does with new batteries`() {
        val back = places(30, 0 to weighed(1, 20), 1 to weighed(2, 21), 2 to weighed(3, 1))
        assertEquals(listOf(3, 1, 2), numbers(OmronModel.SCALE.find(OmronShelf(2, 30), back)))
    }

    @Test
    fun `with no index every place counts`() {
        assertEquals(listOf(1, 2), numbers(OmronModel.SCALE.find(null, places(30, 0 to weighed(1, 20), 1 to weighed(2, 21)))))
    }

    @Test
    fun `measurements deleted on the monitor stay out too`() {
        val left = places(100, 0 to measured(20), 1 to measured(21), 2 to measured(3), 3 to measured(4))
        val found = OmronModel.PRESSURE.find(OmronShelf(1, 2), left)
        assertEquals(listOf(20, 21), found.records.map { it.reading.at.dayOfMonth })
        assertEquals(LocalDateTime.of(2026, 6, 21, 23, 45, 2), found.records.last().reading.at)
    }
}
