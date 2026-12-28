package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.activity.WearLog.Entry
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import club.touchtech.openmemeband.protocol.features.SleepWatch.Change
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Times in seconds. */
class SleepWatchTest {
    private val minute = 60L
    private val hour = 60 * minute
    private val quarter = 15 * minute

    private val said = mutableListOf<Change>()
    private val watch = SleepWatch { said += it }

    private fun asleep(at: Long) = Change(asleep = true, at)
    private fun awake(at: Long) = Change(asleep = false, at)
    private fun unknown(at: Long) = Change(asleep = null, at)

    /** What it said since the last look at it. */
    private fun assertSaid(vararg changes: Change) {
        assertEquals(changes.toList(), said)
        said.clear()
    }

    /** Connected at 0 with its wearer up. */
    private fun up() {
        watch.linked(0)
        watch.look(3 * minute)
        assertSaid(awake(3 * minute))
    }

    private fun fallAsleep(at: Long) {
        watch.asked(Ask.WATCH, at)
        watch.look(at + quarter)
        assertSaid(asleep(at + quarter))
    }

    @Test
    fun `asleep once the band has watched the phone for a quarter of an hour`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.look(hour + quarter - 1)
        assertSaid()
        watch.look(hour + quarter)
        assertSaid(asleep(hour + quarter))
    }

    @Test
    fun `awake as soon as the band stops watching`() {
        up()
        fallAsleep(hour)
        watch.asked(Ask.STOP_WATCHING, 9 * hour)
        assertSaid(awake(9 * hour))
    }

    @Test
    fun `someone who only lay still for a while never slept`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.asked(Ask.STOP_WATCHING, hour + 14 * minute)
        watch.look(hour + 16 * minute)
        assertSaid()
        watch.asked(Ask.WATCH, 2 * hour)
        watch.look(2 * hour + 14 * minute)
        assertSaid()
    }

    @Test
    fun `a phone that slept meanwhile still learns when it was`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.look(5 * hour)
        assertSaid(asleep(hour + quarter))
    }

    @Test
    fun `a sleep nobody looked at before it ended is told too`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.asked(Ask.STOP_WATCHING, 2 * hour)
        assertSaid(asleep(hour + quarter), awake(2 * hour))
        watch.asked(Ask.WATCH, 3 * hour)
        watch.unlinked(4 * hour)
        assertSaid(asleep(3 * hour + quarter), unknown(4 * hour))
    }

    @Test
    fun `each change is told once`() {
        up()
        watch.look(4 * minute)
        assertSaid()
        fallAsleep(hour)
        watch.look(2 * hour)
        watch.asked(Ask.WATCH, 2 * hour)
        assertSaid()
        watch.asked(Ask.STOP_WATCHING, 3 * hour)
        watch.asked(Ask.STOP_WATCHING, 3 * hour)
        assertSaid(awake(3 * hour))
    }

    @Test
    fun `following how the phone moves says nothing of sleep`() {
        up()
        watch.asked(Ask.TRACE, hour)
        watch.asked(Ask.FINISH_TRACE, hour + minute)
        watch.look(2 * hour)
        assertSaid()
    }

    @Test
    fun `a band that is back and doesn't ask has its wearer up`() {
        watch.linked(0)
        watch.look(3 * minute - 1)
        assertSaid()
        watch.look(10 * minute)
        assertSaid(awake(3 * minute))
    }

    @Test
    fun `nobody knows while the band is away`() {
        up()
        fallAsleep(hour)
        watch.unlinked(2 * hour)
        assertSaid(unknown(2 * hour))
        watch.look(9 * hour)
        watch.unlinked(9 * hour)
        assertSaid()
    }

    @Test
    fun `asleep before the band was out of reach and still so when it is back`() {
        up()
        fallAsleep(hour)
        watch.unlinked(2 * hour)
        watch.linked(5 * hour)
        assertSaid(unknown(2 * hour))
        watch.asked(Ask.WATCH, 5 * hour + 2)
        assertSaid(asleep(5 * hour + 2))
    }

    @Test
    fun `woken up while the band was out of reach`() {
        up()
        fallAsleep(hour)
        watch.unlinked(2 * hour)
        watch.linked(5 * hour)
        watch.look(5 * hour + 3 * minute)
        assertSaid(unknown(2 * hour), awake(5 * hour + 3 * minute))
        // A new sleep takes as long as any.
        watch.asked(Ask.WATCH, 6 * hour)
        watch.look(6 * hour + 14 * minute)
        assertSaid()
    }

    @Test
    fun `the evening after isn't the same sleep`() {
        up()
        fallAsleep(hour)
        watch.unlinked(2 * hour)
        watch.linked(23 * hour)
        assertSaid(unknown(2 * hour))
        watch.asked(Ask.WATCH, 23 * hour + 2)
        assertSaid(awake(23 * hour + 2))
        watch.look(23 * hour + 20 * minute)
        assertSaid(asleep(23 * hour + 2 + quarter))
    }

    @Test
    fun `a contact that fails for a few minutes doesn't start the quarter of an hour again`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.unlinked(hour + 5 * minute)
        watch.linked(hour + 8 * minute)
        watch.asked(Ask.WATCH, hour + 8 * minute)
        assertSaid(unknown(hour + 5 * minute), awake(hour + 8 * minute))
        watch.look(hour + quarter)
        assertSaid(asleep(hour + quarter))
    }

    @Test
    fun `out of reach for long enough to get up and lie down again starts it again`() {
        up()
        watch.asked(Ask.WATCH, hour)
        watch.unlinked(hour + 5 * minute)
        val back = hour + 40 * minute
        watch.linked(back)
        watch.asked(Ask.WATCH, back)
        assertSaid(unknown(hour + 5 * minute), awake(back))
        watch.look(back + quarter - 1)
        assertSaid()
        watch.look(back + quarter)
        assertSaid(asleep(back + quarter))
    }

    /** The app is closed and open again, on a phone whose clock may have started from 0 meanwhile, and knows what it wrote down. */
    private fun restarted(log: List<Entry>, clock: Long = 0) = SleepWatch { said += it }.also { watch ->
        SleepWatch.asleepSince(log)?.let { watch.resume(it - clock) }
    }

    private val slept = listOf(Entry(hour + quarter, WearLog.Event.ON), Entry(hour + quarter + 1, WearLog.Event.UNKNOWN))

    @Test
    fun `asleep before the app was closed and still so when it is open again`() {
        val again = restarted(slept)
        again.linked(5 * hour)
        again.asked(Ask.WATCH, 5 * hour + 2)
        assertSaid(asleep(5 * hour + 2))
    }

    @Test
    fun `the phone itself was off meanwhile`() {
        val again = restarted(slept, clock = 5 * hour)
        again.linked(20)
        again.asked(Ask.WATCH, 22)
        assertSaid(asleep(22))
    }

    @Test
    fun `woken up while the app was closed`() {
        val again = restarted(slept)
        again.linked(5 * hour)
        again.look(5 * hour + 3 * minute)
        assertSaid(awake(5 * hour + 3 * minute))
        again.asked(Ask.WATCH, 6 * hour)
        again.look(6 * hour + 14 * minute)
        assertSaid()
    }

    @Test
    fun `open again in the evening, it is another sleep`() {
        val again = restarted(slept)
        again.linked(23 * hour)
        again.asked(Ask.WATCH, 23 * hour + 2)
        assertSaid(awake(23 * hour + 2))
    }

    @Test
    fun `up when the app was closed`() {
        val again = restarted(slept + Entry(8 * hour, WearLog.Event.OFF) + Entry(8 * hour + 1, WearLog.Event.UNKNOWN))
        again.linked(9 * hour)
        again.asked(Ask.WATCH, 9 * hour + 2)
        assertSaid(awake(9 * hour + 2))
        assertNull(SleepWatch.asleepSince(emptyList()))
    }

    @Test
    fun `a sleep heard in two pieces began with the first`() {
        assertEquals(hour, SleepWatch.asleepSince(slept + Entry(4 * hour, WearLog.Event.ON) + Entry(6 * hour, WearLog.Event.UNKNOWN)))
    }

    @Test
    fun `what the band said meanwhile counts more than what was written down`() {
        val again = SleepWatch { said += it }
        again.linked(5 * hour)
        again.look(5 * hour + 3 * minute)
        again.resume(hour)
        again.asked(Ask.WATCH, 6 * hour)
        assertSaid(awake(5 * hour + 3 * minute))
    }

    @Test
    fun `what the band asks before the app is done connecting counts`() {
        watch.asked(Ask.WATCH, 0)
        assertSaid(awake(0))
        watch.linked(1)
        watch.look(quarter)
        assertSaid(asleep(quarter))
    }

    @Test
    fun `it says when to look again`() {
        assertNull(watch.lookAt)
        watch.linked(0)
        assertEquals(3 * minute, watch.lookAt)
        watch.look(3 * minute)
        assertNull(watch.lookAt)
        watch.asked(Ask.WATCH, hour)
        assertEquals(hour + quarter, watch.lookAt)
        watch.look(hour + quarter)
        assertNull(watch.lookAt)
        watch.asked(Ask.STOP_WATCHING, 2 * hour)
        assertNull(watch.lookAt)
        watch.unlinked(3 * hour)
        assertNull(watch.lookAt)
    }
}
