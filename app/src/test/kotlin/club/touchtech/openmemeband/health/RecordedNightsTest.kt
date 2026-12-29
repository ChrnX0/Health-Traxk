package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.RecordingHead
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which recording is of which night, asked from either side. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordedNightsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val store by lazy { HealthStore(context) }
    private val today = LocalDate.of(2026, 12, 24)
    private val before = today.minusDays(1)

    @Before
    fun empty() {
        File(context.filesDir, "recordings").deleteRecursively()
    }

    @After
    fun close() = store.close()

    private fun at(day: LocalDate, time: String) = day.atTime(LocalTime.parse(time)).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun slept(start: Long, end: Long, nap: Boolean = false, file: String = "sleep$start") = store.putSleep(
        HealthStore.Sleep(start, end, -10_800, 0, ((end - start) / 60).toInt(), 0, 0, null, null, null, nap),
        listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), file,
    )

    /** The band's recording, which begins ten minutes before [asleep]. */
    private fun recorded(asleep: Long, awake: Long, blocks: Int = 1): KeptRecording =
        RecordingStore.keep(context, recording(asleep - 600, awake = awake, blocks = blocks), now = at(today, "20:00")).copy(keptAt = 0)

    /** What the day [date] has, as the sleep page asks for it. */
    private fun recordingsOf(date: LocalDate): List<Long> =
        store.sleeps(0, at(today, "23:59")).byDay(ZoneId.systemDefault()).single { it.date == date }.let { store.recordingsOf(it, context) }.map { it.began }

    private fun dayOf(night: KeptRecording): LocalDate? = store.dayOf(night) { throw AssertionError("the whole file was read for what its first bytes say") }

    @Test
    fun `a night and its recording find each other, and so does a nap`() {
        slept(at(before.minusDays(1), "23:00"), at(before, "06:00"))
        slept(at(before, "23:30"), at(today, "07:00"))
        slept(at(today, "14:00"), at(today, "15:00"), nap = true)
        val nap = recorded(at(today, "14:05"), at(today, "15:10"))
        val night = recorded(at(before, "23:20"), at(today, "06:50"))
        val earlier = recorded(at(before.minusDays(1), "23:10"), at(before, "06:10"))
        assertEquals(listOf(before, today, today), listOf(earlier, night, nap).map(::dayOf))
        assertEquals(listOf(earlier.began), recordingsOf(before))
        assertEquals("the first one first", listOf(night.began, nap.began), recordingsOf(today))
    }

    @Test
    fun `the recording of a night the band sent no sleep for is of no day`() {
        slept(at(before, "23:30"), at(today, "07:00"))
        val lost = recorded(at(before.minusDays(1), "23:10"), at(before, "06:10"))
        val afternoon = recorded(at(today, "07:00"), at(today, "08:00"))
        assertNull(dayOf(lost))
        assertNull("the night was over as it began", dayOf(afternoon))
        assertEquals(emptyList<Long>(), recordingsOf(today))
    }

    /** Asleep on the sofa until half past eleven, then in bed: two sleeps of two days, which the band recorded as one. */
    @Test
    fun `a recording over the sleeps of two days is of the one it has most of`() {
        slept(at(before, "19:00"), at(before, "23:30"))
        slept(at(today, "00:10"), at(today, "07:00"))
        val night = recorded(at(before, "19:05"), at(today, "06:55"))
        assertEquals(today, dayOf(night))
        assertEquals(emptyList<Long>(), recordingsOf(before))
        assertEquals(listOf(night.began), recordingsOf(today))
    }

    /** Dozing off after nine counts for the night that follows, so its recording does too. */
    @Test
    fun `the recording of a nap late in the evening is of the next day, as the nap is`() {
        slept(at(before, "20:50"), at(before, "21:30"), nap = true)
        slept(at(before, "23:30"), at(today, "07:00"))
        val nap = recorded(at(before, "20:55"), at(before, "21:25"))
        assertEquals(today, dayOf(nap))
        assertEquals(listOf(nap.began), recordingsOf(today))
    }

    @Test
    fun `a night whose hours were corrected keeps its recording`() {
        val start = at(today, "02:00")
        val end = at(today, "05:00")
        slept(start, end)
        val night = recorded(at(today, "02:10"), at(today, "04:50"))
        // The band took a film for sleep and missed the rest of the night, or the other way round.
        for ((from, to) in listOf(at(today, "05:30") to at(today, "08:00"), at(before, "23:00") to at(today, "01:30"))) {
            SleepAdjustmentsStore.save(context, start, end, from, to)
            assertEquals(from, store.sleeps(0, at(today, "23:59")).single().start)
            assertEquals(today, dayOf(night))
            assertEquals(listOf(night.began), recordingsOf(today))
        }
    }

    @Test
    fun `when the band didn't say when they woke, the length of the recording does`() {
        val began = at(before, "23:00")
        slept(began + 30 * 60, at(today, "07:00"))
        val silent = KeptRecording(recordingId(began), 1, RecordingHead(finished = true, asleep = null, awake = null), 0, 0)
        assertNull(store.dayOf(silent) { 30 })
        assertEquals(today, store.dayOf(silent) { 31 })
        // Asleep at 23:10 and 20 minutes long, or 30.
        recorded(began + 600, awake = 0, blocks = 2)
        assertEquals(emptyList<Long>(), recordingsOf(today))
        recorded(began + 600, awake = 0, blocks = 3)
        assertEquals(listOf(began + 600), recordingsOf(today))
    }

    private fun isDeleted(asleep: Long?, awake: Long?) = store.isSleepDeleted(RecordingHead(finished = true, asleep, awake))

    @Test
    fun `a recording is of a deleted sleep, also after an import that has that sleep`() {
        val asleep = at(before, "23:30")
        val awake = at(today, "07:00")
        slept(asleep, awake)
        assertFalse(isDeleted(asleep - 600, awake))
        store.deleteSleepRange(asleep, asleep)
        assertTrue(isDeleted(asleep - 600, awake))
        assertFalse("the night after", isDeleted(at(today, "23:00"), at(today, "23:50")))
        slept(asleep, awake, file = HealthStore.IMPORT_FILE)
        assertTrue(isDeleted(asleep - 600, awake))
    }

    @Test
    fun `a recording that also has a sleep that wasn't deleted is not of a deleted one`() {
        val first = at(before, "19:00")
        val second = at(today, "00:10")
        slept(first, at(before, "23:50"))
        slept(second, at(today, "03:00"))
        store.deleteSleepRange(first, first)
        assertFalse(isDeleted(first, at(today, "03:00")))
        store.deleteSleepRange(second, second)
        assertTrue(isDeleted(first, at(today, "03:00")))
    }

    @Test
    fun `a night the band sent no sleep for isn't deleted for touching one that was`() {
        val nap = at(before, "21:00")
        slept(nap, at(before, "23:00"), nap = true)
        store.deleteSleepRange(nap, nap)
        assertFalse(isDeleted(at(before, "22:50"), at(today, "07:00")))
        assertTrue(isDeleted(nap, at(before, "22:50")))
    }

    @Test
    fun `without its hours nobody can tell that a recording is of a deleted sleep`() {
        slept(at(before, "23:30"), at(today, "07:00"))
        store.deleteSleepRange(0, at(today, "12:00"))
        assertFalse(isDeleted(null, at(today, "07:00")))
        assertFalse(isDeleted(at(before, "23:30"), null))
    }
}
