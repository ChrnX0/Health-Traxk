package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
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

/** Bringing the night recordings from a pretend band: what is asked, what is stored and when it is confirmed. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordingSyncerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(context.filesDir, "recordings")
    private val link = FakeBandLink()
    private lateinit var syncer: RecordingSyncer

    /** 23:40 of 23 December 2026, 3 hours west of UTC. */
    private val night = 1_798_080_000L
    private val woke = night + 8 * 3_600

    /** The phone's clock, Unix seconds. */
    private var now = woke + 120

    /** What the pretend band holds, listed ten at a time. A file in [mute] is listed but never sent. */
    private var today = listOf<StudyFile>()
    private var earlier = listOf<StudyFile>()
    private val mute = mutableSetOf<StudyFileId>()

    /** Runs before the band hears of a stored file. */
    private var onAck: (StudyFile) -> Unit = {}

    @Before
    fun open() {
        folder.deleteRecursively()
        context.getSharedPreferences("night_recordings", Context.MODE_PRIVATE).edit().clear().commit()
        link.onSend = ::answer
    }

    private fun answer(sent: ByteArray) {
        when (FakeBandLink.commandOf(sent)) {
            "8/71" -> list(isToday = true, today)
            "8/72" -> list(isToday = false, earlier)
            "8/73" -> (today + earlier).firstOrNull { sent.contentEquals(StudySync.request(it.id)) && it.id !in mute }?.let {
                link.studies.tryEmit(BandEvent.StudyChunk(1, 2))
                link.studies.tryEmit(BandEvent.StudyFileReceived(StudyFile(it.id, it.raw)))
            }
            "8/75" -> (today + earlier).filter { sent.contentEquals(StudySync.ack(it.id)) }.forEach { file ->
                onAck(file)
                if (RecordingHeadOf(file).finished) {
                    today = today - file
                    earlier = earlier - file
                }
            }
        }
    }

    private class RecordingHeadOf(file: StudyFile) {
        /** The band keeps the report of a night that isn't closed. */
        val finished = file.raw[StudyFileId.SIZE + 1].toInt() == 1
    }

    private fun list(isToday: Boolean, files: List<StudyFile>) =
        files.map { it.id }.chunked(10).ifEmpty { listOf(emptyList()) }.forEach { syncer.onBand(Incoming.StudyFileIds(isToday, it)) }

    private fun TestScope.start(band: Int = 1) {
        syncer = RecordingSyncer(context, link, backgroundScope, bandNumber = { band }, isSleepDeleted = { false }) { now }
        syncer.start()
        runCurrent()
        syncer.onSwitch(true)
    }

    private suspend fun sync() = syncer.run(link.address)

    private fun requested(file: StudyFile) = link.sent.count { it.contentEquals(StudySync.request(file.id)) }

    private fun confirmed(file: StudyFile) = link.sent.count { it.contentEquals(StudySync.ack(file.id)) }

    private fun stored() = RecordingStore.list(context).map { it.id.timestamp }

    @Test
    fun `nothing is asked of a band that was never told to record`() = runTest {
        earlier = listOf(recording(night))
        syncer = RecordingSyncer(context, link, backgroundScope, bandNumber = { 1 }, isSleepDeleted = { false }) { now }
        syncer.start()
        runCurrent()
        sync()
        syncer.onSwitch(false)
        sync()
        assertEquals(emptyList<String>(), link.commands)
    }

    @Test
    fun `a closed recording is on the disk before the band hears that it can delete its own`() = runTest {
        val file = recording(night)
        earlier = listOf(file)
        var there = false
        onAck = { there = File(folder, "${it.key}.bin").readBytes().contentEquals(it.raw) }
        start()
        sync()
        assertEquals(listOf("8/71", "8/72", "8/73", "8/75"), link.commands)
        assertTrue(there)
        assertEquals(listOf(night), stored())
        sync()
        assertEquals("the band has nothing left", listOf("8/71", "8/72"), link.commands.drop(4))
    }

    @Test
    fun `one from waking up is stored but not confirmed, and is fetched again once the band closed it`() = runTest {
        today = listOf(recording(night, finished = false))
        start()
        sync()
        assertEquals(1, requested(today.single()))
        assertEquals(0, confirmed(today.single()))
        assertEquals(false, RecordingStore.list(context).single().head?.finished)

        now = woke + 30 * 60
        sync()
        assertEquals("too early for the band to have closed it", 1, requested(today.single()))

        val closed = recording(night, finished = true)
        today = listOf(closed)
        now = woke + 70 * 60
        sync()
        assertEquals(2, requested(closed))
        assertEquals(1, confirmed(closed))
        assertArrayEquals(closed.raw, RecordingStore.file(context, closed.key)?.raw)
    }

    @Test
    fun `a confirmation that got lost goes out again without the file being fetched`() = runTest {
        val file = recording(night)
        RecordingStore.keep(context, file, now)
        earlier = listOf(file)
        start()
        sync()
        assertEquals(0, requested(file))
        assertEquals(1, confirmed(file))
    }

    @Test
    fun `lists that come over several messages are put together, last night first`() = runTest {
        earlier = (1..23).map { recording(night - it * 86_400) }
        today = listOf(recording(night))
        val all = today + earlier
        start()
        sync()
        assertEquals(24, stored().size)
        assertTrue(all.all { requested(it) == 1 && confirmed(it) == 1 })
        val asked = link.sent.filter { FakeBandLink.commandOf(it) == "8/73" }
        assertArrayEquals(StudySync.request(all.first().id), asked.first())
        assertArrayEquals(StudySync.request(all.last().id), asked.last())
    }

    @Test
    fun `a full message with none after it is the whole list`() = runTest {
        earlier = (1..10).map { recording(night - it * 86_400) }
        start()
        val begun = currentTime
        sync()
        assertEquals(10, stored().size)
        assertTrue("waited ${currentTime - begun} ms", currentTime - begun < 5_000)
    }

    @Test
    fun `a piece of today's list that comes late isn't taken for the earlier one`() = runTest {
        val before = recording(night - 86_400)
        today = (0..9).map { recording(night - it * 3_600) }
        earlier = listOf(before)
        start()
        link.onSend = { sent ->
            if (FakeBandLink.commandOf(sent) == "8/72") syncer.onBand(Incoming.StudyFileIds(today = true, listOf(recordingId(night - 40_000))))
            answer(sent)
        }
        sync()
        assertEquals(1, requested(before))
        assertEquals(11, stored().size)
    }

    @Test
    fun `a band that doesn't answer the list isn't asked for more, and the page can say so`() = runTest {
        start()
        link.onSend = {}
        sync()
        assertEquals(listOf("8/71"), link.commands)
        assertEquals(20_000L, currentTime)
        assertEquals(RecordingSyncer.Problem.NO_ANSWER, syncer.state.value.problem)
        link.onSend = ::answer
        sync()
        assertNull(syncer.state.value.problem)
    }

    @Test
    fun `a list that can't be read isn't taken for an empty one`() = runTest {
        start()
        link.onSend = { syncer.onBand(Incoming.StudyFileIds(today = true, ids = null)) }
        sync()
        assertEquals(listOf("8/71"), link.commands)
        assertEquals(RecordingSyncer.Problem.NO_ANSWER, syncer.state.value.problem)
    }

    @Test
    fun `a band that went out of reach is not one that doesn't answer`() = runTest {
        start()
        link.onSend = { link.isReady = false }
        sync()
        assertEquals(listOf("8/71"), link.commands)
        assertNull(syncer.state.value.problem)
    }

    @Test
    fun `with no room on the phone nothing is confirmed and no other is asked for`() = runTest {
        earlier = listOf(recording(night), recording(night - 86_400))
        folder.delete()
        folder.writeText("a file where the folder goes: nothing can be written there")
        start()
        sync()
        assertEquals(listOf("8/71", "8/72", "8/73"), link.commands)
        assertEquals(RecordingSyncer.Problem.NO_SPACE, syncer.state.value.problem)
        folder.delete()
        sync()
        assertEquals(2, stored().size)
        assertNull(syncer.state.value.problem)
    }

    @Test
    fun `a link that drops half way leaves nothing behind, and the next sync brings it`() = runTest {
        val file = recording(night)
        earlier = listOf(file)
        mute += file.id
        start()
        val pass = launch { sync() }
        runCurrent()
        link.studies.tryEmit(BandEvent.StudyChunk(1, 300))
        runCurrent()
        assertEquals(file.id, syncer.state.value.receiving)
        link.lose()
        pass.cancel()
        runCurrent()
        assertNull(syncer.state.value.receiving)
        assertEquals(emptyList<Long>(), stored())
        assertEquals(0, confirmed(file))
        link.isReady = true
        mute.clear()
        sync()
        assertEquals(listOf(night), stored())
        assertEquals(1, confirmed(file))
    }

    @Test
    fun `one the band lists and never sends doesn't hold back the others`() = runTest {
        earlier = listOf(recording(night), recording(night - 86_400))
        mute += earlier.first().id
        start()
        sync()
        assertEquals(20_000L, currentTime)
        assertEquals(listOf(night - 86_400), stored())
    }

    @Test
    fun `a slow file is waited for as long as pieces of it keep coming`() = runTest {
        val file = recording(night)
        earlier = listOf(file)
        mute += file.id
        start()
        backgroundScope.launch {
            for (chunk in 1..20) {
                delay(15_000)
                link.studies.emit(if (chunk < 20) BandEvent.StudyChunk(chunk, 20) else BandEvent.StudyFileReceived(StudyFile(file.id, file.raw)))
            }
        }
        val pass = launch { sync() }
        advanceTimeBy(150_100)
        assertEquals(50, syncer.state.value.percent)
        pass.join()
        assertEquals(300_000L, currentTime)
        assertEquals(listOf(night), stored())
    }

    @Test
    fun `a file that came broken is asked for again on the next sync`() = runTest {
        val file = recording(night)
        earlier = listOf(file)
        start()
        link.onSend = { if (FakeBandLink.commandOf(it) == "8/73") link.studies.tryEmit(BandEvent.StudyFileError("bad CRC")) else answer(it) }
        sync()
        assertEquals(0L, currentTime)
        assertEquals(0, confirmed(file))
        link.onSend = ::answer
        sync()
        assertEquals(1, confirmed(file))
    }

    @Test
    fun `a night deleted here is confirmed without coming back`() = runTest {
        val file = recording(night)
        RecordingStore.keep(context, file, now)
        RecordingStore.delete(context, listOf(file.key))
        earlier = listOf(file)
        start()
        sync()
        assertEquals(0, requested(file))
        assertEquals(1, confirmed(file))
        assertEquals(emptyList<Long>(), stored())
    }

    @Test
    fun `a night deleted while the band sends it again stays deleted`() = runTest {
        val closed = recording(night)
        RecordingStore.keep(context, recording(night, finished = false), now)
        now = woke + 70 * 60
        earlier = listOf(closed)
        mute += closed.id
        start()
        val pass = launch { sync() }
        runCurrent()
        assertEquals(closed.id, syncer.state.value.receiving)
        RecordingStore.delete(context, listOf(closed.key))
        link.studies.tryEmit(BandEvent.StudyFileReceived(closed))
        pass.join()
        assertEquals(emptyList<Long>(), stored())
        assertEquals("the band can drop it", 1, confirmed(closed))
    }

    @Test
    fun `what isn't a night we can read stays on the band`() = runTest {
        val file = recording(night)
        fun other(change: StudyFileId.() -> StudyFileId) = StudyFile(file.id.change(), file.id.change().toBytes() + file.raw.drop(StudyFileId.SIZE).toByteArray())
        val strange = listOf(other { copy(type = 6) }, other { copy(part = 2) }, other { copy(version = 2) })
        earlier = strange
        start()
        sync()
        assertEquals(listOf("8/71", "8/72"), link.commands)

        // The same when it comes on its own, in the middle of one that was asked for.
        earlier = listOf(file)
        link.onSend = { sent ->
            if (FakeBandLink.commandOf(sent) == "8/73") strange.forEach { link.studies.tryEmit(BandEvent.StudyFileReceived(it)) }
            answer(sent)
        }
        sync()
        assertEquals(listOf(night), stored())
        assertEquals(1, link.count("8/75"))
    }

    // Every light of these nights saw a beat a second.

    @Test
    fun `only a night that goes with the band's own heart rate proves that the app reads them right`() = runTest {
        val noHead = recording(night - 86_400, cut = 5)
        val nothingAfterTheHead = recording(night - 2 * 86_400, cut = 25)
        val nothingToGoBy = recording(night - 3 * 86_400, blocks = 2, heart = emptyList())
        val far = recording(night - 4 * 86_400, blocks = 2, heart = listOf(119, 120, 121))
        earlier = listOf(noHead, nothingAfterTheHead, nothingToGoBy, far)
        start()
        val proofs = mutableListOf<String>()
        syncer.onRead = { proofs += it }
        sync()
        assertEquals(4, stored().size)
        assertEquals(emptyList<String>(), proofs)
        earlier = listOf(recording(night, blocks = 2))
        sync()
        assertEquals("which band it was", listOf(link.address), proofs)
    }

    @Test
    fun `the diagnostic tells whether a night is read right, and not how fast the heart beat`() = runTest {
        earlier = listOf(
            recording(night, blocks = 2),
            recording(night - 86_400, blocks = 2, finished = false, heart = listOf(119, 120, 121)),
            recording(night - 2 * 86_400, blocks = 2, seen = listOf(600, 300, 150), heart = emptyList()),
        )
        start()
        sync()
        val told = LogBook.tail.value.filter { "Recording: stored" in it }.takeLast(3).map { it.substringAfter(" bytes, ") }
        val expected = listOf(
            "closed, whole, 20 minutes, pulse in sight 100/100/100%, beats +3.0 a minute from the band's own",
            "open, whole, 20 minutes, pulse in sight 100/100/100%, beats -60.0 a minute from the band's own",
            "closed, whole, 20 minutes, pulse in sight 100/50/25%",
        )
        assertEquals(expected, told)
    }

    @Test
    fun `a night that comes without being asked for is kept too`() = runTest {
        val asked = recording(night)
        val extra = recording(night - 86_400)
        earlier = listOf(asked)
        start()
        link.onSend = { sent ->
            if (FakeBandLink.commandOf(sent) == "8/73") link.studies.tryEmit(BandEvent.StudyFileReceived(extra))
            answer(sent)
        }
        sync()
        assertEquals(listOf(night, night - 86_400), stored())
        assertEquals(1, confirmed(extra))
        assertEquals(1, confirmed(asked))
    }

    @Test
    fun `the second band's recordings go under its number`() = runTest {
        val bench = recording(night, blocks = 2)
        RecordingStore.keep(context, recording(night), now)
        earlier = listOf(bench)
        start(band = 2)
        sync()
        assertEquals(1, requested(bench))
        assertEquals(setOf(1, 2), RecordingStore.list(context).map { it.band }.toSet())
        assertArrayEquals(bench.raw, RecordingStore.file(context, bench.id.key(band = 2))?.raw)
    }

    @Test
    fun `someone waiting for a sync gets it after the recording that is coming`() = runTest {
        earlier = (0..2).map { recording(night - it * 86_400) }
        start()
        val steps = mutableListOf<Pair<Int, Int>>()
        syncer.run(link.address, giveWay = { link.count("8/73") == 1 }) { done, total -> steps += done to total }
        assertEquals(listOf(night), stored())
        assertEquals(listOf(0 to 3, 1 to 3), steps)
        steps.clear()
        syncer.run(link.address) { done, total -> steps += done to total }
        assertEquals(3, stored().size)
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), steps)
    }

    @Test
    fun `nights that need nothing aren't counted as files to come`() = runTest {
        today = listOf(recording(night, finished = false))
        start()
        sync()
        val steps = mutableListOf<Pair<Int, Int>>()
        syncer.run(link.address) { done, total -> steps += done to total }
        assertEquals(emptyList<Pair<Int, Int>>(), steps)
        earlier = listOf(recording(night - 86_400))
        syncer.run(link.address) { done, total -> steps += done to total }
        assertEquals(listOf(0 to 1, 1 to 1), steps)
    }

    @Test
    fun `nights left on a band that was out of reach for weeks still come, with its switch off`() = runTest {
        start()
        earlier = listOf(recording(night))
        syncer.onSwitch(false)
        now += 30 * 86_400
        // No answer isn't an empty list: not to the first question, and not to the second.
        for (silent in listOf("8/71", "8/72")) {
            link.onSend = { if (FakeBandLink.commandOf(it) != silent) answer(it) }
            sync()
        }
        link.onSend = ::answer
        sync()
        assertEquals(listOf(night), stored())
        assertEquals(1, confirmed(recording(night)))
        // Only a week after that, once it says that it has nothing.
        now += 8 * 86_400
        sync()
        assertEquals(4, link.count("8/71"))
        sync()
        assertEquals("nothing left to ask for", 4, link.count("8/71"))
    }

    @Test
    fun `the band is asked for a week after the switch was last on, and for as long as it lists a night`() = runTest {
        start()
        sync()
        assertEquals(2, link.sent.size)
        syncer.onSwitch(false)
        val off = now
        now = off + 6 * 86_400
        sync()
        assertEquals("a night may still be to come", 4, link.sent.size)

        // One that the band never closes and never sends.
        earlier = listOf(recording(night, finished = false))
        mute += earlier.single().id
        sync()
        now = off + 12 * 86_400
        sync()
        assertEquals(10, link.sent.size)
        earlier = emptyList()
        now = off + 18 * 86_400
        sync()
        assertEquals(12, link.sent.size)
        now = off + 20 * 86_400
        sync()
        assertEquals("a last time", 14, link.sent.size)
        sync()
        assertEquals("nothing for a week", 14, link.sent.size)

        // On again: without a new connection it doesn't run out.
        syncer.onSwitch(true)
        now = off + 60 * 86_400
        sync()
        assertEquals(16, link.sent.size)
        link.address = "11:22:33:44:55:66"
        sync()
        assertEquals("not the other band", 16, link.sent.size)
    }

    @Test
    fun `the diagnostic says what came without a time of anyone's night`() = runTest {
        earlier = listOf(recording(night), recording(night - 86_400))
        mute += earlier.last().id
        start()
        sync()
        val report = syncer.report().joinToString("\n")
        assertTrue(report, "1 stored" in report && "1 timed out" in report)
        assertFalse(report, night.toString() in report)
        assertNotNull(syncer.state.value)
    }
}
