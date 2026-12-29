package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.CRC32
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
    private fun file(timestamp: Long, subtype: Int = 20): ActivityFile {
        val body = ActivityFileId(timestamp, 0, version = 1, type = 0, subtype = subtype, detailType = 0).toBytes() + byteArrayOf(0, 1, 2, 3)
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
        val file = nightFile(night, moves = listOf(3_600, 9_000)) { 14.0 }
        store.putRaw(file)
        // Read long ago, by a version that measured neither.
        store.markParsed(file.id, ok = true, note = null)
        start()
        for ((table, fill) in listOf("sleep_motion" to syncer::fillMotionOnce, "breathing" to syncer::fillBreathingOnce)) {
            fun nights() = store.counts(table).values.single()
            val before = store.changes.value
            assertEquals(table, 0, nights())
            fill()
            runCurrent()
            assertEquals(table, 1, nights())
            assertEquals(table, before + 1, store.changes.value)

            store.writableDatabase.execSQL("DELETE FROM $table")
            fill()
            runCurrent()
            assertEquals("$table: once is enough", 0, nights())
            assertEquals(table, before + 1, store.changes.value)
        }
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
        syncer.fillBreathingOnce()
        runCurrent()
        assertEquals(before, store.changes.value)
    }

    /** One night of which the app tells the variability, and then only what an earlier account made of it. Gives back what was told. */
    private fun toldBefore(): List<HealthStore.Hrv> {
        val file = nightFile(1_795_212_600L) { 14.0 }
        store.putRaw(file)
        HealthIngest(store).ingest(file)
        val right = store.hrv(0, Long.MAX_VALUE)
        assertEquals(1, right.size)
        store.writableDatabase.execSQL("UPDATE hrv SET rmssd = 36, account = NULL")
        return right
    }

    @Test
    fun `the variability that an earlier account told is worked out again at the start, and the screens hear of it`() = runTest {
        val right = toldBefore()
        val before = store.changes.value
        start()
        assertEquals(right, store.hrv(0, Long.MAX_VALUE))
        assertEquals(before + 1, store.changes.value)
    }

    @Test
    fun `it is worked out again as well when a history mended later brings it`() = runTest {
        start()
        val right = toldBefore()
        store.damaged.whileMending { runCurrent() }
        assertEquals(right, store.hrv(0, Long.MAX_VALUE))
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
        val once = listOf(syncer.backfillOnce(), syncer.correctSleepReadingsOnce(), syncer.recoverNightsOnce())
        runCurrent()
        assertTrue(once.all { it.isCompleted })
        assertEquals("every screen is read again, and a copy goes to Drive", before, store.changes.value)
    }

    /** No more than [pages] of the database's pages can be added from here on, as on a phone that is full; null for as many as it wants. */
    private fun room(pages: Int?) = store.tx { db ->
        val now = db.rawQuery("PRAGMA page_count", null).use { it.moveToFirst(); it.getLong(0) }
        db.rawQuery("PRAGMA max_page_count = ${pages?.let { now + it } ?: 1_000_000_000}", null).use { it.moveToFirst() }
    }

    @Test
    fun `what the phone had no room for is read at the next sync, though the band doesn't have it any more`() = runTest {
        val run = BandWorkout(sport = 1, 1_795_212_600L, 1_795_213_800L, List(1_200) { 120 + it % 30 }, kcal = 150)
        earlier = BandFiles.workout(run)
        start()
        // There was room for both files, which the band is told, and none for the thousand readings in the second one.
        link.onSend = { sent ->
            if (link.count("8/5") == earlier.size) room(0)
            answer(sent)
        }
        syncer.sync(background = true)
        advanceTimeBy(60_000)
        assertEquals("the band wasn't told", earlier.size, link.count("8/5"))
        assertEquals("it was read, so the phone wasn't full", 0, store.samples(run.start).size)
        assertTrue("the user is told that all came", syncer.status.value.interrupted)
        room(null)
        link.onSend = ::answer
        earlier = emptyList()
        syncer.sync(background = true)
        advanceTimeBy(60_000)
        assertEquals(1_200, store.samples(run.start).size)
        assertFalse(syncer.status.value.interrupted)
    }

    /** Twenty minutes on a rock outdoors, for which the phone lends its location. */
    private val climb = BandWorkout(sport = 1001, 1_795_212_600L, 1_795_213_800L, List(1_200) { 120 + it % 30 }, kcal = 150)

    /** The way of a workout that the band recorded, as the phone wrote it down while it was full. */
    private fun wayThatWaits(run: BandWorkout) {
        val history = FullHistory(store).apply { fill() }
        store.whenRoom { putRoute(0, List(3) { HealthStore.Point(run.start + it, -23.5, -46.6, null, 4.0) }, source = 1) }
        assertEquals("there was room", 0, store.route(0).size)
        history.makeRoom()
    }

    @Test
    fun `a workout gets the way that waited for room, though its file is here first`() = runTest {
        earlier = BandFiles.workout(climb)
        start()
        wayThatWaits(climb)
        syncer.sync(background = true)
        advanceTimeBy(60_000)
        assertEquals(3, store.route(climb.start).size)
    }

    @Test
    fun `a workout gets the way that waited for room, though its file was already here`() = runTest {
        BandFiles.workout(climb).forEach(store::putRaw)
        wayThatWaits(climb)
        start()
        advanceTimeBy(1_000)
        assertEquals(3, store.route(climb.start).size)
    }

    @Test
    fun `a file that an earlier version gave up for want of room is read after all`() = runTest {
        val given = BandFiles.sleep(listOf(BandSleep(1_795_212_600L, listOf(1 to 20, 2 to 30))))
        store.putRaw(given)
        store.markParsed(given.id, ok = false, note = "SQLiteFullException: database or disk is full (code 13 SQLITE_FULL)")
        val unknown = file(1_795_300_000L)
        store.putRaw(unknown)
        store.markParsed(unknown.id, ok = false, note = "no parser")
        start()
        runCurrent()
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        assertEquals("the one that can't be read isn't tried at every sync", 0, store.pendingRawFiles().count())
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
        val called = mutableListOf<Long>()
        backgroundScope.launch { syncer.completedWithData.collect { called += it } }
        runCurrent()
        assertTrue("and the band is still asked", syncer.sync(background = false))
        runCurrent()
        assertEquals("who waits for new data, Health Connect among them, is called to it by a sync that brings nothing itself", 1, called.size)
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

    /** A Band 10 has sent today's details once more as they were acknowledged. If that were its answer to each one, the two would never stop. */
    @Test
    fun `a file that comes again as soon as it is acknowledged isn't acknowledged for ever`() = runTest {
        val details = BandFiles.details(mapOf(1_795_212_600L to BandMinute(steps = 12)))
        val summary = file(5_000)
        val news = BandFiles.details(mapOf(1_795_212_600L to BandMinute(steps = 12), 1_795_212_660L to BandMinute(steps = 7)))
        today = listOf(details)
        start()
        var most = 100
        var again = details
        link.onSend = { sent ->
            if (FakeBandLink.commandOf(sent) == "8/5" && most-- > 0) {
                link.activity.tryEmit(BandEvent.ActivityFileReceived(if (sent.contentEquals(ActivitySync.ack(summary.id))) again else summary))
            }
            answer(sent)
        }
        assertTrue(syncer.sync(background = false))
        runCurrent()
        assertEquals("one that was asked for, and one that came with it", listOf(1, 1), listOf(acked(details), acked(summary)))

        // With something new in it the band has to hear that it is here.
        again = news
        link.activity.tryEmit(BandEvent.ActivityFileReceived(news))
        runCurrent()
        assertEquals(2, acked(news))
        assertEquals(2, store.counts("minutes").values.single())

        // Listed again, it is asked for, and the band is waiting for the answer.
        most = 0
        assertTrue(syncer.sync(background = false))
        runCurrent()
        assertEquals(3, acked(details))
        link.activity.tryEmit(BandEvent.ActivityFileReceived(summary))
        runCurrent()
        assertEquals("the band sends it anew, after another pass", 2, acked(summary))
    }

    /** A Band 10 does it with a night, once its wearer is up. */
    @Test
    fun `a file that the band hands over by itself is taken in at once`() = runTest {
        val night = allDaySleep(1_795_212_600L, 1_795_212_600L)
        store.bandNumber("another one")
        start()
        val said = announcements()
        val before = store.changes.value
        link.activity.tryEmit(BandEvent.ActivityFileReceived(night))
        runCurrent()
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        assertNotNull("kept as of another band", store.receivedAt(night.id, store.bandNumber(link.address)))
        assertEquals("all it is told is that the app has it", listOf("8/5"), link.commands)
        assertEquals(1, acked(night))
        assertEquals("the pages don't hear of it", before + 1, store.changes.value)
        assertEquals("nor does what goes by the night", 1, said.size)

        // Some wait until a pass had nothing more of that night, and look again only when they hear of one.
        syncer.sync(background = true)
        runCurrent()
        assertEquals("the pass after it isn't told of", 2, said.size)
        syncer.sync(background = true)
        runCurrent()
        assertEquals("nothing came since", 2, said.size)
    }

    @Test
    fun `a file handed over while the app waits for a list is kept, and the pass goes on`() = runTest {
        val night = allDaySleep(1_795_212_600L, 1_795_212_600L)
        earlier = listOf(file(1_000))
        start()
        val said = announcements()
        link.onSend = { sent ->
            val slow = FakeBandLink.commandOf(sent) == "8/2"
            if (slow) link.activity.tryEmit(BandEvent.ActivityFileReceived(night))
            backgroundScope.launch {
                if (slow) delay(500)
                answer(sent)
            }
        }
        syncer.sync(background = true)
        advanceTimeBy(1_000)
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        assertEquals(1, acked(night))
        assertNotNull(store.receivedAt(earlier.single().id))
        assertEquals("1 of 1 files", syncer.status.value.lastResult)
        assertEquals("told of once, with the pass", 1, said.size)
    }

    /** Once the band has heard that the file is here it has it no more, and says nothing to who asks for it. */
    @Test
    fun `a file that comes by itself after it was listed isn't asked for in vain`() = runTest {
        val night = allDaySleep(1_795_212_600L, 1_795_212_600L)
        earlier = listOf(night, file(1_000))
        mute += night.id
        start()
        link.onSend = { sent ->
            val slow = FakeBandLink.commandOf(sent) == "8/2"
            if (slow) link.activity.tryEmit(BandEvent.ActivityFileReceived(night))
            backgroundScope.launch {
                if (slow) delay(500)
                answer(sent)
            }
        }
        syncer.sync(background = true)
        advanceTimeBy(30_000)
        assertNotNull(store.receivedAt(night.id))
        assertEquals("2 of 2 files", syncer.status.value.lastResult)
        assertFalse(syncer.status.value.interrupted)
        assertEquals(0, requested(night))
    }

    /** The link went to another band while the first of two files was being kept. */
    @Test
    fun `a file is of the band that sent it, and no other is told that it is here`() = runTest {
        val sender = link.address
        val files = listOf(file(1_000), file(5_000))
        start()
        link.onSend = { link.address = "another one" }
        files.forEach { link.activity.tryEmit(BandEvent.ActivityFileReceived(it)) }
        runCurrent()
        assertEquals(listOf(1, 0), files.map(::acked))
        for (file in files) assertNotNull("${file.id}", store.receivedAt(file.id, store.bandNumber(sender)))
    }

    /** Nothing in it is of use, and nobody knows what the band makes of the answer (docs/protocol/spec-activity-sync.md §4.7). */
    @Test
    fun `the profile is neither kept nor acknowledged, although the band hands it over`() = runTest {
        val profile = file(1_000, subtype = 5)
        start()
        link.activity.tryEmit(BandEvent.ActivityFileReceived(profile))
        runCurrent()
        assertNull(store.receivedAt(profile.id))
        assertEquals(emptyList<String>(), link.commands)
    }

    @Test
    fun `a band that doesn't list its files ends as incomplete`() = runTest {
        start()
        link.onSend = {}
        syncer.sync(background = false)
        advanceTimeBy(40_002)
        assertEquals("each asked for twice", listOf("8/1", "8/1", "8/2", "8/2"), link.commands)
        assertTrue(syncer.status.value.interrupted)
        assertFalse(syncer.status.value.running)
    }

    /** Someone who is looking has the band asked as soon as it logs in, when it has much else to say. */
    @Test
    fun `a list that doesn't come is asked for once more`() = runTest {
        today = listOf(file(3_000))
        earlier = listOf(file(1_000))
        start()
        val missed = mutableSetOf("8/1", "8/2")
        link.onSend = { if (!missed.remove(FakeBandLink.commandOf(it))) answer(it) }
        syncer.sync(background = false)
        advanceTimeBy(10_001)
        assertEquals("2 of 2 files", syncer.status.value.lastResult)
        assertEquals(listOf("8/1", "8/1", "8/2", "8/2", "8/3", "8/5", "8/3", "8/5"), link.commands)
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

    /** The band can be back in the same second. */
    @Test
    fun `a sync that was cut short isn't one that has just been`() = runTest {
        earlier = listOf(file(1_000))
        mute += earlier[0].id
        start()
        assertTrue(syncer.sync(background = false, minGapMillis = 60_000))
        runCurrent()
        syncer.onDisconnected()
        syncer.awaitInterruptedSync()
        mute.clear()
        assertTrue("the band is back, and its files wait", syncer.sync(background = false, minGapMillis = 60_000))
        runCurrent()
        assertEquals("1 of 1 files", syncer.status.value.lastResult)
        assertFalse("too soon", syncer.sync(background = false, minGapMillis = 60_000))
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

    /** Seven hours of sleep that ended [ago] minutes ago and came from [band] as soon as they did, with the minutes of the hours after. */
    private fun cameOnWakingUp(ago: Long = 180, band: Int = 1): ActivityFile {
        val woke = (System.currentTimeMillis() / 60_000 - ago) * 60
        val sent = BandFiles.sleep(listOf(BandSleep(woke - 7 * 3_600, listOf(2 to 420))))
        val file = ActivityFile(sent.id, sent.raw, band)
        store.putRaw(file)
        store.writableDatabase.execSQL("UPDATE raw_files SET received_at = ?", arrayOf<Any>(woke * 1_000))
        HealthIngest(store).ingest(file)
        store.putMinutes(0, (woke until woke + 4 * 3_600 step 60).map { MinuteSample(it, heartRate = 70) })
        return file
    }

    /** Where it is two in the afternoon now, whenever this runs: there the last twelve hours are all of one day. */
    private val afternoon: ZoneId = ZoneOffset.ofHours(14 - Instant.now().atZone(ZoneOffset.UTC).hour)

    private fun isOver(): Boolean = store.nightIsOver(store.sleeps(0, Long.MAX_VALUE).byDay(afternoon).single().date, afternoon)

    @Test
    fun `a night that came on waking up is over once the band was asked again and had nothing newer of it`() = runTest {
        cameOnWakingUp()
        // An older night that the band lists and never sends says nothing of this one, nor does a file of something else.
        earlier = listOf(allDaySleep(1_795_212_600L, 1_795_212_600L), file(System.currentTimeMillis() / 1_000 - 3_600), file(1_000))
        mute += earlier.take(2).map { it.id }
        start()
        assertFalse("since then nobody has asked", isOver())
        syncer.sync(background = true)
        advanceTimeBy(20_002)
        assertTrue(isOver())
    }

    @Test
    fun `a night may still have grown when the band was asked too soon, or not all it has of its nights came`() = runTest {
        start()
        fun pass() {
            syncer.sync(background = true)
            advanceTimeBy(40_002)
        }
        for (ago in listOf(26 * 60L, 180L)) {
            store.writableDatabase.execSQL("DELETE FROM sleep")
            val night = cameOnWakingUp(ago)
            earlier = listOf(night)
            mute += night.id
            pass()
            assertFalse("the one of $ago minutes ago was listed again, and never came", isOver())
        }
        earlier = emptyList()
        link.onSend = { if (FakeBandLink.commandOf(it) == "8/1") answer(it) }
        pass()
        assertFalse("without the list of the days before, where the nights are", isOver())
        link.onSend = ::answer
        link.address = "11:22:33:44:55:66"
        pass()
        assertFalse("that was the other band", isOver())
        link.address = "AA:BB:CC:DD:EE:FF"
        store.writableDatabase.execSQL("DELETE FROM sleep")
        cameOnWakingUp(ago = 30)
        pass()
        assertFalse("asked half an hour after it ended", isOver())
    }

    /** The link can drop between one file and the next, and the minutes of the whole day come before the second stretch of the night. */
    @Test
    fun `a night in two stretches is not over while the second one has not come`() = runTest {
        val now = System.currentTimeMillis() / 60_000 * 60
        fun stretch(hoursAgo: Long, minutes: Int) = BandFiles.sleep(listOf(BandSleep(now - hoursAgo * 3_600, listOf(2 to minutes))))
        val first = stretch(hoursAgo = 11, minutes = 240)
        val second = stretch(hoursAgo = 6, minutes = 210)
        store.putMinutes(0, (now - 6 * 3_600 until now step 60).map { MinuteSample(it, heartRate = 60) })
        start()
        fun pass() {
            syncer.sync(background = true)
            advanceTimeBy(20_001)
        }
        pass()
        lastAsked(hoursAgo = 12)
        earlier = listOf(first, second)
        mute += second.id
        pass()
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        assertFalse(isOver())
        mute.clear()
        pass()
        assertEquals(2, store.sleeps(0, Long.MAX_VALUE).size)
        assertTrue(isOver())
    }

    @Test
    fun `a night that is listed and never sent is given up on, as any other file is`() = runTest {
        val night = cameOnWakingUp()
        earlier = listOf(night)
        mute += night.id
        start()
        fun pass() {
            syncer.sync(background = true)
            advanceTimeBy(10_001)
        }
        repeat(2) { pass() }
        assertFalse("it may still come", isOver())
        pass()
        assertTrue(isOver())
    }

    /** As if the last pass that brought all it had to had been [hoursAgo] hours ago: the wall clock doesn't move here. */
    private fun lastAsked(hoursAgo: Long) = context.getSharedPreferences("activity_sync", Context.MODE_PRIVATE).edit()
        .putLong("nights_taken_1", System.currentTimeMillis() / 1_000 - hoursAgo * 3_600).commit()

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

    /** How many times it was said that something of the history was lost. */
    private var lost = 0

    /** How many minutes there are, and their steps. */
    private fun minutes() = store.readableDatabase.rawQuery("SELECT count(*), sum(steps) FROM minutes", null).use { it.moveToFirst(); it.getInt(0) to it.getInt(1) }

    /** Three days of the band are here, and then a page of their minutes is damaged. Gives back what there was before. */
    private suspend fun TestScope.damaged(): Pair<Int, Int> {
        val first = 1_795_212_600L
        earlier = List(3) { day ->
            BandFiles.details(List(1_000) { first + (day * 1_440L + it) * 60 }.associateWith { BandMinute(steps = (it / 60 % 11).toInt(), heartRate = 62, light = 40) })
        }
        start()
        syncer.onLost = { lost++ }
        assertTrue(syncer.sync(background = false))
        runCurrent()
        // The band keeps nothing of what the phone has: a next sync brings none of it.
        earlier = emptyList()
        val whole = minutes()
        LaidOut(store).run { damage(rows("minutes").keys.elementAt(5)) }
        assertTrue(runCatching { minutes() }.isFailure)
        val told = store.changes.value
        assertTrue("nothing was on that page", minutes().first < whole.first)
        assertTrue("an open page goes on with what is no longer here", store.changes.value > told)
        return whole
    }

    @Test
    fun `what was on a damaged page of the history is read again at once from the band's files`() = runTest {
        val whole = damaged()
        val told = store.changes.value
        var meanwhile: DamagedHistory.State? = null
        syncer.onLight = { meanwhile = store.damaged.state.value }
        assertEquals(0, lost)
        runCurrent()
        assertEquals("whoever else brings nights here has to know", 1, lost)
        assertEquals("for the user it is all one", DamagedHistory.State.MENDING, meanwhile)
        assertEquals(whole, minutes())
        assertTrue("the screens go on without it", store.changes.value > told)
        assertEquals(DamagedHistory.State.SOME_LOST, store.damaged.state.value)
        assertEquals("once is enough", false, store.damaged.reread)
    }

    @Test
    fun `where that isn't possible yet, the next sync tries again`() = runTest { triedAgain("INSERT ON minutes") }

    @Test
    fun `where it can't even begin, the next sync tries again too`() = runTest { triedAgain("UPDATE ON raw_files") }

    private suspend fun TestScope.triedAgain(impossible: String) {
        val whole = damaged()
        store.writableDatabase.execSQL("CREATE TRIGGER no_room BEFORE $impossible BEGIN SELECT RAISE(ABORT, 'no room'); END")
        runCurrent()
        assertTrue("it was possible", minutes().first < whole.first)
        assertEquals("there is no room for the others' either", 0, lost)
        store.writableDatabase.execSQL("DROP TRIGGER no_room")
        assertTrue(syncer.sync(background = false))
        runCurrent()
        assertEquals(whole, minutes())
        assertEquals(1, lost)
        assertEquals("once is enough", false, store.damaged.reread)
    }
}
