package club.touchtech.openmemeband.airsense

import club.touchtech.openmemeband.protocol.airsense.AirSenseFrame
import club.touchtech.openmemeband.protocol.airsense.AirSenseKey
import club.touchtech.openmemeband.protocol.airsense.AirSenseLane
import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One visit to a pretend AirSense 11, from the code on its screen to the last page of what it keeps. */
@OptIn(ExperimentalCoroutinesApi::class)
class AirSenseSessionTest {
    private val ours = AirSenseKey("0123456789ABCDEF0123456789ABCDEF", ByteArray(32) { (it * 5 + 3).toByte() })
    private val start = Instant.parse("2026-12-29T09:30:00Z")

    private fun TestScope.machine() = PretendAirSense(backgroundScope).apply { clock = { time() } }

    private fun TestScope.time() = start.plusMillis(currentTime)

    private fun TestScope.visit(machine: PretendAirSense, fits: Int = 244) = AirSenseSession(PretendAirSenseLink(machine, fits)) { time() }

    private suspend fun error(block: suspend () -> Unit): AirSenseError? = try {
        block()
        null
    } catch (e: AirSenseError) {
        e
    }

    private suspend fun trouble(block: suspend () -> Unit) = error(block)?.trouble

    private fun PretendAirSense.knowsUs() = apply { knows = ours.client to ours.key }

    /** A visit that the machine opened to the phone it knows. */
    private suspend fun TestScope.open(machine: PretendAirSense, fits: Int = 244) = visit(machine.knowsUs(), fits).also { it.open(ours) }

    // --- pairing ---

    @Test
    fun `a machine is paired by the code on its screen, and all that is said after that is sealed`() = runTest {
        val machine = machine()
        val visit = visit(machine)
        val hello = visit.askForCode()
        assertEquals("4071", machine.shows)
        delay(12_000)
        val key = visit.pair(hello, "4071")
        assertEquals(machine.knows!!.first, key.client)
        assertArrayEquals(machine.knows!!.second, key.key)
        assertNull(machine.shows)
        val state = visit.state()
        assertEquals("23221535441", state.serial)
        assertFalse(state.treating)
        assertEquals(listOf("pair", "prove", "state"), machine.asked)
    }

    /** Some phones agree on no more than the 23 bytes that Bluetooth began with. */
    @Test
    fun `it goes the same in the smallest pieces`() = runTest {
        val machine = machine()
        val visit = visit(machine, fits = 20)
        val key = visit.pair(visit.askForCode(), "4071")
        assertEquals("23221535441", visit.state().serial)
        val again = visit(machine, fits = 20)
        again.open(key)
        assertEquals("23221535441", again.state().serial)
    }

    @Test
    fun `a wrong code opens nothing, and the next one is another`() = runTest {
        val machine = machine()
        val visit = visit(machine)
        val hello = visit.askForCode()
        assertEquals(AirSenseTrouble.WRONG_CODE, trouble { visit.pair(hello, "4072") })
        assertNull(machine.knows)
        assertNull(machine.shows)
        assertEquals("the code is good for one try", AirSenseTrouble.WRONG_CODE, trouble { visit.pair(hello, "4071") })
        val another = visit.askForCode()
        assertEquals("0382", machine.shows)
        assertNotNull(visit.pair(another, "0382"))
    }

    @Test
    fun `a code typed after the machine stopped waiting isn't called a wrong one`() = runTest {
        val machine = machine()
        val visit = visit(machine)
        val hello = visit.askForCode()
        delay(50_000)
        assertEquals(AirSenseTrouble.LATE_CODE, trouble { visit.pair(hello, "4071") })
        assertNull(machine.knows)
    }

    @Test
    fun `whoever can't show that it knows the code too isn't the machine`() = runTest {
        val machine = machine().apply { proof = "AB".repeat(32) }
        val visit = visit(machine)
        assertEquals(AirSenseTrouble.SILENT, trouble { visit.pair(visit.askForCode(), "4071") })
    }

    // --- a machine that knows this phone ---

    @Test
    fun `a machine that knows this phone opens to its key`() = runTest {
        val machine = machine()
        val visit = open(machine)
        assertFalse(visit.state().treating)
        machine.treating = true
        assertTrue(visit.state().treating)
        val about = visit.about()
        assertEquals("AirSense 11 AutoSet" to "17.8.6.0", about.product to about.version)
        assertEquals(listOf("visit", "prove the visit", "state", "state", "about"), machine.asked)
    }

    @Test
    fun `one that knows another phone by now says so`() = runTest {
        assertEquals(AirSenseTrouble.FORGOTTEN, trouble { visit(machine()).open(ours) })
        for (refuses in listOf(false, true)) {
            val machine = machine().apply { knows = ours.client to ByteArray(32); refusesTheCheck = refuses }
            assertEquals(AirSenseTrouble.FORGOTTEN, trouble { visit(machine).open(ours) })
        }
    }

    @Test
    fun `how far its clock is ahead doesn't take the way there and back for time`() = runTest {
        val machine = machine().apply { takes = 3_000 }
        val visit = open(machine)
        for (ahead in listOf(95L, 0L, -3_600L)) {
            machine.clock = { time().plusSeconds(ahead) }
            val found = visit.clockAhead()!!
            assertTrue("$ahead s: $found", (found - Duration.ofSeconds(ahead)).abs() < Duration.ofSeconds(2))
        }
    }

    // --- its logs ---

    private val from = Instant.parse("2026-12-28T15:00:00Z")

    private fun PretendAirSense.keeps(log: String, vararg pages: ByteArray, every: Long = 3_600_000) = apply {
        logs[log] = pages.withIndex().map { (i, page) -> from.toEpochMilli() + i * every to page }
    }

    private suspend fun AirSenseSession.pages(log: String, since: Instant = from, goOn: (Int) -> Boolean = { true }): List<ByteArray>? {
        val pages = mutableListOf<ByteArray>()
        return pages.takeIf {
            read(log, since) { page ->
                pages += page
                goOn(pages.size)
            }
        }
    }

    private val first = Random(1).nextBytes(9_000)
    private val second = Random(2).nextBytes(500)
    private val third = Random(3).nextBytes(2_808)

    private fun assertPages(wanted: List<ByteArray>, pages: List<ByteArray>?) {
        assertEquals(wanted.size, pages!!.size)
        wanted.zip(pages).forEach { (one, other) -> assertArrayEquals(one, other) }
    }

    @Test
    fun `a log comes whole, round by round`() = runTest {
        for (last in listOf(false, true)) {
            val machine = machine().keeps("Leak0p5Hz", first, second, third).apply { mostInARound = 9_100; answersLast = last }
            val visit = open(machine)
            assertPages(listOf(first, second + third), visit.pages("Leak0p5Hz"))
            assertEquals(
                listOf("open Leak0p5Hz 2026-12-28T15:00:00.000Z", "pieces of Leak0p5Hz", "open Leak0p5Hz 2026-12-28T16:00:00.000Z", "pieces of Leak0p5Hz"),
                machine.asked.drop(2),
            )
        }
    }

    @Test
    fun `only what is wanted of a log is read`() = runTest {
        val machine = machine().keeps("Summary", first, second, third).apply { mostInARound = 1 }
        val visit = open(machine)
        assertPages(listOf(second), visit.pages("Summary", from.plusSeconds(60)) { false })
        assertPages(listOf(second, third), visit.pages("Summary", from.plusSeconds(60)))
        assertPages(emptyList(), visit.pages("Summary", from.plusSeconds(86_400)))
        assertPages(emptyList(), visit.pages("MachineMetrics"))
    }

    @Test
    fun `a round that came with something missing is asked for again, and nothing of it counts`() = runTest {
        for (wrong in listOf(Mishap.LOST_PIECE, Mishap.STALLED, Mishap.SILENCE)) {
            val machine = machine().keeps("Summary", first, second).apply { mostInARound = 1 }
            var once = true
            machine.mishap = { word -> wrong.takeIf { once && word == "pieces of Summary" }?.also { once = false } }
            assertPages("$wrong", listOf(first, second), open(machine).pages("Summary"))
            assertEquals("$wrong", 3, machine.asked.count { it == "pieces of Summary" })
        }
    }

    private fun assertPages(message: String, wanted: List<ByteArray>, pages: List<ByteArray>?) {
        assertEquals(message, wanted.size, pages!!.size)
        assertPages(wanted, pages)
    }

    @Test
    fun `one that never comes whole ends the visit`() = runTest {
        val machine = machine().keeps("Summary", first).apply { mishap = { word -> Mishap.STALLED.takeIf { word == "pieces of Summary" } } }
        val visit = open(machine)
        val before = currentTime
        assertEquals(AirSenseTrouble.SILENT, trouble { visit.pages("Summary") })
        assertTrue("it took ${currentTime - before} ms", currentTime - before < 30_000)
    }

    /** Older machines don't have the finest ones. */
    @Test
    fun `a log that the machine refuses isn't the end of the visit`() = runTest {
        val machine = machine().keeps("Summary", second).apply { mishap = { word -> Mishap.REFUSAL.takeIf { "Leak" in word } } }
        val visit = open(machine)
        assertNull(visit.pages("Leak0p5Hz"))
        assertPages(listOf(second), visit.pages("Summary"))
    }

    @Test
    fun `a log that goes round in circles is left`() = runTest {
        val machine = machine().keeps("Summary", first, second, every = 0).apply { mostInARound = 1 }
        assertPages(listOf(first), open(machine).pages("Summary"))
    }

    // --- what goes wrong ---

    @Test
    fun `a machine that doesn't answer is given up, whatever it was asked`() = runTest {
        for (word in listOf("pair", "prove", "visit", "prove the visit", "state")) {
            for (wrong in listOf(Mishap.SILENCE, Mishap.SPOILED)) {
                val machine = machine().apply { mishap = { asked -> wrong.takeIf { asked == word } } }
                val before = currentTime
                val trouble = trouble { if (word in listOf("pair", "prove")) visit(machine).let { it.pair(it.askForCode(), "4071") } else open(machine).state() }
                assertEquals("$word, $wrong", AirSenseTrouble.SILENT, trouble)
                assertTrue("$word took ${currentTime - before} ms", currentTime - before < 15_000)
            }
        }
    }

    @Test
    fun `one that goes away is known at once`() = runTest {
        for (word in listOf("pair", "prove", "visit", "prove the visit", "state")) {
            val machine = machine().apply { mishap = { asked -> Mishap.GONE.takeIf { asked == word } } }
            val before = currentTime
            val trouble = trouble { if (word in listOf("pair", "prove")) visit(machine).let { it.pair(it.askForCode(), "4071") } else open(machine).state() }
            assertEquals(word, AirSenseTrouble.LOST, trouble)
            assertTrue("$word took ${currentTime - before} ms", currentTime - before < 5_000)
        }
        val machine = machine().keeps("Summary", first).apply { mishap = { word -> Mishap.GONE_HALFWAY.takeIf { word == "pieces of Summary" } } }
        assertEquals(AirSenseTrouble.LOST, trouble { open(machine).pages("Summary") })
        assertEquals("nobody asks a machine that is gone", 1, machine.asked.count { it == "pieces of Summary" })
    }

    /** Heartbeats come before each answer in all of these tests. */
    @Test
    fun `whatever else the machine says is passed over`() = runTest {
        val machine = machine().keeps("Summary", first)
        val link = PretendAirSenseLink(machine.knowsUs())
        val visit = AirSenseSession(link) { time() }
        machine.say("no question was asked")
        machine.speak(Random(8).nextBytes(100))
        machine.say("""{"id":1,"jsonrpc":"2.0","result":{"challenge":"00","nonce":"00"}}""".replace("\"id\":1", "\"id\":9"))
        visit.open(ours)
        machine.speak(Random(9).nextBytes(100))
        machine.say("""{"id":77,"jsonrpc":"1.0","result":{"SerialNumber":"1","FGState":"Therapy"}}""")
        machine.say("""{"jsonrpc":"2.0","method":"SpoolFragment","params":{"spoolId":4,"seq":0,"status":"SPOOL_COMPLETE_NO_MORE_DATA"}}""")
        assertFalse(visit.state().treating)
        assertPages(listOf(first), visit.pages("Summary"))
    }

    /** Whoever is near can speak in the clear in the machine's place. */
    @Test
    fun `once the two seal what they say, nothing in the clear counts`() = runTest {
        val machine = machine()
        val visit = open(machine)
        val clear = """{"id":2,"jsonrpc":"1.0","result":{"SerialNumber":"1","FGState":"Therapy"}}"""
        machine.speak(AirSenseFrame(AirSenseLane.SAID, clear.encodeToByteArray()).bytes())
        assertEquals("23221535441" to false, visit.state().let { it.serial to it.treating })
    }

    /** What an error says goes into the diagnostic report, which the person may send to somebody. */
    @Test
    fun `no error tells a code, a key or which machine it is`() = runTest {
        val errors = mutableListOf<AirSenseError?>()
        val refusing = machine().apply { knows = ours.client to ByteArray(32) }
        errors += error { visit(refusing).open(ours) }
        val machine = machine()
        visit(machine).let { visit -> errors += error { visit.pair(visit.askForCode(), "1234") } }
        for (word in listOf("pair", "prove", "visit", "prove the visit", "state", "about", "time", "open Summary 2026-12-28T15:00:00.000Z", "pieces of Summary")) {
            for (wrong in Mishap.entries) {
                val other = machine().keeps("Summary", first).apply { mishap = { asked -> wrong.takeIf { asked == word } } }
                errors += error {
                    if (word in listOf("pair", "prove")) visit(other).let { it.pair(it.askForCode(), "4071") }
                    open(other).run {
                        state()
                        about()
                        clockAhead()
                        pages("Summary")
                    }
                }
            }
        }
        val told = errors.filterNotNull().map { it.message!! }
        assertTrue("${told.size}", told.size > 30)
        val secrets = listOf("4071", "1234", ours.client, ours.key.toHexString(), "23221535441", "535441")
        for (text in told) assertTrue(text, secrets.none { it.lowercase() in text.lowercase() } && Regex("[0-9A-Fa-f]{12}") !in text)
    }
}
