package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.CRC32
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A whole sync against a pretend band: lists, files, acknowledgements, silence and dropped links. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ActivitySyncerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private lateinit var store: HealthStore
    private lateinit var syncer: ActivitySyncer

    /** What the pretend band holds. A file in [mute] is listed but never sent. */
    private var today = listOf<ActivityFile>()
    private var earlier = listOf<ActivityFile>()
    private val mute = mutableSetOf<ActivityFileId>()

    @Before
    fun open() {
        context.getSharedPreferences("activity_sync", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        link.onSend = ::answer
    }

    @After
    fun close() = store.close()

    /** A file of a kind we have no parser for: enough to be stored and acknowledged. */
    private fun file(timestamp: Long): ActivityFile {
        val body = ActivityFileId(timestamp, 0, version = 1, type = 0, subtype = 20, detailType = 0).toBytes() + byteArrayOf(0, 1, 2, 3)
        val crc = CRC32().apply { update(body) }.value
        return ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    private fun answer(sent: ByteArray) {
        when (FakeBandLink.commandOf(sent)) {
            "8/1" -> syncer.onBand(Incoming.ActivityFileIds(today = true, today.map { it.id }))
            "8/2" -> syncer.onBand(Incoming.ActivityFileIds(today = false, earlier.map { it.id }))
            "8/3" -> (today + earlier).firstOrNull { sent.contentEquals(ActivitySync.request(listOf(it.id))) && it.id !in mute }
                ?.let { link.activity.tryEmit(BandEvent.ActivityFileReceived(it)) }
        }
    }

    private fun TestScope.start() {
        syncer = ActivitySyncer(context, link, backgroundScope, store, StandardTestDispatcher(testScheduler))
        syncer.start()
        runCurrent()
    }

    private fun requested(file: ActivityFile) = link.sent.count { it.contentEquals(ActivitySync.request(listOf(file.id))) }

    private fun acked(file: ActivityFile) = link.sent.count { it.contentEquals(ActivitySync.ack(file.id)) }

    /** An all-day sleep file of version 5: in bed at [inBed], two hours asleep from [start]. */
    private fun nightWithBed(start: Long, inBed: Long): ActivityFile {
        val wake = start + 7_200
        val body = ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(ActivityFileId(start, 0, version = 5, type = 0, subtype = 8, detailType = 0).toBytes()); write(0)
            write(0xDF); write(0); write(1)
            le(start, 4); le(wake, 4); write(0)
            le(0, 5); le(wake - inBed, 4); le(inBed, 4); le(wake, 4)
            write(byteArrayOf(-5, -6, -4, -1, 0x11)); le(start, 8); write(byteArrayOf(0, 0x11, 0, 2, 0x10, 0x78))
        }.toByteArray()
        val crc = CRC32().apply { update(body) }.value
        return ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    /** An all-day sleep file with one stretch of 90 minutes (30 light, 60 deep) from each of [starts], in UTC. */
    private fun allDaySleep(timestamp: Long, vararg starts: Long): ActivityFile {
        val body = ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(ActivityFileId(timestamp, 0, version = 4, type = 0, subtype = 8, detailType = 0).toBytes()); write(0)
            write(0b1111_0000); write(1)
            le(starts.first(), 4); le(starts.last() + 5_400, 4); write(80)
            le(60, 2); le(3, 2); le(starts.first(), 4); write(byteArrayOf(60, 58, 0))
            for (start in starts) {
                write(byteArrayOf(-5, -6, -4, -1, 0x11)); le(start, 8); write(byteArrayOf(0, 0x11, 0, 4, 0x10, 0x1E, 0x20, 0x3C))
            }
        }.toByteArray()
        val crc = CRC32().apply { update(body) }.value
        return ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    @Test
    fun `the fields schema 11 added are looked for in the stored files once, and the screens hear of it`() = runTest {
        val night = 1_795_212_600L
        val file = nightWithBed(night, inBed = night - 600)
        store.putRaw(file)
        // Read long ago, by a version that didn't look for the time in bed.
        store.markParsed(file.id, ok = true, note = null)
        store.putSleep(HealthStore.Sleep(night, night + 7_200, 0, 0, 120, 0, 0, null, null, null, nap = false, source = 8), emptyList(), file.id.key())
        start()
        assertNull(store.sleeps(0, Long.MAX_VALUE).single().inBed)
        val before = store.changes.value
        syncer.fillSummaryFieldsOnce()
        runCurrent()
        assertEquals(night - 600, store.sleeps(0, Long.MAX_VALUE).single().inBed)
        assertEquals(before + 1, store.changes.value)

        store.writableDatabase.execSQL("UPDATE sleep SET in_bed = NULL")
        syncer.fillSummaryFieldsOnce()
        runCurrent()
        assertNull("once is enough", store.sleeps(0, Long.MAX_VALUE).single().inBed)
    }

    @Test
    fun `past nights are measured again once, and the screens hear of it`() = runTest {
        val night = 1_795_212_600L
        val file = nightFile(night, moves = listOf(3_600, 9_000))
        store.putRaw(file)
        // Read long ago, by a version that kept only an average of every reading.
        store.markParsed(file.id, ok = true, note = null)
        store.putOldBreathing(night, night + 14_400, 15.3, file.id.key())
        start()
        val before = store.changes.value
        syncer.fillMotionOnce()
        runCurrent()
        assertEquals(listOf(14.0), store.breathing(0, Long.MAX_VALUE).map { it.average })
        assertEquals(before + 1, store.changes.value)

        store.writableDatabase.execSQL("DELETE FROM sleep_motion")
        syncer.fillMotionOnce()
        runCurrent()
        assertEquals("once is enough", listOf(15.3), store.breathing(0, Long.MAX_VALUE).map { it.average })
        assertEquals(before + 1, store.changes.value)
    }

    @Test
    fun `occurrences that an earlier version kept unread are read once, and the screens hear of it`() = runTest {
        val day = LocalDate.of(2026, 12, 10)
        val at = day.atTime(14, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        val file = BandFiles.occurrences(day, listOf(BandOccurrence(1, at, at + 600, 100, listOf(104, 118))))
        store.putRaw(file)
        store.markParsed(file.id, ok = false, note = "no parser")
        start()
        val before = store.changes.value
        syncer.readAlertsOnce()
        runCurrent()
        assertEquals(listOf(118), store.alerts(at, at + 1).map { it.highest })
        assertEquals(before + 1, store.changes.value)

        store.writableDatabase.execSQL("DELETE FROM band_alerts")
        syncer.readAlertsOnce()
        runCurrent()
        assertEquals("once is enough", 0, store.alerts(at, at + 1).size)
        assertEquals(before + 1, store.changes.value)
    }

    @Test
    fun `with no occurrence stored the screens are left alone`() = runTest {
        start()
        val before = store.changes.value
        syncer.readAlertsOnce()
        runCurrent()
        assertEquals(before, store.changes.value)
    }

    @Test
    fun `with no past night to measure the screens are left alone`() = runTest {
        start()
        val before = store.changes.value
        syncer.fillMotionOnce()
        runCurrent()
        assertEquals(before, store.changes.value)
    }

    @Test
    fun `a night an earlier version threw out for a nap comes back from its file`() = runTest {
        val night = 1_795_212_600L
        store.putRaw(allDaySleep(night, night, night + 5_340))
        // What the old rule left: only the second stretch, which begins a minute before the first ends.
        store.putSleep(HealthStore.Sleep(night + 5_340, night + 10_740, 0, 60, 30, 0, 0, null, null, null, nap = false), emptyList(), "old")
        start()
        syncer.recoverNightsOnce()
        runCurrent()
        assertEquals(listOf(night + 5_340, night), store.sleeps(0, Long.MAX_VALUE).map { it.start })
        assertTrue(store.stages(store.sleeps(0, Long.MAX_VALUE).last()).isNotEmpty())
        val again = syncer.recoverNightsOnce()
        runCurrent()
        assertTrue(again.isCompleted)
    }

    @Test
    fun `the first start of an app with no files tells of nothing new`() = runTest {
        start()
        val before = store.changes.value
        val once = listOf(syncer.backfillOnce(), syncer.hrvBackfillOnce(), syncer.recoverNightsOnce())
        runCurrent()
        assertTrue(once.all { it.isCompleted })
        assertEquals("every screen is read again, and a copy goes to Drive", before, store.changes.value)
    }

    @Test
    fun `files saved before an interruption are read at the next start, though one of them is damaged`() = runTest {
        val night = 1_795_212_600L
        store.writableDatabase.execSQL("INSERT INTO raw_files (key, ts, type, subtype, detail, bytes, parsed) VALUES ('damaged', 1, 0, 8, 0, X'00', 0)")
        store.putRaw(allDaySleep(night, night))
        val before = store.changes.value
        start()
        assertEquals(listOf(night), store.sleeps(0, Long.MAX_VALUE).map { it.start })
        assertEquals("the screens hear of it", before + 1, store.changes.value)
        assertTrue("and the band is still asked", syncer.sync(background = false))
    }

    @Test
    fun `every listed file is stored before the band may drop it`() = runTest {
        today = listOf(file(3_000))
        earlier = listOf(file(2_000), file(1_000))
        start()
        val storedAtAck = mutableListOf<Boolean>()
        link.onSend = { sent ->
            (today + earlier).firstOrNull { sent.contentEquals(ActivitySync.ack(it.id)) }?.let { storedAtAck += store.receivedAt(it.id) != null }
            answer(sent)
        }
        assertTrue(syncer.sync(background = false))
        runCurrent()
        assertEquals(listOf("8/1", "8/2") + List(3) { listOf("8/3", "8/5") }.flatten(), link.commands)
        assertEquals(listOf(true, true, true), storedAtAck)
        val status = syncer.status.value
        assertFalse(status.running)
        assertFalse(status.interrupted)
        assertEquals(3, status.savedFiles)
        assertNotNull(status.lastSyncMillis)
    }

    @Test
    fun `a file that never comes leaves the sync incomplete but not the others`() = runTest {
        earlier = listOf(file(1_000), file(2_000))
        mute += earlier[0].id
        start()
        syncer.sync(background = false)
        advanceTimeBy(10_001)
        assertEquals(0, acked(earlier[0]))
        assertEquals(1, acked(earlier[1]))
        val status = syncer.status.value
        assertFalse(status.running)
        assertTrue(status.interrupted)
        assertNull("not a successful sync", status.lastSyncMillis)
        assertEquals("Incomplete: 1 of 2 files", status.lastResult)
    }

    @Test
    fun `a file the band lists but never sends stops holding back the sync time`() = runTest {
        earlier = listOf(file(1_000), file(2_000))
        mute += earlier[0].id
        start()
        repeat(2) { syncer.sync(background = false); advanceTimeBy(10_001) }
        assertNull("it may still come", syncer.status.value.lastSyncMillis)
        syncer.sync(background = false)
        advanceTimeBy(10_001)
        assertNotNull(syncer.status.value.lastSyncMillis)
        assertFalse(syncer.status.value.interrupted)
        assertEquals("still asked for", 3, requested(earlier[0]))
        // Another one missing counts from the start.
        earlier = earlier + file(3_000)
        mute += earlier[2].id
        syncer.sync(background = false)
        advanceTimeBy(20_002)
        assertTrue(syncer.status.value.interrupted)
    }

    @Test
    fun `a sync cut by the end of the process reads as incomplete`() = runTest {
        earlier = listOf(file(1_000))
        mute += earlier[0].id
        start()
        syncer.sync(background = false)
        runCurrent()
        assertTrue(ActivitySyncer(context, link, backgroundScope, store).status.value.interrupted)
    }

    @Test
    fun `after a dropped link only the missing files are asked for`() = runTest {
        earlier = listOf(file(1_000), file(2_000))
        mute += earlier[1].id
        start()
        syncer.sync(background = false)
        runCurrent()
        assertTrue("waiting for the second file", syncer.status.value.running)

        syncer.onDisconnected()
        runCurrent()
        assertTrue(syncer.status.value.interrupted)
        assertFalse(syncer.status.value.running)

        mute.clear()
        assertTrue(syncer.sync(background = false))
        runCurrent()
        assertEquals("already stored", 1, requested(earlier[0]))
        assertEquals(2, requested(earlier[1]))
        assertFalse(syncer.status.value.interrupted)
    }

    @Test
    fun `a file nobody asked for is kept and the wait goes on`() = runTest {
        val asked = file(1_000)
        val extra = file(5_000)
        earlier = listOf(asked)
        start()
        link.onSend = { sent ->
            if (sent.contentEquals(ActivitySync.request(listOf(asked.id)))) link.activity.tryEmit(BandEvent.ActivityFileReceived(extra))
            answer(sent)
        }
        syncer.sync(background = false)
        runCurrent()
        assertNotNull(store.receivedAt(extra.id))
        assertNotNull(store.receivedAt(asked.id))
        assertEquals(1, acked(extra))
        assertEquals("1 of 1 files", syncer.status.value.lastResult)
        assertFalse(syncer.status.value.interrupted)
    }

    @Test
    fun `a band that doesn't list its files ends as incomplete`() = runTest {
        start()
        link.onSend = {}
        syncer.sync(background = false)
        advanceTimeBy(40_002)
        assertEquals(listOf("8/1", "8/2"), link.commands)
        assertTrue(syncer.status.value.interrupted)
        assertFalse(syncer.status.value.running)
    }

    @Test
    fun `a sync starts only when connected, alone and not too soon`() = runTest {
        start()
        link.isReady = false
        assertFalse(syncer.sync(background = false))
        link.isReady = true
        assertTrue(syncer.sync(background = false))
        assertFalse("one is running", syncer.sync(background = false))
        runCurrent()
        assertFalse("too soon", syncer.sync(background = true, minGapMillis = 60_000))
        assertTrue(syncer.sync(background = false))
    }

    @Test
    fun `a workout that ends during a sync is fetched right after it`() = runTest {
        earlier = listOf(file(1_000))
        start()
        val workout = file(9_000)
        link.onSend = { sent ->
            // The lists were read before the workout ended, so this pass can't know its file.
            if (sent.contentEquals(ActivitySync.request(listOf(earlier[0].id))) && today.isEmpty()) {
                today = listOf(workout)
                assertFalse("one is running", syncer.sync(background = true))
            }
            answer(sent)
        }
        syncer.sync(background = false)
        runCurrent()
        assertNotNull("the workout waits for the next automatic sync", store.receivedAt(workout.id))
        assertEquals("one more pass, not a loop", 2, link.count("8/1"))
    }

    @Test
    fun `a night that grew since a cut sync is fetched again`() = runTest {
        val night = 1_795_212_600L
        // The band lists the night under the earlier files, with the same ID all along.
        earlier = listOf(allDaySleep(night, night), file(night + 90_000))
        mute += earlier[1].id
        start()
        syncer.sync(background = false)
        runCurrent()
        syncer.onDisconnected()
        runCurrent()
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)

        mute.clear()
        earlier = listOf(allDaySleep(night, night, night + 7_200), earlier[1])
        syncer.sync(background = false)
        runCurrent()
        assertEquals("the second stretch of the night", 2, store.sleeps(0, Long.MAX_VALUE).size)
    }

    private fun TestScope.announcements(): List<Long> {
        val said = mutableListOf<Long>()
        backgroundScope.launch { syncer.completedWithData.collect { said += it } }
        runCurrent()
        return said
    }

    @Test
    fun `one file that never comes doesn't keep the rest from being used`() = runTest {
        earlier = listOf(file(1_000), file(2_000))
        mute += earlier[0].id
        start()
        val said = announcements()
        syncer.sync(background = false)
        advanceTimeBy(10_001)
        assertEquals(1, said.size)
        // The same file missing again brings nothing new.
        syncer.sync(background = false)
        advanceTimeBy(10_001)
        assertEquals(1, said.size)
    }

    @Test
    fun `what a cut sync stored is announced by the next one`() = runTest {
        earlier = listOf(file(1_000), file(2_000))
        mute += earlier[1].id
        start()
        val said = announcements()
        syncer.sync(background = false)
        runCurrent()
        link.isReady = false
        syncer.onDisconnected()
        runCurrent()
        assertEquals("half a night is not announced", 0, said.size)

        // The band gave up on the second file: the next sync stores nothing itself.
        earlier = listOf(earlier[0])
        link.isReady = true
        syncer.sync(background = false)
        runCurrent()
        assertEquals(1, said.size)
    }
}
