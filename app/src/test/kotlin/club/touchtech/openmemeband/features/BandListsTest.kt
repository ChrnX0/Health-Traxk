package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the band keeps and the app only mirrors: alarms, tasks, worn and charging. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandListsTest {
    private val link = FakeBandLink()

    // --- alarms ---

    @Test
    fun `alarms are read again after a change, even a refused one`() {
        val alarms = BandAlarms(link)
        alarms.onBand(Incoming.AlarmList(emptyList(), max = 10))
        assertEquals(10, alarms.book.value?.max)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 1, status = 2))
        assertEquals(1, link.sent.size)
        alarms.onDisconnected()
        assertNull(alarms.book.value)
    }

    // --- tasks ---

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
        BandSchedule(RuntimeEnvironment.getApplication(), link, backgroundScope, clock = { testScheduler.currentTime }) { true }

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
