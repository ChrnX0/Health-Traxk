package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandList
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Tasks
import club.touchtech.openmemeband.protocol.features.WorldClocks
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.ui.band.Sent
import club.touchtech.openmemeband.ui.band.sendUntilChanged
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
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

    /** For whoever mustn't go by a guess, as a mode of life that has to know what to put back. */
    @Test
    fun `nothing is sure from the moment a switch goes out until a list tells how it ended`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        val on = Incoming.AlarmList(listOf(seven.copy(enabled = true)), max = 10)
        assertNull(alarms.confirmed)
        alarms.onBand(on)
        assertTrue(alarms.confirmed!!.alarms.single().enabled)
        alarms.setEnabled(seven.copy(enabled = true), false)
        // The band sends the list that was asked for before the switch.
        alarms.onBand(on)
        assertNull("on its way", alarms.confirmed)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 0))
        assertNull("answered, and not read back", alarms.confirmed)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        assertFalse(alarms.confirmed!!.alarms.single().enabled)
        alarms.setEnabled(seven, true)
        advanceTimeBy(20_000)
        assertNull("a band that says nothing may have taken it", alarms.confirmed)
        alarms.onDisconnected()
        assertNull(alarms.confirmed)
    }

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

    private val eight = seven.copy(id = 2, hour = 8)

    private fun BandAlarms.on() = book.value!!.alarms.map { it.enabled }

    @Test
    fun `the answer to one switch says nothing about the next one`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(listOf(seven, eight), max = 10))
        alarms.setEnabled(seven, true)
        alarms.setEnabled(eight, true)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 0))
        val between = Incoming.AlarmList(listOf(seven.copy(enabled = true), eight), max = 10)
        alarms.onBand(between)
        assertEquals("the second is still on its way", listOf(true, true), alarms.on())
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 0))
        alarms.onBand(between)
        assertEquals("from here on the band has the last word", listOf(true, false), alarms.on())
    }

    @Test
    fun `a refused switch goes back alone`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        alarms.onBand(Incoming.AlarmList(listOf(seven, eight), max = 10))
        alarms.setEnabled(seven, true)
        alarms.setEnabled(eight, true)
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 1))
        assertEquals(listOf(false, true), alarms.on())
    }

    @Test
    fun `a refused switch is told though a list asked for before comes as it goes out`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        val list = Incoming.AlarmList(listOf(seven), max = 10)
        alarms.onBand(list)
        val sent = async {
            sendUntilChanged(alarms.told, alarms.told.value, 8_000, alarms.answers.refusals) {
                // The page asks for the list as it opens, and that answer can come at the moment of the tap.
                alarms.onBand(list)
                alarms.setEnabled(seven, true)
            }
        }
        runCurrent()
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 1))
        assertEquals(Sent.REFUSED, sent.await())
    }

    @Test
    fun `a switch is over with the list that says how it is, whether the band answered it or not`() = runTest {
        val alarms = BandAlarms(link, backgroundScope)
        val on = Incoming.AlarmList(listOf(seven.copy(enabled = true)), max = 10)
        alarms.onBand(Incoming.AlarmList(listOf(seven), max = 10))
        fun switched() = async { sendUntilChanged(alarms.told, alarms.told.value, 8_000, alarms.answers.refusals) { alarms.setEnabled(seven, true) } }
        val answered = switched()
        runCurrent()
        alarms.onBand(Incoming.AlarmsChanged(subtype = 5, status = 0))
        alarms.onBand(on)
        assertEquals(Sent.CHANGED, answered.await())
        val silent = switched()
        // Four seconds without an answer, and the app asks for the list.
        advanceTimeBy(4_001)
        alarms.onBand(on)
        assertEquals(Sent.CHANGED, silent.await())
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
        val day = Fields().int(1, 2026).int(2, 12).int(3, 25)
        val time = Fields().int(1, 8).int(2, 0)
        val task = Fields().message(1, day).message(2, time).int(3, 15).text(5, "Milk").int(7, 2).int(8, status)
        val list = Fields().message(1, Fields().int(1, 9).message(2, task)).int(2, 40)
        return Incoming.parse(17, 14, Fields().int(1, 17).int(2, 14).message(19, Fields().message(10, list)).encode()) as Incoming.TaskList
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
    fun `a task edited on a page opened before it was ticked stays ticked`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        val open = schedule.tasks.value!!.tasks.single()
        schedule.onBand(taskList(status = 2))
        schedule.saveTask(open, open.draft.copy(title = "Bread"))
        val sent = Message(link.sent.last()).message(19)!!.message(15)!!.message(2)!!
        assertEquals("Bread", sent.text(5))
        assertEquals("done", 2, sent.int(8))
    }

    private fun BandSchedule.shown() = shownTasks.value!!.tasks.single().done

    @Test
    fun `a tick shows at once, and stays through a list asked for before it`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        assertTrue("at once", schedule.shown() && schedule.lastTasks.value!!.tasks.single().done)
        assertFalse("not from the band", schedule.tasks.value!!.tasks.single().done)
        advanceTimeBy(500)
        schedule.onBand(taskList(status = 1))
        assertTrue("on its way", schedule.shown())
        val edited = schedule.shownTasks.value!!.tasks.single()
        schedule.saveTask(edited, edited.draft.copy(title = "Bread"))
        assertEquals("an edit right after it keeps it", 2, Message(link.sent.last()).message(19)!!.message(15)!!.message(2)!!.int(8))
        schedule.onDisconnected()
        assertFalse("the band may never have got it", schedule.lastTasks.value!!.tasks.single().done)
    }

    @Test
    fun `a tick the band never takes goes back`() = runTest {
        val schedule = schedule()
        val refusals = refusals(schedule.taskAnswers)
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        repeat(2) {
            advanceTimeBy(1_501)
            assertTrue(schedule.shown())
            schedule.onBand(taskList(status = 1))
        }
        runCurrent()
        assertFalse(schedule.shown())
        assertEquals(listOf(BandRefusal.REFUSED), refusals)
        schedule.tick()
        advanceTimeBy(8_001)
        assertFalse("without an answer too", schedule.shown())
    }

    @Test
    fun `a task unticked on the wrist stays so, whatever was on its way`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        advanceTimeBy(1_000)
        schedule.onBand(Incoming.TaskMarked(Tasks.Mark(id = 9, source = 2, done = false, time = 0)))
        assertFalse("at once", schedule.shown())
        advanceTimeBy(1_501)
        schedule.onBand(taskList(status = 1))
        advanceTimeBy(10_000)
        assertEquals("not ticked again", listOf("17/20", "17/14"), link.commands)
    }

    @Test
    fun `a tick that the band only repeats is still looked up in its list`() = runTest {
        val schedule = schedule()
        schedule.onBand(taskList(status = 1))
        schedule.tick()
        schedule.onBand(Incoming.TaskMarked(Tasks.Mark(id = 9, source = 2, done = true, time = 0)))
        advanceTimeBy(1_501)
        schedule.onBand(taskList(status = 1))
        assertEquals("sent once more, as an edit", "17/17", link.commands.last())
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
    fun `a band that was silent after login is asked how it is again, and one that never says so is left alone`() = runTest {
        val feed = BandStateFeed(link, backgroundScope)
        feed.onReady()
        advanceTimeBy(61_500)
        assertEquals(2, link.sent.size)
        feed.onBand(Incoming.BandState(DeviceState(charging = false, worn = true, asleep = false)))
        advanceTimeBy(600_000)
        assertEquals("it has said so", 2, link.sent.size)
        feed.onDisconnected()
        feed.onReady()
        advanceTimeBy(3_600_000)
        assertEquals("three more, and no more", 5, link.sent.size)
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
        val feed = BandStateFeed(link, backgroundScope, onAsleep = { now, _ -> asleep += now })
        feed.onBand(Incoming.BandState(DeviceState(charging = false, worn = true, asleep = null)))
        assertEquals(emptyList<Boolean?>(), asleep)
        feed.onBand(Incoming.BandState(DeviceState(charging = null, worn = null, asleep = true)))
        feed.onDisconnected()
        assertEquals(listOf(true, null), asleep)
    }
}
