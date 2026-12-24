package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandDaysOff
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HolidayCalendar
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The days off on their way to the band: when they go, and what is known of them afterwards. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "pt-rBR")
class DaysOffFeedTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val today = MutableStateFlow(LocalDate.of(2026, 12, 23))
    private val band = BandDaysOff { today.value.year }
    private val book = MutableStateFlow<AlarmBook?>(null)
    private val address = MutableStateFlow<String?>("AA:BB:CC:DD:EE:FF")
    private lateinit var memory: SettingMemory

    /** What the band answers instead of what it thinks of the calendar; or nothing at all. */
    private var status: Int? = null
    private var silent = false

    private val alarms = AlarmBook(listOf(BandAlarm(1, 6, 30, AlarmRepeat.WORKDAYS, 0, enabled = true, smart = false)), max = 10, calendar = true)
    private val christmas = LocalDate.of(2026, 12, 25)
    private val vacation = DaysOffStore.Own("v", "Férias", MarkedDays(LocalDate.of(2027, 1, 11), LocalDate.of(2027, 1, 30), works = false, everyYear = false))

    @Before
    fun forget() {
        context.filesDir.listFiles()?.forEach { it.delete() }
        context.getSharedPreferences(SettingMemory.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun TestScope.feed(): DaysOffFeed {
        memory = SettingMemory(context, backgroundScope, address) { testScheduler.currentTime }
        val feed = DaysOffFeed(context, link, backgroundScope, book, memory, today)
        link.onSend = { bytes ->
            val command = Message(bytes)
            if (!silent && command.int(2) == 6) {
                val answer = status ?: band.take(command.message(19))
                backgroundScope.launch {
                    delay(40)
                    feed.onBand(Incoming.Ack(17, 6, answer))
                }
            }
        }
        runCurrent()
        return feed
    }

    /** The years sent since the last look. */
    private fun sent(): List<Int> = link.sent.map { HolidayCalendar.read(it)!!.year }.also { link.sent.clear() }

    /** Long enough for a change to be the last one, and for the band to answer for both years. */
    private fun TestScope.settle(ms: Long = 3_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** Only the wait for another change: what goes first has just gone. */
    private fun TestScope.quiet() = settle(1_000)

    @Test
    fun `until it is told to follow, the band gets nothing, not even when it asks`() = runTest {
        val feed = feed()
        book.value = alarms
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        settle(20_000)
        assertEquals(emptyList<Int>(), sent())
        assertEquals(DaysOffFeed.State.OFF, feed.state.value)
        assertTrue("the band goes on with its plain week", band.works(christmas))
    }

    @Test
    fun `told to follow, it gets this year and the next, one at a time`() = runTest {
        val feed = feed()
        book.value = alarms
        DaysOffStore.setOnBand(context, true)
        quiet()
        assertEquals("the second waits for the answer to the first", listOf(2026), sent())
        assertEquals(DaysOffFeed.State.WAITING, feed.state.value)
        settle()
        assertEquals(listOf(2027), sent())
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
        assertFalse(band.works(christmas))
        assertFalse(band.works(LocalDate.of(2027, 1, 1)))
        assertTrue(band.works(LocalDate.of(2027, 1, 4)))
        settle(60_000)
        assertEquals("and not again", emptyList<Int>(), sent())
    }

    @Test
    fun `changes made one after the other go out once, after the last`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle(5_000)
        sent()
        for (holiday in listOf(BrazilHoliday.CORPUS_CHRISTI, BrazilHoliday.CARNIVAL_MONDAY, BrazilHoliday.CARNIVAL_TUESDAY)) {
            DaysOffStore.setHoliday(context, holiday, off = true)
            advanceTimeBy(500)
        }
        assertEquals("more may come", emptyList<Int>(), sent())
        assertEquals(DaysOffFeed.State.WAITING, feed.state.value)
        settle(5_000)
        assertEquals(listOf(2026, 2027), sent())
        assertFalse(band.works(BrazilHoliday.CORPUS_CHRISTI.date(2027)))
        assertFalse(band.works(BrazilHoliday.CARNIVAL_TUESDAY.date(2027)))
    }

    @Test
    fun `asked while its alarms are still unread, it is answered once they are`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        feed.onBand(Incoming.HolidayCalendarRequest(2027))
        settle()
        assertEquals("whether this band takes one isn't known yet", emptyList<Int>(), sent())
        assertEquals(DaysOffFeed.State.UNKNOWN, feed.state.value)
        book.value = alarms
        settle()
        assertEquals(listOf(2026, 2027), sent())
    }

    @Test
    fun `it asks once a day, and gets the same again`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        feed.onBand(Incoming.HolidayCalendarRequest(2027))
        settle()
        assertEquals(listOf(2026, 2027), sent())
        feed.onBand(Incoming.HolidayCalendarRequest(1971))
        settle()
        assertEquals("next year, by a band whose clock isn't set", listOf(2027), sent())
        assertEquals("only the first time was a change", 1, memory.records.value.changes.size)
    }

    @Test
    fun `a band without such alarms gets nothing`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms.copy(calendar = false)
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        settle(20_000)
        assertEquals(emptyList<Int>(), sent())
        assertEquals(DaysOffFeed.State.NOT_OFFERED, feed.state.value)
    }

    @Test
    fun `a day marked later goes too, and only the year it is in`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        DaysOffStore.save(context, vacation)
        settle()
        assertEquals(listOf(2027), sent())
        assertFalse(band.works(LocalDate.of(2027, 1, 15)))
        WorkWeekStore.change(context) { setOf(DayOfWeek.SUNDAY) }
        settle()
        assertEquals("the week is in both", listOf(2026, 2027), sent())
        assertTrue(band.works(LocalDate.of(2026, 12, 26)))
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `changed again while the first change is on its way, the band ends with the last`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        quiet()
        DaysOffStore.setHoliday(context, BrazilHoliday.CHRISTMAS, off = false)
        settle()
        assertEquals(listOf(2026, 2026, 2027), sent())
        assertTrue(band.works(christmas))
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `out of reach a change waits, and goes when the band is back`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        link.isReady = false
        book.value = null
        feed.onDisconnected()
        DaysOffStore.save(context, vacation)
        settle(60_000)
        assertEquals(emptyList<Int>(), sent())
        assertEquals(DaysOffFeed.State.WAITING, feed.state.value)
        assertTrue("until then an alarm still rings in the vacation", HolidayCalendar.isWorkday(LocalDate.of(2027, 1, 15), feed.held.value))
        link.isReady = true
        book.value = alarms
        settle()
        assertEquals(listOf(2027), sent())
        assertFalse(HolidayCalendar.isWorkday(LocalDate.of(2027, 1, 15), feed.held.value))
    }

    @Test
    fun `turned off, the band goes back to its plain week, once`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        DaysOffStore.setOnBand(context, false)
        runCurrent()
        assertEquals("still to be put back", DaysOffFeed.State.WAITING, feed.state.value)
        settle()
        assertEquals(listOf(2026, 2027), sent())
        assertTrue(band.works(christmas))
        assertFalse(band.works(LocalDate.of(2026, 12, 26)))
        assertEquals(DaysOffFeed.State.OFF, feed.state.value)
        assertEquals(listOf(ListEdit.DELETE.name, ListEdit.SAVE.name), memory.records.value.changes.map { it.after })
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        settle(60_000)
        assertEquals(emptyList<Int>(), sent())
    }

    @Test
    fun `turned off after the year turned, only the years to come are put back`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        link.isReady = false
        book.value = null
        feed.onDisconnected()
        today.value = LocalDate.of(2027, 1, 2)
        DaysOffStore.setOnBand(context, false)
        runCurrent()
        link.isReady = true
        book.value = alarms
        settle(20_000)
        assertEquals("the band turns down a year that is over", listOf(2027), sent())
        assertEquals(DaysOffFeed.State.OFF, feed.state.value)
    }

    @Test
    fun `a band that leaves before it answers is told again when it is back`() = runTest {
        DaysOffStore.setOnBand(context, true)
        silent = true
        val feed = feed()
        book.value = alarms
        quiet()
        assertEquals(listOf(2026), sent())
        link.isReady = false
        book.value = null
        feed.onDisconnected()
        quiet()
        assertEquals(DaysOffFeed.State.WAITING, feed.state.value)
        assertTrue("nobody said yes", feed.held.value.isEmpty())
        silent = false
        link.isReady = true
        book.value = alarms
        settle()
        assertEquals(listOf(2026, 2027), sent())
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `turned down, it isn't pressed, but a change or its own question is another try`() = runTest {
        DaysOffStore.setOnBand(context, true)
        status = 3
        val feed = feed()
        book.value = alarms
        settle()
        assertEquals("each year once", listOf(2026, 2027), sent())
        assertEquals(DaysOffFeed.State.REFUSED, feed.state.value)
        assertEquals(listOf(SettingOutcome.REFUSED), memory.records.value.changes.map { it.outcome })
        assertTrue("it still rings on Christmas", HolidayCalendar.isWorkday(christmas, feed.held.value))
        book.value = alarms.copy(alarms = emptyList())
        settle()
        assertEquals(emptyList<Int>(), sent())
        feed.onBand(Incoming.HolidayCalendarRequest(2026))
        settle()
        assertEquals(listOf(2026), sent())
        status = null
        feed.retry()
        settle()
        assertEquals(listOf(2026, 2027), sent())
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `turned down for one year, that isn't the last word while the other is on its way`() = runTest {
        DaysOffStore.setOnBand(context, true)
        status = 3
        val feed = feed()
        book.value = alarms
        quiet()
        assertEquals(listOf(2026), sent())
        settle(50)
        assertEquals("the first no is in, and the second year has just gone", listOf(2027), sent())
        assertEquals(DaysOffFeed.State.WAITING, feed.state.value)
        settle(50)
        assertEquals(DaysOffFeed.State.REFUSED, feed.state.value)
    }

    @Test
    fun `without an answer it is tried twice, and then told`() = runTest {
        DaysOffStore.setOnBand(context, true)
        silent = true
        val feed = feed()
        book.value = alarms
        settle(60_000)
        assertEquals(listOf(2026, 2026, 2027, 2027), sent())
        assertEquals(DaysOffFeed.State.NO_ANSWER, feed.state.value)
        assertEquals(listOf(SettingOutcome.NO_REPLY), memory.records.value.changes.map { it.outcome })
        silent = false
        link.isReady = false
        book.value = null
        feed.onDisconnected()
        quiet()
        assertEquals("another connection is another chance", DaysOffFeed.State.WAITING, feed.state.value)
        link.isReady = true
        book.value = alarms
        settle()
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `when the year turns, the one after goes too`() = runTest {
        DaysOffStore.setOnBand(context, true)
        val feed = feed()
        book.value = alarms
        settle()
        sent()
        today.value = LocalDate.of(2026, 12, 31)
        settle()
        assertEquals(emptyList<Int>(), sent())
        today.value = LocalDate.of(2027, 1, 1)
        settle()
        assertEquals(listOf(2028), sent())
        assertEquals(DaysOffFeed.State.ON_BAND, feed.state.value)
    }

    @Test
    fun `what the band took is remembered after the app is closed, for that band only`() = runTest {
        DaysOffStore.setOnBand(context, true)
        feed()
        book.value = alarms
        settle()
        sent()
        book.value = null
        link.isReady = false
        val again = feed()
        assertFalse(HolidayCalendar.isWorkday(christmas, again.held.value))
        assertEquals(DaysOffFeed.State.ON_BAND, again.state.value)
        address.value = "11:22:33:44:55:66"
        runCurrent()
        assertTrue(HolidayCalendar.isWorkday(christmas, again.held.value))
    }

    @Test
    fun `a calendar the band took is proof that it takes them`() = runTest {
        DaysOffStore.setOnBand(context, true)
        feed()
        assertFalse(BandListKeys.DAYS_OFF in memory.records.value.proven)
        book.value = alarms
        settle()
        assertTrue(BandListKeys.DAYS_OFF in memory.records.value.proven)
        assertEquals(listOf(SettingOutcome.CONFIRMED), memory.records.value.changes.filter { it.key == BandListKeys.DAYS_OFF }.map { it.outcome })
    }
}
