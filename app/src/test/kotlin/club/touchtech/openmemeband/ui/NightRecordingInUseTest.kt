package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band records the night because the app told it to, and the phone has the recording before the band lets go of it. */
class NightRecordingInUseTest : RealUse() {
    private val now = System.currentTimeMillis() / 1000

    /** The person fell asleep eight hours ago and woke two hours ago. */
    private fun night(finished: Boolean) = recording(now - 8 * 3_600, finished, awake = now - 2 * 3_600, blocks = 36)

    private fun turn(on: Boolean) {
        assertTrue("the band didn't say whether it records", await { SettingKind.NIGHT_RECORDING in app.features.bandSettings.values.value })
        app.features.bandSettings.write(SettingKind.NIGHT_RECORDING, NightRecordingSettings(on).applyTo(ByteArray(0)))
        assertTrue("the band wasn't told", await { band.recordings.study?.on == on })
        // Whoever brings the nights hears of the switch a little later, and not at all of one that was turned off again by then.
        if (on) assertTrue("no night is expected", await { app.getSharedPreferences("night_recordings", Context.MODE_PRIVATE).all.isNotEmpty() })
    }

    /** A whole sync, after the one going on if there is one. Its status says that the day is here before the nights begin to come. */
    private fun sync() {
        val syncer = app.features.health.syncer
        syncer.sync(background = true)
        val ended = CoroutineScope(Dispatchers.IO).launch { syncer.awaitSync() }
        assertTrue("the sync never ended: ${syncer.status.value}", await { ended.isCompleted })
    }

    private fun kept(): List<KeptRecording> = RecordingStore.list(app)

    /** The file came right after waking. The real clock can't be moved. */
    private fun cameOnWaking(file: StudyFile) {
        assertTrue(File(app.filesDir, "recordings/${file.key}.bin").setLastModified((now - 2 * 3_600 + 300) * 1_000))
    }

    @Test
    fun theNightIsOnThePhoneBeforeTheBandDeletesIt() {
        useAtRest()
        sync()
        assertFalse("asked for nights that nobody told it to record", "8/71" in band.commands)

        turn(on = true)
        val open = night(finished = false)
        band.recordings.nights += open
        band.recordings.growing += open.key
        sync()
        assertEquals(listOf(open.key to false), kept().map { it.key to it.head?.finished })
        assertEquals("the band let go of a night that isn't over", 1, band.recordings.nights.size)

        // An hour after waking the band closes the recording, under the same name.
        cameOnWaking(open)
        band.recordings.growing.clear()
        band.recordings.nights[0] = night(finished = true)
        sync()
        assertEquals(listOf(open.key to true), kept().map { it.key to it.head?.finished })
        assertTrue("the band still keeps what the phone has", await { band.recordings.nights.isEmpty() })
    }

    @Test
    fun theSealGoesOnceANightCameThatTheAppCouldRead() {
        useAtRest()
        turn(on = true)
        go(Route.NightRecordings)
        tap("Como é calculado")
        val unseen = "Nenhuma noite de verdade provou ainda que ele lê certo."
        assertSees(unseen)
        assertTrue(sees("em teste"))
        band.recordings.nights += night(finished = true)
        sync()
        assertGone("em teste")
        assertGone(unseen)
    }

    @Test
    fun theLastNightStillComesAfterItWasTurnedOff() {
        useAtRest()
        turn(on = true)
        turn(on = false)
        band.recordings.nights += night(finished = true)
        sync()
        assertEquals(1, kept().size)
        assertTrue(await { band.recordings.nights.isEmpty() })
    }
}
