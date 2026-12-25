package club.touchtech.openmemeband.omron

import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.time.Duration
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One visit to a pretend scale or monitor, from the key to the last reading. JUnit 4, as the rest of the app's tests. */
@OptIn(ExperimentalCoroutinesApi::class)
class OmronSessionTest {
    private val ourKey = ByteArray(16) { (it * 7 + 1).toByte() }
    private val theirs = ByteArray(16) { (it + 100).toByte() }
    private val now = LocalDateTime.of(2026, 12, 25, 8, 0)
    private val scale = PretendOmron(OmronModel.SCALE).apply { key = ourKey }
    private val monitor = PretendOmron(OmronModel.PRESSURE).apply { key = ourKey }

    private fun TestScope.visit(device: PretendOmron): OmronSession = OmronSession(PretendOmronLink(device, backgroundScope), device.model) { now }

    private suspend fun trouble(block: suspend () -> Unit): OmronTrouble? = try {
        block()
        null
    } catch (e: OmronError) {
        e.trouble
    }

    private fun PretendOmron.reads() = asked.filter { it.startsWith("read") }

    // --- reading ---

    @Test
    fun `a scale is opened, read and ended in the order that it needs`() = runTest {
        scale.weigh(1, now.minusDays(2), 82.4)
        scale.weigh(1, now.minusDays(1), 82.15, fat = null, muscle = null, visceral = null, bmr = null, bmi = null)
        val steps = mutableListOf<String>()
        val read = visit(scale).read(ourKey, listOf(1)) { done, of -> steps += "$done/$of" }
        val found = read.people.getValue(1)
        assertEquals(
            listOf(
                BodyReading(now.minusDays(2), 82.4, 28.1, 31.9, 11, 1700, 27.0, 1),
                BodyReading(now.minusDays(1), 82.15, null, null, null, null, null, 2),
            ),
            found.records.map { it.reading },
        )
        assertArrayEquals(scale.memory.copyOfRange(0x06A0, 0x06C0), found.records.first().bytes)
        assertEquals(listOf(0, 0), listOf(found.broken, found.unread))
        assertEquals(80, read.battery)
        assertNull("nobody knows where a scale keeps its clock", read.clockAhead)
        assertEquals(
            listOf("listen first", "listen lock", "open", "leave lock", "listen second", "listen third", "listen fourth", "begin", "read 01a0 8", "read 06a0 32"),
            scale.asked.take(10),
        )
        assertEquals(listOf("read 0a40 32", "end", "battery"), scale.asked.takeLast(3))
        assertEquals("OK", scale.shows)
        assertEquals("0/30", steps.first())
        assertEquals("30/30", steps.last())
    }

    @Test
    fun `a monitor is opened, read and ended in the order that it needs`() = runTest {
        monitor.clock = now.minusMinutes(14)
        repeat(3) { monitor.press(0, now.minusDays(3L - it), 120 + it, 80, 60) }
        monitor.press(1, now, 135, 88, 70, moved = true, irregular = true, cuffWell = false, wristWell = false)
        val read = visit(monitor).read(ourKey, listOf(0, 1)) { _, _ -> }
        assertEquals(listOf(120, 121, 122), read.people.getValue(0).records.map { (it.reading as PressureReading).systolic })
        assertEquals(listOf(PressureReading(now, 135, 88, 70, moved = true, irregular = true, cuffWell = false, wristWell = false)), read.people.getValue(1).records.map { it.reading })
        assertEquals(Duration.ofMinutes(-14), read.clockAhead)
        assertEquals(
            listOf(
                "listen first", "listen lock", "may I give a key", "open", "leave lock", "leave first",
                "listen first", "listen second", "listen third", "listen fourth", "begin", "read 0260 16", "read 028c 16", "read 02e8 42",
            ),
            monitor.asked.take(14),
        )
        assertEquals(listOf("end", "battery", "leave fourth", "leave third", "leave second", "leave first"), monitor.asked.takeLast(6))
        assertEquals("OK", monitor.shows)
    }

    @Test
    fun `only who is asked for is read, and only if they have something`() = runTest {
        scale.weigh(0, now, 60.0)
        scale.weigh(2, now, 90.0)
        val read = visit(scale).read(ourKey, listOf(1, 2)) { _, _ -> }
        assertEquals(setOf(1, 2), read.people.keys)
        assertEquals(emptyList<Any>(), read.people.getValue(1).records)
        assertEquals(1, read.people.getValue(2).records.size)
        val addresses = scale.reads().map { it.split(' ')[1].toInt(16) }.filter { it >= 0x02C0 }
        assertTrue("$addresses", addresses.all { it in 0x0A80 until 0x0E60 })
        assertEquals(30, addresses.size)
    }

    @Test
    fun `what was deleted on the device stays out, although it is still written there`() = runTest {
        repeat(6) { scale.weigh(0, now.minusDays(9L - it), 90.0 + it) }
        scale.forgetAll(0)
        scale.weigh(0, now, 60.0)
        assertEquals(listOf(60.0), visit(scale).read(ourKey, listOf(0)) { _, _ -> }.people.getValue(0).records.map { (it.reading as BodyReading).kg })
        repeat(6) { monitor.press(0, now.minusDays(9L - it), 140 + it, 80, 60) }
        monitor.forgetAll(0)
        monitor.press(0, now, 120, 80, 60)
        assertEquals(listOf(120), visit(monitor).read(ourKey, listOf(0)) { _, _ -> }.people.getValue(0).records.map { (it.reading as PressureReading).systolic })
        assertEquals("and the monitor isn't even asked about them", 1, monitor.reads().count { it.endsWith(" 14") })
    }

    @Test
    fun `a device that goes away after the end took nothing with it`() = runTest {
        scale.weigh(0, now, 70.0)
        scale.mishap = { word -> Mishap.GONE.takeIf { word == "battery" } }
        val read = visit(scale).read(ourKey, listOf(0)) { _, _ -> }
        assertEquals(1, read.people.getValue(0).records.size)
        assertNull(read.battery)
    }

    @Test
    fun `with an index that says nothing all the places are read`() = runTest {
        monitor.press(1, now, 128, 79, 64)
        monitor.memory.fill(-1, 0x0260, 0x0270)
        val read = visit(monitor).read(ourKey, listOf(0, 1)) { _, _ -> }
        assertEquals(listOf(0, 1), read.people.values.map { it.records.size })
        assertEquals("the index, the clock, and 34 blocks for each person", 2 + 2 * 34, monitor.reads().size)
    }

    @Test
    fun `an answer that came in part, spoiled or not at all is asked for again`() = runTest {
        scale.weigh(0, now.minusDays(1), 70.0)
        scale.weigh(0, now, 71.0)
        for (wrong in listOf(Mishap.LOST_PIECE, Mishap.SPOILED, Mishap.SILENCE)) {
            scale.asked.clear()
            scale.mishap = { word -> wrong.takeIf { word == "read 02e0 32" && scale.asked.count { it == word } < 3 } }
            val read = visit(scale).read(ourKey, listOf(0)) { _, _ -> }
            assertEquals("$wrong", listOf(70.0, 71.0), read.people.getValue(0).records.map { (it.reading as BodyReading).kg })
            assertEquals("$wrong", 3, scale.asked.count { it == "read 02e0 32" })
        }
    }

    @Test
    fun `an answer that comes twice isn't taken for the next one`() = runTest {
        repeat(30) { scale.weigh(0, now.minusDays(30L - it), 60.0 + it) }
        scale.mishap = { Mishap.TWICE }
        val read = visit(scale).read(ourKey, listOf(0)) { _, _ -> }
        assertEquals(List(30) { 60.0 + it }, read.people.getValue(0).records.map { (it.reading as BodyReading).kg })
        assertEquals(1, scale.asked.count { it == "read 0300 32" })
    }

    @Test
    fun `a device that won't tell of a person has nothing of theirs, and one that skips a place is told apart`() = runTest {
        repeat(3) { scale.weigh(0, now.minusDays(3L - it), 70.0 + it) }
        repeat(3) { scale.weigh(3, now.minusDays(3L - it), 50.0 + it) }
        scale.mishap = { word -> Mishap.REFUSAL.takeIf { word == "read 02c0 32" || word == "read 0e80 32" } }
        val read = visit(scale).read(ourKey, listOf(0, 3)) { _, _ -> }
        assertEquals(listOf(0, 0), read.people.getValue(0).let { listOf(it.records.size, it.unread) })
        assertEquals("the first refusal is the last thing asked about them", 1, scale.reads().count { it.split(' ')[1].toInt(16) in 0x02C0 until 0x06A0 })
        assertEquals(listOf(2, 1), read.people.getValue(3).let { listOf(it.records.size, it.unread) })
        assertEquals("OK", scale.shows)
    }

    // --- what goes wrong ---

    @Test
    fun `a device that now opens to another app says so, and nothing is read`() = runTest {
        for (device in listOf(scale, monitor)) {
            device.key = theirs
            assertEquals(OmronTrouble.ANOTHER_KEY, trouble { visit(device).read(ourKey, listOf(0)) { _, _ -> } })
            assertEquals(emptyList<String>(), device.reads())
        }
        assertFalse("a scale that is begun without its key stays on its error", "begin" in scale.asked)
    }

    @Test
    fun `a lock that answers only to a letter with nothing to confirm is opened with one`() = runTest {
        scale.weigh(0, now, 70.0)
        scale.lockSays = { word -> ByteArray(0).takeIf { word == "open" } }
        assertEquals(1, visit(scale).read(ourKey, listOf(0)) { _, _ -> }.people.getValue(0).records.size)
        assertEquals(listOf("open", "open, unconfirmed"), scale.asked.filter { it.startsWith("open") })
    }

    @Test
    fun `a lock that wants Android to pair first is asked again`() = runTest {
        scale.weigh(0, now, 70.0)
        scale.lockSays = { word -> byteArrayOf(0x81.toByte(), 4).takeIf { word == "open" && scale.asked.count { it == word } < 3 } }
        assertEquals(1, visit(scale).read(ourKey, listOf(0)) { _, _ -> }.people.getValue(0).records.size)
        assertEquals(3, scale.asked.count { it == "open" })
    }

    @Test
    fun `a monitor whose lock says yes in other words is read all the same`() = runTest {
        monitor.press(0, now, 120, 80, 60)
        for (code in listOf(1, 4, 0x26)) {
            monitor.lockSays = { word -> if (word == "open") byteArrayOf(0x81.toByte(), code.toByte()).also { monitor.openAnyway() } else null }
            assertEquals("$code", 1, visit(monitor).read(ourKey, listOf(0)) { _, _ -> }.people.getValue(0).records.size)
        }
    }

    @Test
    fun `a link that Android never encrypts is told apart from another key`() = runTest {
        monitor.lockSays = { word -> byteArrayOf(0x81.toByte(), 4).takeIf { word == "open" } }
        assertEquals(OmronTrouble.NOT_PAIRED, trouble { visit(monitor).read(ourKey, listOf(0)) { _, _ -> } })
    }

    @Test
    fun `a scale that doesn't answer to the beginning is still told that this is all`() = runTest {
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word == "begin" } }
        assertEquals(OmronTrouble.SILENT, trouble { visit(scale).read(ourKey, listOf(0)) { _, _ -> } })
        assertEquals("give up", scale.asked.last())
    }

    @Test
    fun `a device that stops answering in the middle is told that this is all`() = runTest {
        scale.weigh(0, now, 70.0)
        scale.mishap = { word -> Mishap.SILENCE.takeIf { word == "read 0300 32" } }
        assertEquals(OmronTrouble.SILENT, trouble { visit(scale).read(ourKey, listOf(0)) { _, _ -> } })
        assertEquals(4, scale.asked.count { it == "read 0300 32" })
        assertEquals("give up", scale.asked.last())
    }

    @Test
    fun `a device that leaves in the middle is lost at once`() = runTest {
        monitor.press(0, now, 120, 80, 60)
        monitor.mishap = { word -> Mishap.GONE.takeIf { word == "read 02e8 14" } }
        val began = currentTime
        assertEquals(OmronTrouble.LOST, trouble { visit(monitor).read(ourKey, listOf(0)) { _, _ -> } })
        assertTrue("it took ${currentTime - began} ms", currentTime - began < 5_000)
        assertEquals("read 02e8 14", monitor.asked.last())
    }

    @Test
    fun `whoever gives up in the middle doesn't leave the scale on its error`() = runTest {
        scale.weigh(0, now, 70.0)
        val session = visit(scale)
        lateinit var page: Job
        page = launch { session.read(ourKey, listOf(0)) { done, _ -> if (done == 10) page.cancel() } }
        page.join()
        assertTrue(page.isCancelled)
        assertEquals(listOf("read 03e0 32", "give up"), scale.asked.takeLast(2))
    }

    // --- a new key ---

    @Test
    fun `a scale whose P blinks takes our key, and is read on the same visit`() = runTest {
        scale.key = theirs
        scale.waitsForApp = true
        scale.weigh(0, now, 70.0)
        val session = visit(scale)
        session.pair(ourKey) {}
        assertArrayEquals(ourKey, scale.key)
        assertEquals(listOf("listen first", "listen lock", "may I give a key", "new key", "leave lock", "leave first"), scale.asked)
        assertEquals(1, session.read(ourKey, (0..3).toList()) { _, _ -> }.people.getValue(0).records.size)
        assertEquals("OK", scale.shows)
    }

    @Test
    fun `a monitor whose P blinks takes our key too`() = runTest {
        monitor.key = null
        monitor.waitsForApp = true
        monitor.press(1, now, 120, 80, 60)
        val session = visit(monitor)
        session.pair(ourKey) {}
        assertEquals(1, session.read(ourKey, listOf(0, 1)) { _, _ -> }.people.getValue(1).records.size)
    }

    @Test
    fun `without a blinking P no key is given, and the other app keeps the device`() = runTest {
        for (device in listOf(scale, monitor)) {
            device.key = theirs
            assertEquals(OmronTrouble.NOT_WAITING, trouble { visit(device).pair(ourKey) {} })
            assertArrayEquals(theirs, device.key)
            assertFalse("${device.asked}", "new key" in device.asked)
        }
    }

    @Test
    fun `a P that begins to blink a moment later is still in time`() = runTest {
        scale.lockSays = { word -> byteArrayOf(0x82.toByte(), 0x0F).takeIf { word == "may I give a key" && scale.asked.count { it == word } < 4 } }
        scale.waitsForApp = true
        visit(scale).pair(ourKey) {}
        assertArrayEquals(ourKey, scale.key)
    }

    @Test
    fun `a device that says nothing of the new key hasn't taken it for sure`() = runTest {
        scale.waitsForApp = true
        scale.lockSays = { word -> ByteArray(0).takeIf { word == "new key" } }
        assertEquals(OmronTrouble.SILENT, trouble { visit(scale).pair(ourKey) {} })
    }

    @Test
    fun `it says what model it is`() = runTest {
        assertEquals("HBF-222T_LA", visit(scale).model())
    }
}
