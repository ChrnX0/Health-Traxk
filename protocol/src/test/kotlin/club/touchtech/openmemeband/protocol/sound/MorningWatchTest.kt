package club.touchtech.openmemeband.protocol.sound

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** When the app stops listening by itself. To stop in the middle of a night loses the rest of it, and to stop late only spends battery. */
class MorningWatchTest {
    /** Goes through a night by its minutes, and says in which of them the person is taken for up. Null when they never are. */
    private fun up(next: (Int) -> Int? = { null }, asleep: (Int) -> Boolean? = { null }, inUse: (Int) -> Boolean = { false }): Int? {
        val watch = MorningWatch()
        return (1..12 * 60).firstOrNull { watch.up(BED + it * 60, inUse(it), asleep(it), next(it)?.let { minute -> BED + minute * 60 }) }
    }

    @Test
    fun `a phone in use for most of half an hour is of somebody who is up`() {
        assertEquals(420, up { it > 400 })
        // They put it down now and then.
        assertEquals(430, up { it > 400 && it % 3 != 0 })
        // Less than that is a look at the time, or some reading by whoever doesn't sleep.
        assertNull(up { it in 401..419 })
        assertNull(up { it > 300 && it % 2 == 0 })
    }

    @Test
    fun `nobody is up in the first hours`() {
        assertEquals(240, up { true })
        assertNull(up { it < 220 })
        assertEquals(240, up(next = { minute -> 60.takeIf { minute < it } }) { it < 239 && it > 230 })
    }

    @Test
    fun `while the band says that its wearer sleeps, a phone in use is in other hands`() {
        assertEquals(501, up(asleep = { it <= 500 }) { it > 300 })
    }

    @Test
    fun `after the phone's alarm little is enough, once it isn't put off any more`() {
        assertEquals(420, up(next = { minute -> 400.takeIf { minute < it } }) { it in 401..405 })
        assertEquals(439, up(next = { minute -> listOf(400, 410, 419).firstOrNull { minute < it } }) { it in 411..415 })
        // Awake by the band, without a look at the phone.
        assertEquals(420, up(next = { minute -> 400.takeIf { minute < it } }, asleep = { it < 402 }))
        // Who sleeps on after it is still heard.
        assertNull(up(next = { minute -> 400.takeIf { minute < it } }, asleep = { true }))
        assertNull(up(next = { minute -> 400.takeIf { minute < it } }))
    }

    @Test
    fun `the band alone is believed after an hour awake, and not in the middle of the night`() {
        assertEquals(460, up(asleep = { it <= 400 }))
        assertEquals(360, up(asleep = { it <= 250 }))
        assertEquals(560, up(asleep = { it !in 250..340 && it <= 500 }))
        // Nothing said for a while is neither awake nor asleep.
        assertEquals(490, up(asleep = { minute -> if (minute in 410..439) null else minute <= 400 }))
    }

    @Test
    fun `a band that never said asleep lies somewhere else`() {
        assertNull(up(asleep = { false }))
        assertNull(up(next = { minute -> 400.takeIf { minute < it } }, asleep = { false }))
    }

    private companion object {
        const val BED = 1_798_340_000L
    }
}
