package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.HeldTime.Now.Over
import club.touchtech.openmemeband.protocol.hometest.HeldTime.Now.Running
import club.touchtech.openmemeband.protocol.hometest.HeldTime.Now.Waiting
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class HeldTimeTest {
    private val held = HeldTime()

    @Test
    fun `it counts while the finger is down and ends where it was lifted`() {
        assertEquals(Waiting, held.at(900))
        held.press(1_000)
        assertEquals(Running(0), held.at(1_000))
        assertEquals(Running(12_340), held.at(13_340))
        held.release(24_600)
        assertEquals(Over(23_600), held.at(30_000))
    }

    @Test
    fun `a finger that slips and is back at once has not let go`() {
        held.press(1_000)
        held.release(8_000)
        assertEquals(Running(7_100), held.at(8_100))
        held.press(8_249)
        held.release(20_000)
        assertEquals(Over(19_000), held.at(20_250))
    }

    @Test
    fun `a finger that stays away has let go when it left, and what it touches later changes nothing`() {
        held.press(1_000)
        held.release(8_000)
        held.press(8_250)
        assertEquals(Over(7_000), held.at(9_000))
        held.release(30_000)
        assertEquals(Over(7_000), held.at(31_000))
    }

    @Test
    fun `it ends by itself after a minute, however late somebody looks`() {
        held.press(1_000)
        assertEquals(Running(59_999), held.at(60_999))
        assertEquals(Over(60_000), held.at(61_000))
        held.release(63_000)
        assertEquals(Over(60_000), held.at(64_000))
    }

    @Test
    fun `whoever lets go just before the minute didn't reach it, and whose finger slips then did`() {
        held.press(0)
        held.release(59_900)
        assertEquals(Running(59_990), held.at(59_990))
        assertEquals(Over(59_900), held.at(60_200))

        val slipped = HeldTime()
        slipped.press(0)
        slipped.release(59_900)
        slipped.press(60_050)
        assertEquals(Over(60_000), slipped.at(60_100))
    }

    @Test
    fun `a second finger neither begins it anew nor ends it`() {
        held.press(1_000)
        held.press(5_000)
        assertEquals(Running(9_000), held.at(10_000))
    }

    @Test
    fun `less than a second is a touch by mistake`() {
        held.press(1_000)
        held.release(1_999)
        assertEquals(true, (held.at(3_000) as Over).tooShort)
        val real = HeldTime()
        real.press(1_000)
        real.release(2_000)
        assertEquals(false, (real.at(3_000) as Over).tooShort)
    }

    @Test
    fun `the time is told in tenths, and never as more than was held`() =
        assertEquals(listOf(4.3, 23.4, 59.9, 60.0), listOf(4_300L, 23_499L, 59_999L, 60_000L).map { Over(it).seconds })

    @Test
    fun `for whoever taps for another person there is no slipping`() {
        val taps = HeldTime(slipMs = 0)
        taps.press(1_000)
        taps.release(4_200)
        assertEquals(Over(3_200), taps.at(4_200))
    }

    /** However often anybody looks: the screen asks at every frame, and a busy phone leaves out many. */
    @Test
    fun `looking doesn't change what is measured`() = repeat(500) { seed ->
        val random = Random(seed)
        val events = generateSequence(0L to true) { (at, down) -> at + random.nextLong(1, if (down) 9_000 else 500) to !down }.take(random.nextInt(2, 30)).toList()
        val seldom = HeldTime()
        val often = HeldTime()
        events.zip(events.drop(1) + (events.last().first + 100_000 to true)).forEach { (event, next) ->
            listOf(seldom, often).forEach { if (event.second) it.press(event.first) else it.release(event.first) }
            generateSequence(event.first) { it + random.nextLong(1, 400) }.takeWhile { it < next.first }.take(60).forEach(often::at)
        }
        val end = events.last().first + 100_000
        assertEquals(seldom.at(end), often.at(end), "seed $seed: $events")
    }
}
