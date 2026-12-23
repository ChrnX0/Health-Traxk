package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandList
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.WorldClocks
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the band keeps and the app only mirrors: alarms, tasks, worn and charging. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandListsTest {
    private val link = FakeBandLink()

    // --- alarms ---

    @Test
    fun `alarms are read again after a change, even a refused one`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(emptyList(), max = 10))
        assertEquals(10, alarms.book.value?.max)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 1, status = 2))
        assertEquals(1, link.sent.size)
        alarms.onDisconnected()
        assertNull(alarms.book.value)
    }

    private val seven = BandAlarm(id = 1, hour = 7, minute = 0, repeat = AlarmRepeat.DAILY, days = 0, enabled = false, smart = false)

    private fun TestScope.refusals(answers: ListAnswers) = mutableListOf<BandRefusal>().also { list ->
        backgroundScope.launch { answers.refusals.collect { list += it } }
        runCurrent()
    }

    @Test
    fun `an alarm the band refuses to switch goes back, and is told`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        val refusals = refusals(alarms.answers)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        assertTrue(alarms.setEnabled(seven, true))
        assertTrue("shown at once", alarms.book.value!!.alarms.single().enabled)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 1))
        runCurrent()
        assertFalse(alarms.book.value!!.alarms.single().enabled)
        assertEquals(listOf(BandRefusal.REFUSED), refusals)
    }

    @Test
    fun `an alarm switched without an answer shows what the band last said`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        alarms.setEnabled(seven, true)
        advanceTimeBy(8_001)
        assertEquals("asked once more", listOf("17/5", "17/0"), link.commands)
        assertFalse(alarms.book.value!!.alarms.single().enabled)
    }

    @Test
    fun `an alarm switched as the band leaves is kept as the band last said it`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        alarms.setEnabled(seven, true)
        assertTrue("shown at once", alarms.last.value!!.alarms.single().enabled)
        alarms.onDisconnected()
        assertNull(alarms.book.value)
        assertFalse("the band may never have got it", alarms.last.value!!.alarms.single().enabled)
    }

    @Test
    fun `out of reach an alarm keeps its switch`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        link.isReady = false
        assertFalse(alarms.setEnabled(seven, true))
        assertFalse(alarms.book.value!!.alarms.single().enabled)
    }

    @Test
    fun `a refused list is unknown, not empty`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        val schedule = schedule()
        BandList.entries.forEach {
            alarms.onBand(Incoming.ListRefused(it, 1))
            schedule.onBand(Incoming.ListRefused(it, 1))
        }
        assertNull(alarms.book.value)
        assertTrue(alarms.answers.readRefused.value && schedule.clockAnswers.readRefused.value && schedule.taskAnswers.readRefused.value)
        alarms.refresh()
        assertFalse("asked again", alarms.answers.readRefused.value)
    }

    // --- tasks ---

    @Test
    fun `clocks tell a full list from a refusal, and tasks tell every refused change`() = runTest {
        val schedule = schedule()
        val clocks = refusals(schedule.clockAnswers)
        val tasks = refusals(schedule.taskAnswers)
        schedule.onBand(Incoming.WorldClocksChanged(subtype = 11, status = WorldClocks.STATUS_FULL))
        schedule.onBand(Incoming.WorldClocksChanged(subtype = 13, status = 9))
        schedule.onBand(Incoming.TasksChanged(subtype = 18, newId = null, error = 1))
        schedule.onBand(Incoming.TasksChanged(subtype = 18, newId = null, error = 0))
        runCurrent()
        assertEquals(listOf(BandRefusal.FULL, BandRefusal.REFUSED), clocks)
        assertEquals(listOf(BandRefusal.REFUSED), tasks)
    }

    /** A 17/14 reply with one task, as the band encodes it. [status]: 1 open, 2 done. */
    private fun taskList(status: Int): Incoming.TaskList {
        val task = number(3, 15) + bytes(5, "Milk".toByteArray()) + number(7, 2) + number(8, status)
        val list = bytes(1, number(1, 9) + bytes(2, task)) + number(2, 40)
        return Incoming.parse(17, 14, number(1, 17) + number(2, 14) + bytes(19, bytes(10, list))) as Incoming.TaskList
    }

    private fun number(field: Int, value: Int) = tag(field, 0) + value.toByte()

    private fun bytes(field: Int, value: ByteArray) = tag(field, 2) + value.size.toByte() + value

    private fun tag(field: Int, wire: Int): ByteArray {
        val t = (field shl 3) or wire
        return if (t < 0x80) byteArrayOf(t.toByte()) else byteArrayOf(((t and 0x7F) or 0x80).toByte(), (t shr 7).toByte())
    }

    private fun TestScope.schedule() =
        BandSchedule(link, backgroundScope, clock = { testScheduler.currentTime }) { true }

    private fun BandSchedule.tick() = setDone(tasks.value!!.tasks.single(), true)

    @Test
    fun `a tick the band kept is only read back`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        assertTrue(schedule.tick())
        assertEquals(listOf("17/20"), link.commands)
        advanceTimeBy(1_501)
        assertEquals(listOf("17/20", "17/14"), link.commands)
        schedule.onBand(taskList(status = 2))
        advanceTimeBy(10_000)
        assertEquals(2, link.sent.size)
    }

    @Test
    fun `a tick the band ignored goes once more as an edit`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        advanceTimeBy(1_501)
        schedule.onBand(taskList(status = 1))
        advanceTimeBy(1_501)
        assertEquals(listOf("17/20", "17/14", "17/17", "17/14"), link.commands)
        schedule.onBand(taskList(status = 2))
        advanceTimeBy(10_000)
        assertEquals("settled", 4, link.sent.size)
    }

    @Test
    fun `a dropped link forgets the pending tick`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        schedule.onDisconnected()
        assertNull(schedule.tasks.value)
        advanceTimeBy(10_000)
        schedule.onBand(taskList(status = 1))
        runCurrent()
        assertEquals("not read back, nor sent again on the next connection", listOf("17/20"), link.commands)
    }

    // --- worn, charging, asleep ---

    @Test
    fun `the state is asked a moment after login, and by the screen only once answered`() = runTest {
        val feed = BandStateFeed(link, backgroundScope)
        feed.onReady()
        feed.refresh()
        advanceTimeBy(1_000)
        assertEquals(0, link.sent.size)
        advanceTimeBy(1)
        assertEquals(1, link.sent.size)
        feed.onBand(Incoming.BandState(DeviceState(charging = false, worn = true, asleep = false)))
        feed.refresh()
        assertEquals(2, link.sent.size)
    }

    @Test
    fun `the charger coming or going asks for the battery`() = runTest {
        val feed = BandStateFeed(link, backgroundScope)
        feed.onBand(Incoming.BandState(DeviceState(charging = false, worn = false, asleep = false)))
        assertEquals("the first reading is no change", 0, link.batteryRequests)
        feed.onBand(Incoming.BandState(DeviceState(charging = true, worn = null, asleep = null)))
        assertEquals(1, link.batteryRequests)
        assertEquals("what an update leaves out stays", DeviceState(true, false, false), feed.state.value)
        feed.onBand(Incoming.BandState(DeviceState(charging = null, worn = true, asleep = null)))
        assertEquals(1, link.batteryRequests)
    }

    @Test
    fun `a band that is on the charger before it was asked anything asks for the battery too`() = runTest {
        val feed = BandStateFeed(link, backgroundScope)
        link.state.value = LinkState.Connected(battery = BatteryStatus(72, false))
        feed.onBand(Incoming.BandState(DeviceState(charging = null, worn = false, asleep = null)))
        assertEquals("nothing about the charger yet", 0, link.batteryRequests)
        feed.onBand(Incoming.BandState(DeviceState(charging = true, worn = null, asleep = null)))
        assertEquals(1, link.batteryRequests)
        link.state.value = LinkState.Connected(battery = BatteryStatus(72, true))
        feed.onBand(Incoming.BandState(DeviceState(charging = true, worn = false, asleep = false)))
        assertEquals("the battery already says so", 1, link.batteryRequests)
    }

    @Test
    fun `a dropped link makes worn unknown, once`() = runTest {
        val worn = mutableListOf<Boolean?>()
        val feed = BandStateFeed(link, backgroundScope, onWorn = { worn += it })
        feed.onDisconnected()
        assertEquals(emptyList<Boolean?>(), worn)
        feed.onBand(Incoming.BandState(DeviceState(charging = null, worn = true, asleep = null)))
        feed.onDisconnected()
        feed.onDisconnected()
        assertEquals(listOf(true, null), worn)
        assertNull(feed.state.value)
    }

    @Test
    fun `asleep is passed on only once the band has said it`() = runTest {
        val asleep = mutableListOf<Boolean?>()
        val feed = BandStateFeed(link, backgroundScope, onAsleep = { asleep += it })
        feed.onBand(Incoming.BandState(DeviceState(charging = false, worn = true, asleep = null)))
        assertEquals(emptyList<Boolean?>(), asleep)
        feed.onBand(Incoming.BandState(DeviceState(charging = null, worn = null, asleep = true)))
        feed.onDisconnected()
        assertEquals(listOf(true, null), asleep)
    }
}
