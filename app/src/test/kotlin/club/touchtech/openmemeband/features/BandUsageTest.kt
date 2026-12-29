package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.UsageFiles
import club.touchtech.openmemeband.health.FullHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.usage
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The band tells its own use, and the phone keeps it. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandUsageTest {
    private val t = 1_797_786_000L
    private val band = FakeBandLink()
    private var says: BandCapabilities? = BandCapabilities(0xf7efff3fL)
    private var uploading = false
    private var proofs = 0
    private lateinit var store: HealthStore
    private lateinit var usage: BandUsage

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun TestScope.start() {
        usage = BandUsage(band, store, backgroundScope, { says }, { uploading }, { proofs++ }, StandardTestDispatcher(testScheduler)) { testScheduler.currentTime }
        usage.start()
        runCurrent()
    }

    private fun TestScope.synced(after: Long = 0) {
        advanceTimeBy(after)
        usage.onSynced()
        advanceTimeBy(5_000)
    }

    /** The band sends what it has, piece by piece. */
    private fun TestScope.sends(pieces: List<ByteArray>) {
        pieces.forEach { band.bulk.tryEmit(it) }
        runCurrent()
    }

    private fun kept(band: String = this.band.address) = store.usage(store.bandNumber(band), 0, Long.MAX_VALUE)
    private fun asked() = band.count("2/80")

    @Test
    fun `after a sync the band is asked, and what it tells is kept as its own`() = runTest {
        store.bandNumber("11:22:33:44:55:66")
        start()
        synced()
        assertEquals(1, asked())
        sends(UsageFiles.of("1,5,$t,7", "1,18,${t + 60},0", size = 20))
        assertEquals(listOf(Line(1, "5", t, 7, ""), Line(1, "18", t + 60, 0, "")), kept())
        assertEquals(emptyList<Line>(), kept("11:22:33:44:55:66"))
        // It sends its files one after the other, without being asked again.
        sends(UsageFiles.of("1,17,${t + 90},0"))
        assertEquals(3, kept().size)
    }

    @Test
    fun `however often the phone syncs, it is asked once an hour`() = runTest {
        start()
        synced()
        synced(after = 10 * 60_000)
        synced(after = 30 * 60_000)
        assertEquals(1, asked())
        synced(after = 20 * 60_000)
        assertEquals(2, asked())
    }

    /** Asked with nothing begun, the band only begins a file: it gives that one the next time (docs/protocol/spec-usage-record.md). */
    @Test
    fun `after it has told, the next sync asks once more, so that a file is ready for whoever looks`() = runTest {
        start()
        synced()
        sends(UsageFiles.of("1,5,$t,7"))
        synced(after = 60_000)
        assertEquals("nothing can have happened since", 1, asked())
        synced(after = 10 * 60_000)
        assertEquals(2, asked())
        synced(after = 30 * 60_000)
        assertEquals("it said nothing: the hour goes on", 2, asked())
        synced(after = 30 * 60_000)
        assertEquals(3, asked())
    }

    @Test
    fun `while a file is coming the band isn't asked for another`() = runTest {
        val file = UsageFiles.of("1,5,$t,7", "1,18,${t + 60},0", size = 40)
        start()
        synced()
        advanceTimeBy(5 * 60_000)
        sends(file.take(1))
        usage.refresh()
        advanceTimeBy(5_000)
        assertEquals(1, asked())
        sends(file.drop(1))
        assertEquals(2, kept().size)
        // One that got stuck isn't waited for.
        sends(file.take(1))
        advanceTimeBy(60_000)
        usage.refresh()
        advanceTimeBy(5_000)
        assertEquals(2, asked())
    }

    @Test
    fun `someone who opens the page has the latest, but not at every look`() = runTest {
        start()
        synced()
        usage.refresh()
        advanceTimeBy(5_000)
        assertEquals(1, asked())
        advanceTimeBy(5 * 60_000)
        usage.refresh()
        advanceTimeBy(5_000)
        assertEquals(2, asked())
    }

    @Test
    fun `a band that says it keeps no such record isn't asked, and one that says nothing is`() = runTest {
        says = BandCapabilities(0xf7effe3fL)
        start()
        synced()
        assertEquals(0, asked())
        says = null
        synced()
        assertEquals(1, asked())
    }

    @Test
    fun `it isn't asked while a file is on its way to it, or out of reach`() = runTest {
        start()
        uploading = true
        synced()
        uploading = false
        band.isReady = false
        synced()
        assertEquals(0, asked())
        band.isReady = true
        synced()
        assertEquals("neither counted as asking", 1, asked())
    }

    @Test
    fun `a file that comes again adds nothing`() = runTest {
        start()
        sends(UsageFiles.of("1,5,$t,7"))
        sends(UsageFiles.of("1,5,$t,7", "1,5,${t + 20},3"))
        assertEquals(2, kept().size)
    }

    @Test
    fun `what comes on a full phone waits for room, because the band has deleted it`() = runTest {
        start()
        synced()
        val (version, changes) = usage.version.value to store.changes.value
        val history = FullHistory(store).apply { fill() }
        sends(UsageFiles.of("1,5,$t,7", "1,18,${t + 60},0"))
        assertEquals("there was room", version, usage.version.value)
        history.makeRoom()
        Unsaved.tryAgain()
        assertEquals(2, kept().size)
        assertEquals("its own page", version + 1, usage.version.value)
        assertTrue("the pages of the days", store.changes.value > changes)
    }

    @Test
    fun `what had arrived when the link fell is kept, because the band has deleted it`() = runTest {
        start()
        synced()
        UsageFiles.of("1,5,$t,7", "1,18,${t + 60},0", size = 40).forEach { band.bulk.tryEmit(it) }
        band.isReady = false
        usage.onDisconnected()
        runCurrent()
        assertEquals(2, kept().size)
    }

    @Test
    fun `a file that the link cut is asked for again at once and comes whole`() = runTest {
        val file = UsageFiles.of("1,5,$t,7", "1,18,${t + 60},0", size = 40)
        start()
        synced()
        sends(file.dropLast(1))
        usage.onDisconnected()
        synced(after = 60_000)
        assertEquals(2, asked())
        sends(file)
        assertEquals(2, kept().size)
        assertTrue("damaged" !in usage.report().joinToString())
    }

    @Test
    fun `a link that falls while nothing comes is no reason to ask sooner`() = runTest {
        start()
        synced()
        sends(UsageFiles.of("1,5,$t,7", size = 40))
        usage.onDisconnected()
        synced(after = 60_000)
        assertEquals(1, asked())
    }

    @Test
    fun `another band is asked for its own, however soon`() = runTest {
        start()
        synced()
        usage.onDisconnected()
        band.address = "11:22:33:44:55:66"
        synced(after = 60_000)
        assertEquals(2, asked())
        sends(UsageFiles.of("1,5,$t,7"))
        assertEquals(1, kept("11:22:33:44:55:66").size)
        assertEquals(0, kept("AA:BB:CC:DD:EE:FF").size)
    }

    @Test
    fun `whoever shows it hears of what is new, and only of that`() = runTest {
        start()
        val before = usage.version.value
        sends(UsageFiles.of("1,5,$t,7"))
        val after = usage.version.value
        assertTrue(after != before)
        sends(UsageFiles.of("1,5,$t,7"))
        assertEquals(after, usage.version.value)
    }

    /** Those times explain the readings that a day or a night doesn't have. The light of the screen is told on one page only, and comes with every file. */
    @Test
    fun `every page hears of a band that was put on, taken off, charged or turned off`() = runTest {
        start()
        val before = store.changes.value
        sends(UsageFiles.of("1,5,$t,7"))
        assertEquals(before, store.changes.value)
        listOf("1,18,${t + 60},0", "3,3,${t + 70},2880,20,2,100,4,170,0", "1,17,${t + 90},0", "3,15,${t + 99},0,1,1,0,0,0,0").forEachIndexed { i, line ->
            sends(UsageFiles.of(line))
            assertEquals(line, before + i + 1, store.changes.value)
        }
    }

    @Test
    fun `a line that nobody can read is kept as it came, and the report shows how it looks`() = runTest {
        start()
        sends(UsageFiles.of("1,5,$t,7", "7;algo novo;42", "3,99,$t,0,1,2,3,4,5,6"))
        assertEquals(listOf(Line(1, "5", t, 7, ""), Line(3, "99", t, 0, "1,2,3,4,5,6")), kept())
        assertEquals("it can be read again by a version that knows more", 3, store.counts()["band_usage"])
        val report = usage.report().joinToString("\n")
        assertTrue(report, "7;aaaa aaaa;99" in report)
        assertTrue(report, "42" !in report)
        // How many of each, by type and code, tells which are worth explaining.
        assertTrue(report, "1/5 ×1" in report && "3/99 ×1" in report)
    }

    @Test
    fun `the report says that apps were opened on the band, and never which`() = runTest {
        start()
        sends(UsageFiles.of("2,com.example.period,$t,7,1", "2,com.example.timer,${t + 9},7,1"))
        val report = usage.report().joinToString("\n")
        assertTrue(report, "2 ×2" in report)
        assertTrue(report, "com.example" !in report)
    }

    @Test
    fun `a file that came damaged is told, and the next one is read`() = runTest {
        start()
        sends(UsageFiles.of("1,5,$t,7").map { it.copyOf().also { piece -> piece[piece.size - 1] = 0 } })
        assertEquals(emptyList<Line>(), kept())
        assertTrue(usage.report().joinToString(), "bad checksum" in usage.report().joinToString())
        sends(UsageFiles.of("1,5,$t,7"))
        assertEquals(1, kept().size)
    }

    @Test
    fun `it works once a file has told something`() = runTest {
        start()
        synced()
        sends(UsageFiles.of())
        sends(UsageFiles.of("sem sentido"))
        assertEquals(0, proofs)
        sends(UsageFiles.of("1,5,$t,7"))
        assertEquals(1, proofs)
    }

    @Test
    fun `a picture of the screen on the same channel is none of its business`() = runTest {
        start()
        sends(UsageFiles.of("1,5,$t,7").map { it.copyOf().also { piece -> piece[1] = 0x85.toByte() } })
        assertEquals(0, store.counts()["band_usage"])
        assertTrue("damaged" !in usage.report().joinToString())
    }
}
