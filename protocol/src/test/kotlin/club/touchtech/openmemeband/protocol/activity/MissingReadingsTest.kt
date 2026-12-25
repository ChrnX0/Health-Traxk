package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BandUse.Charge
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Stretch
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Why
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import kotlin.test.Test
import kotlin.test.assertEquals

class MissingReadingsTest {
    private val midnight = 1_766_016_000L
    private val day = 86_400L

    /** The Unix time of an hour of the day looked at, which can be before it or after it. */
    private fun at(hour: Int, minute: Int = 0, second: Int = 0) = midnight + hour * 3_600L + minute * 60L + second

    private fun on(at: Long) = Line(1, "17", at, 0, "")
    private fun off(at: Long) = Line(1, "18", at, 0, "")
    private fun charge(at: Long, until: Long, from: Int, to: Int) = Line(3, "3", at, until - at, "$from,${if (to == 100) 2 else 1},$to,1,40,0")
    private fun turnedOff(at: Long) = Line(3, "15", at, 0, "1,1,0,0,0,0")
    private fun batteryEmpty(at: Long) = Line(3, "15", at, 0, "1,2,0,0,0,0")
    private fun restarted(at: Long) = Line(3, "15", at, 0, "2,0,0,0,0,0")

    /** A reading a minute, as a band on a wrist gives. */
    private fun worn(from: Long, to: Long) = (from until to step 60L).toList()

    private fun stretches(vararg bands: List<Line>, read: List<Long>, from: Long = midnight, to: Long = midnight + day) =
        MissingReadings.stretches(bands.toList(), from, to) { a, b -> read.filter { it in a until b }.minOrNull() }

    @Test
    fun `a time off the wrist says when it was`() {
        assertEquals(
            listOf(Stretch(at(8, 5, 40), at(9, 0, 10), Why.OFF_WRIST)),
            stretches(listOf(on(at(-20)), off(at(8, 5, 40)), on(at(9, 0, 10))), read = worn(at(-20), at(8, 6)) + worn(at(9, 1), at(24))),
        )
    }

    @Test
    fun `on the charger for most of it, that is what is told`() {
        assertEquals(
            listOf(Stretch(at(8, 5), at(9), Why.CHARGING, Charge(at(8, 6), at(8, 50), 35, 100, full = true))),
            stretches(listOf(on(at(-20)), off(at(8, 5)), charge(at(8, 6), at(8, 50), 35, 100), on(at(9))), read = worn(at(-20), at(8, 5)) + worn(at(9, 1), at(24))),
        )
    }

    @Test
    fun `a charge that took less than half of it is only told along`() {
        assertEquals(
            listOf(Stretch(at(1), at(8), Why.OFF_WRIST, Charge(at(1, 10), at(1, 40), 80, 100, full = true))),
            stretches(listOf(on(at(-20)), off(at(1)), charge(at(1, 10), at(1, 40), 80, 100), on(at(8))), read = worn(at(-20), at(1)) + worn(at(8), at(24))),
        )
    }

    @Test
    fun `a day has its own part of a stretch, and of the charges only what was made in it`() {
        val night = listOf(on(at(-20)), off(at(22)), charge(at(22, 5), at(23), 40, 90), on(at(31)))
        val read = worn(at(-20), at(22)) + worn(at(31), at(40))
        val charged = Charge(at(22, 5), at(23), 40, 90, full = false)
        assertEquals(listOf(Stretch(at(22), at(24), Why.OFF_WRIST, charged)), stretches(night, read = read))
        assertEquals(listOf(Stretch(at(24), at(31), Why.OFF_WRIST)), stretches(night, read = read, from = at(24), to = at(48)))
        assertEquals(emptyList(), stretches(night, read = read, from = at(48), to = at(72)))
    }

    @Test
    fun `a few minutes are nothing to tell`() {
        val read = worn(at(-20), at(8)) + worn(at(8, 11), at(24))
        assertEquals(emptyList(), stretches(listOf(on(at(-20)), off(at(8)), on(at(8, 9))), read = read))
        assertEquals(1, stretches(listOf(on(at(-20)), off(at(8)), on(at(8, 10))), read = read).size)
    }

    @Test
    fun `what hasn't ended is not told yet`() {
        assertEquals(emptyList(), stretches(listOf(on(at(-20)), off(at(8))), read = worn(at(-20), at(8))))
    }

    @Test
    fun `a band that ran out says so until it is back`() {
        val empty = listOf(on(at(-20)), batteryEmpty(at(15)), charge(at(19), at(20), 0, 80), on(at(20, 5)))
        assertEquals(
            listOf(Stretch(at(15), at(19), Why.BATTERY_EMPTY), Stretch(at(19), at(20, 5), Why.CHARGING, Charge(at(19), at(20), 0, 80, full = false))),
            stretches(empty, read = worn(at(-20), at(15)) + worn(at(20, 6), at(24))),
        )
    }

    @Test
    fun `one turned off is back at the first reading, when it notes nothing before`() {
        assertEquals(
            listOf(Stretch(at(2), at(7, 4), Why.TURNED_OFF)),
            stretches(listOf(on(at(-20)), turnedOff(at(2)), off(at(18)), on(at(18, 5))), read = worn(at(-20), at(2)) + worn(at(7, 4), at(18))),
        )
        assertEquals(
            listOf(Stretch(at(2), at(7, 4), Why.TURNED_OFF)),
            stretches(listOf(turnedOff(at(2))), read = worn(at(-20), at(2)) + worn(at(7, 4), at(24))),
        )
    }

    @Test
    fun `it ends where readings go on, whoever took them`() {
        val lines = listOf(on(at(-20)), off(at(8)), on(at(20)))
        assertEquals(listOf(Stretch(at(8), at(9), Why.OFF_WRIST)), stretches(lines, read = worn(at(-20), at(8)) + worn(at(9), at(24))))
    }

    @Test
    fun `where notes were lost only a reading says that it was back`() {
        // The note that it was put on again never came. Another phone may have it, and the readings too.
        val lost = listOf(on(at(-20)), off(at(8)), off(at(20)), on(at(21)))
        val evening = Stretch(at(20), at(21), Why.OFF_WRIST)
        assertEquals(
            listOf(Stretch(at(8), at(9), Why.OFF_WRIST), evening),
            stretches(lost, read = worn(at(-20), at(8)) + worn(at(9), at(20)) + worn(at(21), at(24))),
        )
        assertEquals(listOf(evening), stretches(lost, read = worn(at(-20), at(8)) + worn(at(21), at(24))))
    }

    @Test
    fun `taken off and then turned off are told one after the other`() {
        assertEquals(
            listOf(Stretch(at(8), at(10), Why.OFF_WRIST), Stretch(at(10), at(13), Why.TURNED_OFF)),
            stretches(listOf(on(at(-20)), off(at(8)), turnedOff(at(10)), on(at(13))), read = worn(at(-20), at(8)) + worn(at(13), at(24))),
        )
    }

    @Test
    fun `one that restarts in a drawer is still off the wrist`() {
        assertEquals(
            listOf(Stretch(at(8), at(10), Why.OFF_WRIST)),
            stretches(listOf(on(at(-20)), off(at(8)), restarted(at(9)), on(at(10))), read = worn(at(-20), at(8)) + worn(at(10), at(24))),
        )
    }

    @Test
    fun `the last reading may come a moment after the note`() {
        assertEquals(
            listOf(Stretch(at(8, 0, 10), at(9), Why.OFF_WRIST)),
            stretches(listOf(on(at(-20)), off(at(8, 0, 10)), on(at(9))), read = worn(at(-20), at(8, 2)) + worn(at(9), at(24))),
        )
    }

    @Test
    fun `a band in a drawer says nothing of the one that is worn`() {
        val drawer = listOf(on(at(-200)), off(at(-190)), on(at(300)))
        // Nothing was read from 14:00 until 15:30, with no notes of the other band.
        val read = worn(at(-200), at(14)) + worn(at(15, 30), at(24))
        assertEquals(emptyList(), stretches(drawer, read = read))
        val worn = listOf(on(at(-190)), off(at(14)), on(at(15, 30)))
        assertEquals(listOf(Stretch(at(14), at(15, 30), Why.OFF_WRIST)), stretches(drawer, worn, read = read))
        assertEquals(listOf(Stretch(at(14), at(15, 30), Why.OFF_WRIST)), stretches(worn, drawer, read = read))
    }

    @Test
    fun `with another band on the wrist it wasn't for being off that nothing was read`() {
        val first = listOf(on(at(-20)), off(at(12)), on(at(18)))
        val second = listOf(off(at(-30)), on(at(12, 20)), off(at(19)), on(at(30)))
        // The second one was worn too loose to read before 13:00.
        val read = worn(at(-20), at(12)) + worn(at(13), at(24))
        assertEquals(listOf(Stretch(at(12), at(12, 20), Why.OFF_WRIST)), stretches(first, second, read = read))
    }

    @Test
    fun `two bands taken off together are told once`() {
        val left = listOf(on(at(-20)), off(at(8)), on(at(9)))
        val right = listOf(on(at(-20)), off(at(8, 1)), on(at(9, 1)))
        assertEquals(listOf(Stretch(at(8, 1), at(9), Why.OFF_WRIST)), stretches(left, right, read = worn(at(-20), at(8, 1)) + worn(at(9), at(24))))
    }

    @Test
    fun `the oldest is first, whichever band tells it`() {
        val morning = listOf(on(at(-20)), off(at(6)), on(at(7)), off(at(12)), on(at(40)))
        val evening = listOf(off(at(-30)), on(at(12, 30)), off(at(20)), on(at(21)))
        val read = worn(at(-20), at(6)) + worn(at(7), at(12)) + worn(at(12, 30), at(20)) + worn(at(21), at(24))
        val expected = listOf(
            Stretch(at(6), at(7), Why.OFF_WRIST),
            Stretch(at(12), at(12, 30), Why.OFF_WRIST),
            Stretch(at(20), at(21), Why.OFF_WRIST),
        )
        assertEquals(expected, stretches(morning, evening, read = read))
        assertEquals(expected, stretches(evening, morning, read = read))
    }

    @Test
    fun `a night without sleep is explained by what took half of its hours`() {
        fun why(vararg stretches: Stretch) = MissingReadings.ofNight(stretches.toList(), midnight)
        val off = Stretch(at(-2, 40), at(7, 10), Why.OFF_WRIST)
        assertEquals(off, why(off))
        val empty = Stretch(at(3), at(8), Why.BATTERY_EMPTY)
        assertEquals(empty, why(Stretch(at(-1), at(1), Why.CHARGING), empty))
        // From half past two on it was worn: that sleep may only be waiting for a sync.
        assertEquals(null, why(Stretch(at(-3), at(2, 30), Why.CHARGING), Stretch(at(7), at(12), Why.OFF_WRIST)))
        assertEquals(null, why())
    }

    @Test
    fun `what comes seldom only misses the hours that have none of it`() {
        val short = Stretch(at(7, 10), at(8, 5), Why.CHARGING)
        val long = Stretch(at(14), at(17), Why.OFF_WRIST)
        fun missing(vararg read: Int) = MissingReadings.inEmptyHours(listOf(short, long), read.toSet()) { ((it - midnight) / 3_600).toInt() }
        assertEquals(emptyList(), missing(7, 8, 14, 15, 16))
        assertEquals(listOf(long), missing(7, 8, 14, 16))
        // It ended as an hour began, and has nothing of that one.
        assertEquals(listOf(short), missing(7, 14, 15, 16))
        assertEquals(listOf(short, long), missing())
    }

    @Test
    fun `half of a day is enough to explain that nothing was read in it`() {
        val parts = listOf(Stretch(at(0), at(7), Why.CHARGING), Stretch(at(19), at(24), Why.OFF_WRIST))
        assertEquals(true, MissingReadings.explain(parts, day))
        assertEquals(false, MissingReadings.explain(listOf(parts[0], parts[1].copy(start = at(19, 1))), day))
        assertEquals(false, MissingReadings.explain(emptyList(), day))
    }

    @Test
    fun `an hour is explained by what took most of it`() {
        val hour = listOf(Stretch(at(13), at(14, 15), Why.OFF_WRIST), Stretch(at(14, 20), at(14, 45), Why.CHARGING), Stretch(at(14, 45), at(15, 30), Why.OFF_WRIST))
        assertEquals(Why.OFF_WRIST, MissingReadings.mostOf(hour, at(14), at(15)))
        assertEquals(Why.CHARGING, MissingReadings.mostOf(hour.take(2), at(14), at(15)))
        assertEquals(null, MissingReadings.mostOf(hour, at(16), at(17)))
        assertEquals(null, MissingReadings.mostOf(hour, at(15, 30), at(16)))
    }
}
