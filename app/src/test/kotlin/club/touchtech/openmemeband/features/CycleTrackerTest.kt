package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.ShadowFullDisk
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.features.BandPeriod
import club.touchtech.openmemeband.protocol.features.Incoming
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What cycle tracking sends to the band, and when it must send nothing. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CycleTrackerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private var allowed = true
    private val start: LocalDate = LocalDate.now().minusDays(10)

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().filter { it.name.startsWith("cycle.json") }.forEach(File::delete)
    }

    private fun TestScope.tracker() = CycleTracker(context, link, backgroundScope) { allowed }

    private fun history(start: LocalDate, updated: Long) =
        Incoming.CycleRecords(listOf(BandPeriod(start, start.plusDays(4), updated, deleted = false)), status = 0)

    private fun aMinuteAgo() = System.currentTimeMillis() / 1000 - 60

    @Test
    fun `nothing goes out while tracking is off`() = runTest {
        val cycle = tracker()
        cycle.onReady()
        cycle.periodStarted(start)
        advanceTimeBy(10_000)
        assertEquals(emptyList<String>(), link.commands)
        assertEquals("still kept on the phone", 1, cycle.data.value.periods.size)
    }

    @Test
    fun `nothing goes out when the profile rules it out`() = runTest {
        allowed = false
        val cycle = tracker()
        cycle.setEnabled(true)
        cycle.periodStarted(start)
        cycle.onReady()
        advanceTimeBy(10_000)
        assertEquals(emptyList<String>(), link.commands)
    }

    @Test
    fun `a band that keeps no history gets the day table`() = runTest {
        val cycle = tracker()
        cycle.setEnabled(true)
        assertEquals("its own history is asked for first", listOf("8/20"), link.commands)
        advanceTimeBy(5_001)
        assertEquals(listOf("8/20", "8/38"), link.commands)
        assertEquals(CycleBandStatus.SENT_TABLE, cycle.status.value)
        cycle.periodStarted(start)
        assertEquals("not asked again on this connection", listOf("8/20", "8/38", "8/38"), link.commands)
    }

    @Test
    fun `a newer history on the band is taken, not overwritten`() = runTest {
        val cycle = tracker()
        cycle.setEnabled(true)
        cycle.onBand(history(start, aMinuteAgo()))
        advanceTimeBy(10_000)
        assertEquals(listOf("8/20"), link.commands)
        assertEquals(CycleBandStatus.TOOK_BAND, cycle.status.value)
        assertEquals(listOf(start), cycle.data.value.periods.map { it.start })
        assertEquals("saved too", cycle.data.value, CycleFile.load(context))
    }

    @Test
    fun `an older history on the band is replaced`() = runTest {
        val cycle = tracker()
        cycle.periodStarted(start)
        cycle.setEnabled(true)
        cycle.onBand(history(start.minusDays(3), updated = 1_000))
        assertEquals(listOf("8/20", "8/38"), link.commands)
        assertEquals(CycleBandStatus.SENT_HISTORY, cycle.status.value)
        assertEquals(listOf(start), cycle.data.value.periods.map { it.start })
    }

    @Test
    fun `an answer that comes after the link dropped changes nothing`() = runTest {
        val cycle = tracker()
        cycle.setEnabled(true)
        cycle.onDisconnected()
        cycle.onBand(history(start, aMinuteAgo()))
        advanceTimeBy(10_000)
        assertTrue(cycle.data.value.periods.isEmpty())
        assertEquals("the timeout ended with the connection", listOf("8/20"), link.commands)
    }

    @Test
    @Config(shadows = [ShadowFullDisk::class])
    fun `erasing it all leaves nothing to be written later either`() = runTest {
        val data = CycleData(enabled = true, periods = listOf(Period(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 5), updated = 1)))
        try {
            ShadowFullDisk.full = true
            CycleFile.save(context, data)
            assertEquals("the phone is full, so it holds in memory", data.periods, CycleFile.load(context).periods)
            CycleFile.save(context, CycleData())
        } finally {
            ShadowFullDisk.full = false
        }
        Unsaved.tryAgain()
        assertEquals(CycleData(), CycleFile.load(context))
        assertEquals("no file of it is left", emptyList<String>(), context.filesDir.list().orEmpty().filter { it.startsWith("cycle.json") })
    }
}
