package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.airsense.PretendPages.packed
import club.touchtech.openmemeband.protocol.airsense.PretendPages.real
import club.touchtech.openmemeband.protocol.airsense.PretendPages.stretch
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The numbers that the real pages must give are those of the decoder of HMS Homelab, which was matched against the memory card of the same
 * machine: the four signals nearly the same, and all of the events.
 */
class AirSensePagesTest {
    private fun SignalPage<*>.all(): List<Int> = runs.flatMap { run -> run.counts.map { it.toInt() } }

    private fun values(vararg counts: Int) = ShortArray(counts.size) { counts[it].toShort() }

    @Test
    fun `a real page of leak gives every stretch, with its hours and its numbers`() {
        val page = AirSensePages.signals(real("Leak0p5Hz"))
        assertEquals(0, page.skipped)
        assertEquals(19, page.runs.size)
        val first = page.runs.first()
        assertEquals(AirSenseSignal.LEAK, first.signal)
        assertEquals(1793595319335, first.start)
        assertEquals(1793595399335, first.end)
        assertEquals(41, first.counts.size)
        assertContentEquals(values(1, 0, 0, 0, 0, 0), first.counts.copyOf(6))
        assertEquals(1793907761949, page.runs.last().end)
        assertEquals(listOf(11218, 964, 0, 9), page.all().let { listOf(it.size, it.sum(), it.min(), it.max()) })
        // Nine steps of 0.02 litres a second.
        assertEquals(10.8, page.runs.maxOf { run -> run.counts.indices.maxOf(run::value) }, 1e-9)
    }

    @Test
    fun `how much a step is worth is what the page says, not what this app knows`() {
        // Tenths of a cmH2O, where the real machine counts in fifths.
        val page = stretch(21, 2000, 0, 4000, packed(listOf(101, 102, 104), coefficient = 1, exponent = -1))
        assertEquals(10.4, AirSensePages.signals(page).runs.single().value(2), 1e-9)
        // Thousandths of a litre a second.
        val leak = stretch(20, 2000, 0, 4000, packed(listOf(100, 200, 300), coefficient = 1, exponent = -3))
        assertEquals(18.0, AirSensePages.signals(leak).runs.single().value(2), 1e-9)
    }

    @Test
    fun `a real page of the pressure breathed in`() {
        val page = AirSensePages.signals(real("InspiratoryPressure0p5Hz"))
        assertEquals(0, page.skipped)
        assertEquals(19, page.runs.size)
        assertEquals(AirSenseSignal.INSPIRATORY_PRESSURE, page.runs.first().signal)
        assertEquals(4.0, page.runs.first().value(0), 1e-9)
        assertEquals(listOf(11218, 375038, 20, 59), page.all().let { listOf(it.size, it.sum(), it.min(), it.max()) })
    }

    @Test
    fun `a real page of the air that goes in and out`() {
        val page = AirSensePages.signals(real("RespiratoryFlow6p25Hz_first4"))
        assertEquals(0, page.skipped)
        assertEquals(4, page.runs.size)
        val first = page.runs.first()
        assertEquals(AirSenseSignal.FLOW, first.signal)
        assertEquals(1793595317496, first.start)
        assertEquals(1793595364696, first.end)
        assertEquals(296, first.counts.size)
        assertContentEquals(values(8, 27, 31, 30, 27, 24), first.counts.copyOf(6))
        assertEquals(-18, first.counts.last().toInt())
        assertEquals(first.start + 160, first.timeOf(1))
        // 27 steps of 0.02 litres a second, a minute.
        assertEquals(32.4, first.value(1), 1e-9)
        assertEquals(1793772971606, page.runs.last().end)
        assertEquals(listOf(595, 331, -38, 150), page.all().let { listOf(it.size, it.sum(), it.min(), it.max()) })
    }

    @Test
    fun `a real page of the pressure at the mask`() {
        val page = AirSensePages.signals(real("MaskPressure6p25Hz_first4"))
        assertEquals(0, page.skipped)
        assertEquals(4, page.runs.size)
        val first = page.runs.first()
        assertEquals(AirSenseSignal.MASK_PRESSURE, first.signal)
        assertEquals(437, first.counts.size)
        assertContentEquals(values(7, 20, 20, 21, 21, 21), first.counts.copyOf(6))
        assertEquals(4.0, first.value(1), 1e-9)
        assertEquals(listOf(595, 11737, 0, 22), page.all().let { listOf(it.size, it.sum(), it.min(), it.max()) })
    }

    @Test
    fun `a page cut in the middle of a stretch gives the whole ones before it`() {
        val page = AirSensePages.signals(real("Leak0p5Hz").dropLast(10).toByteArray())
        assertEquals(18, page.runs.size)
        assertEquals(0, page.skipped)
    }

    @Test
    fun `a real page of events gives what each one was, when it ended and for how long`() {
        val events = AirSensePages.events(real("TherapyEvents-RespiratoryEvents"))
        assertEquals(listOf(3, 3, 3, 4, 3, 4, 3, 3), events.map { it.type })
        assertEquals(
            listOf(1793778395375, 1793778434574, 1793782701777, 1793783799777, 1793783853078, 1793789615480, 1793792286882, 1793850319914),
            events.map { it.end },
        )
        assertEquals(listOf(11000L, 13000, 12000, 14000, 11000, 10000, 11000, 10000), events.map { it.millis })
    }

    // The machine writes an event down when it is over: the moment on the page is its end, as on its memory card.
    @Test
    fun `an event began as long before the moment on the page as it lasted`() {
        val central = AirSensePages.events(real("TherapyEvents-RespiratoryEvents")).first().breathing()
        assertEquals(BreathingEvent("centralApnea", 1793778384, 1793778395, 11), central)
        assertEquals(BreathingEvent.Kind.CENTRAL, central.kind)
    }

    @Test
    fun `each type has the word that the app already knows, and one it doesn't know stays as it came`() {
        val page = PretendPages.events(
            Triple(2, 1_800_000_010_000, 10_000), Triple(3, 1_800_000_100_000, 10_000), Triple(4, 1_800_000_200_000, 10_000),
            Triple(5, 1_800_000_300_000, 10_000), Triple(6, 1_800_000_350_000, 0), Triple(12, 1_800_000_400_000, 10_000),
        )
        val events = AirSensePages.events(page).map { it.breathing() }
        assertEquals(listOf("hypopnea", "centralApnea", "obstructiveApnea", "apnea", "rera", "type12"), events.map { it.name })
        assertEquals(BreathingEvent.Kind.OTHER, events.last().kind)
    }

    @Test
    fun `an event that says no length has an end alone`() {
        val event = AirSensePages.events(PretendPages.events(Triple(2, 1_800_000_010_999, 0))).single().breathing()
        assertEquals(BreathingEvent("hypopnea", null, 1_800_000_010, null), event)
        assertNull(event.length)
    }

    @Test
    fun `numbers below zero and far apart come back as they were`() {
        val values = listOf(-5, -3, 0, 40, -60, -61, 300, -300, 7, 7, 7)
        for (rice in listOf(1, 2, 8)) assertContentEquals(values(*values.toIntArray()), Rc03.unpack(packed(values, rice), values.size).counts)
    }

    @Test
    fun `a stretch of one number, or of two`() {
        assertContentEquals(values(12), Rc03.unpack(packed(listOf(12)), 1).counts)
        assertContentEquals(values(12, -4), Rc03.unpack(packed(listOf(12, -4)), 2).counts)
        // The room of the second one is there, and nothing in it.
        assertContentEquals(values(12), Rc03.unpack(packed(listOf(12, 0)), 1).counts)
    }

    @Test
    fun `what isn't packed as the machine packs it isn't guessed`() {
        val good = packed(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
        fun why(bytes: ByteArray, count: Int = 9): String? = runCatching { Rc03.unpack(bytes, count) }.exceptionOrNull()?.message
        assertEquals("Not RC03", why(good.copyOf().also { it[2] = 'X'.code.toByte() }))
        assertEquals("Rice number 6", why(good.copyOf().also { it[10] = 12 }))
        assertEquals("Header of other lengths", why(good.copyOf().also { it[0] = 12 }))
        assertEquals("Header of other lengths", why(good.copyOf().also { it[0] = 10 }))
        assertEquals("Cut header", why(good.copyOf(8)))
        assertEquals("Cut before the first numbers", why(good.copyOf(14)))
        assertEquals("Ran out of numbers", why(good, 10))
        // Far too many of them: refused before any room is made.
        assertEquals("Too short for 2000000000 numbers", why(good, 2_000_000_000))
        assertEquals("Something after the last number", why(good, 8))
        assertEquals("Something after the last number", why(good + 0xFF.toByte()))
    }

    @Test
    fun `a stretch that can't be read is left out, and the rest of the page is read`() {
        val page = stretch(20, 2000, 1000, 7000, packed(listOf(10, 10, 11, 12), 2)) +
            // A second and a half apart, in steps of two.
            stretch(20, 2000, 9000, 10500, packed(listOf(3, 3, 3), 2)) +
            stretch(21, 2000, 9000, 13000, packed(listOf(3, 3, 3), 2))
        val read = AirSensePages.signals(page)
        assertEquals(1, read.skipped)
        assertEquals("Not a whole number of steps", read.reason)
        assertEquals(listOf(AirSenseSignal.LEAK, AirSenseSignal.INSPIRATORY_PRESSURE), read.runs.map { it.signal })
        assertContentEquals(values(10, 10, 11, 12), read.runs.first().counts)
        assertContentEquals(values(3, 3, 3), read.runs.last().counts)
    }

    // No real page of this log is anywhere to be had: these hold it to how airbreak-plus says that it is written.
    @Test
    fun `the numbers of each minute come with their hour and their unit`() {
        val start = 1_800_000_000_000
        val page = AirSensePages.minutes(
            PretendPages.minutes(
                start, Triple(1, 4, listOf(0, 0, 10, 3)), Triple(2, 4, listOf(35, 36, 38, 41)), Triple(3, 2, listOf(20, 21, 23, 26)),
                Triple(4, 4, listOf(56, 60, 58, 61)), Triple(6, 8, listOf(16, 17, 15, 18)),
            ),
        )
        assertEquals(0, page.skipped)
        assertEquals(
            listOf(MinuteSignal.LEAK, MinuteSignal.INSPIRATORY_PRESSURE, MinuteSignal.EXPIRATORY_PRESSURE, MinuteSignal.BREATHS, MinuteSignal.VENTILATION),
            page.runs.map { it.signal },
        )
        assertEquals(listOf(start, start + 180_000), page.runs.first().let { listOf(it.start, it.end) })
        val third = page.runs.associate { it.signal to it.value(2) }
        assertEquals(12.0, third.getValue(MinuteSignal.LEAK), 1e-9)
        assertEquals(7.6, third.getValue(MinuteSignal.INSPIRATORY_PRESSURE), 1e-9)
        assertEquals(4.6, third.getValue(MinuteSignal.EXPIRATORY_PRESSURE), 1e-9)
        assertEquals(14.5, third.getValue(MinuteSignal.BREATHS), 1e-9)
        assertEquals(6.0, third.getValue(MinuteSignal.VENTILATION), 1e-9)
    }

    @Test
    fun `a night of a whole number of bytes, or of one or two minutes, has no minute more nor less`() {
        fun counts(count: Int) = AirSensePages.minutes(PretendPages.minutes(0, Triple(4, 4, List(count) { 56 + it % 3 }))).runs.single().counts.size
        for (count in 1..40) assertEquals(count, counts(count))
    }

    @Test
    fun `signals that don't agree on how long a stretch was are left out, all of it`() {
        val good = PretendPages.minutes(600_000, Triple(1, 4, listOf(1, 2, 3)), Triple(2, 4, listOf(35, 35, 35)))
        val page = AirSensePages.minutes(PretendPages.minutes(0, Triple(1, 4, listOf(1, 2, 3)), Triple(2, 4, listOf(35, 35))) + good)
        assertEquals(1, page.skipped)
        assertEquals("Signals of other lengths", page.reason)
        assertEquals(listOf(600_000L, 600_000L), page.runs.map { it.start })
    }

    @Test
    fun `a stretch written every other minute has its own steps, one that doesn't say goes by the minute`() {
        fun interval(every: Int?) = AirSensePages.minutes(PretendPages.minutes(0, Triple(4, 4, listOf(56, 57, 58)), every = every)).runs.single().interval
        assertEquals(listOf(120_000L, 60_000L, 60_000L), listOf(interval(2), interval(1), interval(null)))
    }

    @Test
    fun `what happened to the mask and to the machine has the words that the app already knows`() {
        val at = 1_800_000_000_000
        val moments = arrayOf(3 to at, 7 to at + 1500, 5 to at + 2000, 2 to at + 3000, 8 to at + 4999, 4 to at + 6000, 1 to at + 7000)
        val events = listOf(
            MachineEvent("maskOn", 1_800_000_000), MachineEvent("therapyStart", 1_800_000_001), MachineEvent("maskOff", 1_800_000_003),
            MachineEvent("therapyStop", 1_800_000_004), MachineEvent("powerOff", 1_800_000_006),
        )
        // How many wrappers go around each isn't settled: one and two are both read.
        for (deep in 1..2) assertEquals(events, AirSensePages.machine(PretendPages.status(*moments, deep = deep)))
    }

    @Test
    fun `a signal this app doesn't know is nothing, and so is a page that isn't one`() {
        assertEquals(0, AirSensePages.minutes(PretendPages.minutes(0, Triple(21, 4, listOf(4, 5, 6)))).let { it.runs.size + it.skipped })
        assertEquals(0, AirSensePages.signals(stretch(30, 1000, 0, 2000, packed(listOf(4, 5, 6)))).let { it.runs.size + it.skipped })
        for (page in listOf(ByteArray(0), byteArrayOf(-1, -1, -1), "not a page at all".toByteArray())) {
            assertEquals(emptyList(), AirSensePages.signals(page).runs)
            assertEquals(emptyList(), AirSensePages.minutes(page).runs)
            assertEquals(emptyList(), AirSensePages.events(page))
            assertEquals(emptyList(), AirSensePages.machine(page))
        }
    }
}
