package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.File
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The night recordings as the last part of a sync: who waits for them and who doesn't. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SyncWithRecordingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private lateinit var store: HealthStore
    private lateinit var recordings: RecordingSyncer
    private lateinit var syncer: ActivitySyncer

    private val now = System.currentTimeMillis() / 1000
    private var nights = listOf<StudyFile>()
    private val mute = mutableSetOf<StudyFileId>()

    @Before
    fun open() {
        listOf("activity_sync", "night_recordings").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        File(context.filesDir, "recordings").deleteRecursively()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        link.onSend = ::answer
    }

    @After
    fun close() = store.close()

    private fun answer(sent: ByteArray) {
        when (FakeBandLink.commandOf(sent)) {
            "8/1" -> syncer.onBand(Incoming.ActivityFileIds(today = true, emptyList()))
            "8/2" -> syncer.onBand(Incoming.ActivityFileIds(today = false, emptyList()))
            "8/71" -> recordings.onBand(Incoming.StudyFileIds(today = true, nights.map { it.id }))
            "8/72" -> recordings.onBand(Incoming.StudyFileIds(today = false, emptyList()))
            "8/73" -> nights.firstOrNull { sent.contentEquals(StudySync.request(it.id)) && it.id !in mute }?.let(::send)
            "8/75" -> nights = nights.filterNot { sent.contentEquals(StudySync.ack(it.id)) }
        }
    }

    private fun send(file: StudyFile) = link.studies.tryEmit(BandEvent.StudyFileReceived(StudyFile(file.id, file.raw)))

    private fun TestScope.start() {
        recordings = RecordingSyncer(context, link, backgroundScope, store::bandNumber, store::isSleepDeleted)
        syncer = ActivitySyncer(context, link, backgroundScope, store, StandardTestDispatcher(testScheduler), recordings)
        recordings.start()
        syncer.start()
        runCurrent()
        recordings.onSwitch(true)
    }

    @Test
    fun `recordings come after everything else, and the sync goes on until they are in`() = runTest {
        nights = listOf(recording(now - 40_000), recording(now - 130_000))
        mute += nights[0].id
        start()
        var waited = false
        syncer.sync(background = true)
        backgroundScope.launch {
            syncer.awaitSync()
            waited = true
        }
        runCurrent()
        assertEquals(listOf("8/1", "8/2", "8/71", "8/72", "8/73"), link.commands)
        val during = syncer.status.value
        assertTrue("the last sync is done, its data can be used", during.lastSyncMillis != null && !during.interrupted)
        assertEquals(listOf(true, 0, 2), listOf(during.running, during.done, during.total))
        assertFalse("whoever keeps the phone awake waits for the recordings too", waited)

        send(nights[0])
        runCurrent()
        assertEquals(2, RecordingStore.list(context).size)
        assertTrue(waited)
        assertFalse(syncer.status.value.running)
    }

    @Test
    fun `a sync asked for meanwhile runs after the recording that is coming, and then come the others`() = runTest {
        nights = (0..2).map { recording(now - 40_000 - it * 86_400) }
        mute += nights[0].id
        start()
        syncer.sync(background = true)
        runCurrent()
        assertFalse(syncer.sync(background = false))
        send(nights[0])
        runCurrent()
        assertEquals(
            listOf("8/1", "8/2", "8/71", "8/72", "8/73", "8/75", "8/1", "8/2", "8/71", "8/72", "8/73", "8/75", "8/73", "8/75"),
            link.commands,
        )
        assertEquals(3, RecordingStore.list(context).size)
    }

    @Test
    fun `the recording of a sleep that was deleted here doesn't come after it`() = runTest {
        val start = now - 40_000
        val sleep = HealthStore.Sleep(start + 600, start + 8 * 3_600, -10_800, 0, 470, 0, 0, null, null, null, false)
        store.putSleep(sleep, emptyList(), "sleep")
        store.deleteSleepRange(start, now)
        nights = listOf(recording(start, finished = false))
        start()
        syncer.sync(background = true)
        runCurrent()
        assertEquals("the band hears that it can delete its own", listOf("8/71", "8/72", "8/73", "8/75"), link.commands.drop(2))
        assertEquals(emptyList<KeptRecording>(), RecordingStore.list(context))

        // It wasn't closed yet, so the band has it still.
        nights = listOf(recording(start))
        syncer.sync(background = true)
        runCurrent()
        assertEquals("known without another megabyte", listOf("8/71", "8/72", "8/75"), link.commands.drop(8))
        assertEquals(emptyList<KeptRecording>(), RecordingStore.list(context))
    }

    @Test
    fun `with little battery the recordings wait`() = runTest {
        nights = listOf(recording(now - 40_000))
        link.state.value = LinkState.Connected(battery = BatteryStatus(levelPercent = 12, charging = false))
        start()
        syncer.batteryAdaptiveEnabled = true
        syncer.sync(background = true)
        runCurrent()
        assertEquals(listOf("8/1", "8/2"), link.commands)
        link.state.value = LinkState.Connected(battery = BatteryStatus(levelPercent = 80, charging = false))
        syncer.sync(background = true)
        runCurrent()
        assertEquals(1, RecordingStore.list(context).size)
    }

    @Test
    fun `a link that drops during a recording doesn't undo the sync`() = runTest {
        nights = listOf(recording(now - 40_000))
        mute += nights[0].id
        start()
        syncer.sync(background = true)
        runCurrent()
        assertTrue(syncer.status.value.running)
        link.isReady = false
        syncer.onDisconnected()
        runCurrent()
        val after = syncer.status.value
        assertFalse(after.running)
        assertFalse(after.interrupted)
        assertTrue(after.lastSyncMillis != null)
    }

    @Test
    fun `a sync cut before its end doesn't go on to the recordings`() = runTest {
        nights = listOf(recording(now - 40_000))
        start()
        link.onSend = { sent ->
            answer(sent)
            // Out of reach right after the lists, before the phone cancels anything.
            if (FakeBandLink.commandOf(sent) == "8/2") link.isReady = false
        }
        syncer.sync(background = true)
        advanceTimeBy(60_000)
        assertEquals(listOf("8/1", "8/2"), link.commands)
        assertFalse(syncer.status.value.running)
    }

    @Test
    fun `another band in the place of this one isn't asked for its recordings`() = runTest {
        nights = listOf(recording(now - 40_000))
        start()
        link.onSend = { sent ->
            answer(sent)
            if (FakeBandLink.commandOf(sent) == "8/2") link.address = "11:22:33:44:55:66"
        }
        syncer.sync(background = true)
        advanceTimeBy(60_000)
        assertEquals(listOf("8/1", "8/2"), link.commands)
    }
}
