package club.touchtech.openmemeband.sounds

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.PowerManager
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.health.FullHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Listening
import club.touchtech.openmemeband.health.ListeningEnd
import club.touchtech.openmemeband.health.listenings
import club.touchtech.openmemeband.health.minutesHeard
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.NightEar
import club.touchtech.openmemeband.protocol.sound.SoundKind
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

/** Nights by a pretend microphone, from the sound that comes in to what is kept of it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NightListeningTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val clock = NightClock()
    private lateinit var store: HealthStore
    private lateinit var listening: NightListening

    @Before
    fun open() {
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        inUse(false)
    }

    @After
    fun close() = store.close()

    private fun inUse(yes: Boolean) {
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(yes)
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(!yes)
    }

    /** Listens by what [open] gives until something ends it. */
    private fun listen(asleep: () -> Boolean? = { null }, open: () -> Microphone?): HeardNight {
        val over = LinkedBlockingQueue<HeardNight>()
        listening = NightListening(context, store, asleep, { onHeard -> MinuteReader(open, clock::elapsed, clock::wall, clock::pause, onHeard) }, clock::wall)
        listening.start(over::add)
        return checkNotNull(over.poll(90, TimeUnit.SECONDS)) { "It still listens" }.also {
            assertEquals("More than one end", 0, over.size)
            assertNull(listening.now.value)
        }
    }

    /** Nothing at all comes from it, as while another app has the microphone. The app needs no time to tell a minute of that. */
    private fun silent(until: (Int) -> Unit = {}) = PretendMicrophone(clock) { half, _, _ ->
        if (half % HALVES == 0) awaitTold(half / HALVES)
        until(half)
        true
    }

    /** Waits until [minutes] were told, as they are on a phone long before the next is over. The pretend microphone would run ahead of that. */
    private fun awaitTold(minutes: Int) = runBlocking { withTimeout(30_000) { listening.now.first { it == null || it.minutes.size >= minutes } } }

    /** The room at this [half] of a second. */
    private fun FloatArray.hiss(half: Int, place: IntRange) = room.copyInto(this, place.first, half % HALVES * MinuteReader.CHUNK, (half % HALVES + 1) * MinuteReader.CHUNK)

    private fun tz() = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(clock.bed)).totalSeconds

    @Test
    fun `a night is heard, told and kept, and nothing else is left of it`() {
        val before = context.filesDir.walk().toSet() + context.cacheDir.walk()
        // Somebody snores from the 20th second to the 38th. In the second minute it is asked to stop.
        val first = room.copyOf()
        for (i in 0 until snores.size * 2) first[20 * NightEar.RATE + i] += snores[i % snores.size]
        val seen = mutableListOf<Hearing?>()
        val microphone = PretendMicrophone(clock) { half, sound, place ->
            val minute = if (half < HALVES) first else room
            minute.copyInto(sound, place.first, half % HALVES * MinuteReader.CHUNK, (half % HALVES + 1) * MinuteReader.CHUNK)
            if (half == 140) {
                seen += listening.now.value
                listening.stop(ListeningEnd.ASKED)
                seen += listening.now.value
            }
            true
        }
        val changes = store.changes.value
        val night = listen { microphone }
        assertEquals(listOf(clock.bed, clock.bed + 60), night.minutes.map { it.at })
        assertEquals(NightEar.hear(clock.bed, first), night.minutes.first())
        assertEquals(listOf(HeardMinute.QUARTERS, 42), night.minutes.map { it.heard })
        assertEquals(ListeningEnd.ASKED, night.why)
        assertEquals(clock.bed, night.start)
        val snores = night.minutes.first().sounds.filter { it.kind == SoundKind.SNORE }
        assertTrue("${snores.size} snores", snores.size in 3..6)
        val snored = snores.let { it.last().cell + it.last().cells - it.first().cell } * 0.32
        assertEquals(listOf(Listening(clock.bed, clock.bed + 120, tz(), NightEar.VERSION, ListeningEnd.ASKED, 71, Math.round(snored).toInt(), 0)), store.listenings())
        assertEquals(night.minutes, store.minutesHeard(clock.bed))
        assertEquals(listOf(false, true), seen.map { it?.ending })
        assertEquals(clock.bed, seen.first()?.start)
        // The screens read the history again once, and not after each minute.
        assertEquals(changes + 1, store.changes.value)
        assertFalse(microphone.open)
        assertEquals(before, context.filesDir.walk().toSet() + context.cacheDir.walk())
    }

    @Test
    fun `what a full phone couldn't keep is kept once there is room, though the listening is over by then`() {
        val full = FullHistory(store)
        full.fill()
        val night = listen { silent { half -> if (half == 2 * HALVES) listening.stop(ListeningEnd.ASKED) } }
        assertEquals(emptyList<Listening>(), store.listenings())
        full.makeRoom()
        runBlocking { Unsaved.tryAgain() }
        assertEquals(night.minutes, store.minutesHeard(clock.bed))
        assertEquals(ListeningEnd.ASKED, store.listenings().single().ended)
    }

    @Test
    fun `the processor stays awake for as long as it listens`() {
        val held = mutableListOf<Boolean>()
        listen {
            silent { half ->
                held += ShadowPowerManager.getLatestWakeLock().isHeld
                if (half == 20) listening.stop(ListeningEnd.ASKED)
            }
        }
        assertTrue(held.all { it })
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test
    fun `while nothing comes in it says so`() {
        val deaf = mutableListOf<Boolean?>()
        listen {
            PretendMicrophone(clock) { half, sound, place ->
                deaf += listening.now.value?.deaf
                if (half in 10..19) sound.hiss(half, place)
                if (half == 30) listening.stop(ListeningEnd.ASKED)
                true
            }
        }
        // Two seconds of nothing at all are four halves.
        assertEquals(List(4) { false } + List(7) { true } + List(13) { false } + List(7) { true }, deaf)
    }

    @Test
    fun `it stops by itself once the person is up, and not before while the band says that they sleep`() {
        inUse(true)
        val night = listen { silent() }
        assertEquals(ListeningEnd.UP, night.why)
        assertEquals(4 * 60, night.minutes.size)
        var minutes = 0
        val later = listen(asleep = { ++minutes <= 300 }) { silent() }
        assertEquals(ListeningEnd.UP, later.why)
        assertEquals(301, later.minutes.size)
        assertEquals(listOf(later.start, night.start), store.listenings().map { it.start })
    }

    @Test
    fun `nobody sleeps for more than twelve hours`() {
        val night = listen { silent() }
        assertEquals(ListeningEnd.LONG, night.why)
        assertEquals(NightListening.LONGEST_MIN, night.minutes.size)
        assertEquals(NightListening.LONGEST_MIN, store.minutesHeard(clock.bed).size)
        assertEquals(0, store.listenings().single().heard)
    }

    @Test
    fun `it leaves the battery what it needs for the morning, unless the phone is charging`() {
        fun battery(percent: Int, plugged: Int) {
            @Suppress("DEPRECATION")
            context.sendStickyBroadcast(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, percent).putExtra(BatteryManager.EXTRA_SCALE, 100)
                    .putExtra(BatteryManager.EXTRA_PLUGGED, plugged),
            )
        }
        battery(NightListening.LOW_PERCENT, BatteryManager.BATTERY_PLUGGED_AC)
        val night = listen {
            silent { half ->
                if (half == 5 * HALVES) battery(NightListening.LOW_PERCENT + 1, 0)
                if (half == 9 * HALVES) battery(NightListening.LOW_PERCENT, 0)
            }
        }
        assertEquals(ListeningEnd.BATTERY, night.why)
        assertEquals(10, night.minutes.size)
    }

    @Test
    fun `a microphone that is gone for good ends it, and what was heard before is kept`() {
        var microphone: Microphone? = PretendMicrophone(clock) { half, sound, place ->
            sound.hiss(half, place)
            half < HALVES
        }
        val night = listen { microphone.also { microphone = null } }
        assertEquals(ListeningEnd.MICROPHONE, night.why)
        assertEquals(listOf(HeardMinute.QUARTERS, 0), night.minutes.map { it.heard }.take(2))
        assertEquals(60, store.listenings().single().heard)
        assertEquals(ListeningEnd.MICROPHONE, store.listenings().single().ended)
    }

    @Test
    fun `what can't be kept waits for a later minute`() {
        fun table(from: String, to: String) = store.writableDatabase.execSQL("ALTER TABLE $from RENAME TO $to")
        val night = listen {
            silent { half ->
                if (half == 0) table("sound_minutes", "away")
                if (half == 3 * HALVES + 60) {
                    assertEquals(emptyList<Listening>(), store.listenings())
                    table("away", "sound_minutes")
                }
                if (half == 5 * HALVES) listening.stop(ListeningEnd.ASKED)
            }
        }
        assertEquals(5, night.minutes.size)
        assertEquals(night.minutes, store.minutesHeard(clock.bed))
        assertEquals(ListeningEnd.ASKED, store.listenings().single().ended)
    }

    @Test
    fun `asked to listen twice it is still one night`() {
        val more = LinkedBlockingQueue<HeardNight>()
        listen {
            silent { half ->
                if (half == 3) listening.start(more::add)
                if (half == 130) listening.stop(ListeningEnd.ASKED)
                if (half == 131) listening.stop(ListeningEnd.LONG)
            }
        }
        assertEquals(0, more.size)
        assertEquals(ListeningEnd.ASKED, store.listenings().single().ended)
    }

    private companion object {
        /** The half seconds of a minute, which is what the microphone gives at a time. */
        const val HALVES = 120
    }
}
