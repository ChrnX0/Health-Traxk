package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.WorkoutHeartRateAlert
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * One message holds six settings, and both the app and the wrist change them, in an order drawn from a seed, with a band
 * that takes its time, falls silent and goes out of reach. Whatever the order, the last choice for each of the six stays.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SettingsInNoOrderTest {
    private enum class Part(val put: (ByteArray, Int) -> ByteArray, val get: (ByteArray) -> Any?) {
        INTERVAL({ raw, n -> HeartRateSettings.read(raw).copy(intervalMinutes = listOf(1, 10, 30)[n % 3]).applyTo(raw) }, { HeartRateSettings.read(it).intervalMinutes }),
        HIGH_ALERT({ raw, n -> HeartRateSettings.read(raw).copy(highAlert = n % 2 == 0).applyTo(raw) }, { HeartRateSettings.read(it).highAlert }),
        HIGH({ raw, n -> HeartRateSettings.read(raw).copy(highThreshold = 100 + 10 * (n % 6)).applyTo(raw) }, { HeartRateSettings.read(it).highThreshold }),
        LOW({ raw, n -> HeartRateSettings.read(raw).copy(lowThreshold = 40 + 5 * (n % 3)).applyTo(raw) }, { HeartRateSettings.read(it).lowThreshold }),
        WORKOUT({ raw, n -> WorkoutHeartRateAlert(true, 160 + 5 * (n % 9)).applyTo(raw) }, { WorkoutHeartRateAlert.read(it)?.threshold }),
        RHYTHM({ raw, n -> IrregularRhythmSettings(n % 2 == 0).applyTo(raw) }, { IrregularRhythmSettings.read(it) }),
    }

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private inner class Life(private val test: TestScope, seed: Int) {
        private val random = Random(seed)
        private val link = FakeBandLink()
        private val sync = BandSettingsSync(link, test.backgroundScope, BandSupport(context, test.backgroundScope, flowOf("AA:BB"), flowOf(null))) { null }
        private val done = mutableListOf<String>()
        private var now = 0L

        /** What the band has, and what each part was last set to, wherever that was. */
        private var has = Part.entries.fold(ByteArray(0)) { raw, part -> part.put(raw, 0) }
        private val wanted = Part.entries.associateWith { it.get(has) }.toMutableMap()

        /** Changed in the app, and the band hasn't got it yet: not before the last of the writes that are still flying. */
        private val onTheWay = mutableSetOf<Part>()
        private var flying = 0

        /** What is under way to the band and back, each with the moment it gets there. The order stays. */
        private val radio = ArrayDeque<Pair<Long, () -> Unit>>()
        private var silentUntil = 0L
        private var tappedAt = -SWITCH_SIDES_MS
        private var turnedAt = -SWITCH_SIDES_MS

        /** Changed on the wrist, and not told to the app yet. */
        private var untold = false

        private val shown get() = sync.values.value[SettingKind.HEART_RATE]

        private fun onRadio(least: Int, most: Int, act: () -> Unit) {
            radio += maxOf(radio.lastOrNull()?.first ?: 0, now + random.nextInt(least, most)) to act
        }

        init {
            link.onSend = { bytes ->
                if (FakeBandLink.commandOf(bytes) == "8/11") flying++
                onRadio(5, 60) { arrived(bytes) }
            }
            test.runCurrent()
            sync.refresh(SettingKind.HEART_RATE)
            pass(2_000)
        }

        private fun arrived(bytes: ByteArray) {
            when (FakeBandLink.commandOf(bytes)) {
                "8/10" -> answer(Incoming.Setting(SettingKind.HEART_RATE, has))
                "8/11" -> {
                    has = checkNotNull(Message(bytes).message(10)?.bytes(8))
                    val undone = Part.entries.filter { it.get(has) != wanted[it] && it !in onTheWay }
                    assertTrue("$undone undone after\n${done.joinToString("\n")}", undone.isEmpty())
                    if (--flying == 0) onTheWay.removeAll { it.get(has) == wanted[it] }
                    answer(Incoming.Ack(8, 11, status = 0))
                }
            }
        }

        private fun answer(event: Incoming) {
            if (now < silentUntil) return
            onRadio(20, 700) {
                sync.onBand(event)
                if (event is Incoming.Setting && event.raw.contentEquals(has)) untold = false
            }
        }

        fun pass(ms: Int) = repeat(ms / TICK_MS) {
            now += TICK_MS
            ShadowSystemClock.advanceBy(Duration.ofMillis(TICK_MS.toLong()))
            test.advanceTimeBy(TICK_MS.toLong())
            test.runCurrent()
            while (radio.firstOrNull()?.first?.let { it <= now } == true) radio.removeFirst().second()
        }

        private fun tap() {
            val raw = shown ?: return
            val part = Part.entries.random(random)
            // Choosing what is already chosen changes nothing, and the screen doesn't send it.
            val new = generateSequence { part.put(raw, random.nextInt(90)) }.first { part.get(it) != part.get(raw) }
            wanted[part] = part.get(new)
            onTheWay += part
            tappedAt = now
            done += "$now app: $part ${wanted[part]}"
            assertTrue(sync.write(SettingKind.HEART_RATE, new))
        }

        fun act() {
            when (random.nextInt(12)) {
                in 0..3 -> if (now - turnedAt >= SWITCH_SIDES_MS) repeat(random.nextInt(1, 4)) {
                    tap()
                    pass(random.nextInt(50, 900))
                }
                in 4..6 -> if (now - tappedAt >= SWITCH_SIDES_MS && now >= silentUntil) {
                    val part = Part.entries.random(random)
                    has = part.put(has, random.nextInt(90))
                    wanted[part] = part.get(has)
                    onTheWay -= part
                    turnedAt = now
                    untold = true
                    done += "$now wrist: $part ${wanted[part]}"
                }
                7 -> sync.readAgain(listOf(SettingKind.HEART_RATE)).also { done += "$now the page reads" }
                8 -> {
                    done += "$now out of reach"
                    link.isReady = false
                    radio.clear()
                    flying = 0
                    sync.onDisconnected()
                    pass(random.nextInt(500, 20_000))
                    // What never got there is gone, and the app shows what the band has.
                    onTheWay.forEach { wanted[it] = it.get(has) }
                    onTheWay.clear()
                    link.isReady = true
                    done += "$now back"
                    sync.refresh(SettingKind.HEART_RATE)
                    pass(2_000)
                }
                9 -> if (!untold) {
                    silentUntil = now + random.nextInt(1_000, 20_000)
                    done += "$now silent until $silentUntil"
                }
                else -> pass(random.nextInt(100, 8_000))
            }
        }

        fun check() {
            silentUntil = 0
            pass(20_000)
            sync.readAgain(listOf(SettingKind.HEART_RATE))
            pass(3_000)
            val story = "after\n${done.joinToString("\n")}"
            assertEquals("on the band, $story", wanted.toMap(), Part.entries.associateWith { it.get(has) })
            assertEquals("in the app, $story", wanted.toMap(), Part.entries.associateWith { it.get(shown!!) })
        }
    }

    @Test
    fun `the last choice for each setting stays`() = repeat(SEEDS) { seed ->
        runTest {
            val life = Life(this, seed)
            repeat(5) {
                repeat(10) { life.act() }
                life.check()
            }
        }
    }

    private companion object {
        const val SEEDS = 200
        const val TICK_MS = 50

        /** Nobody goes from the app to the band's menus, or back, in less. */
        const val SWITCH_SIDES_MS = 3_000L
    }
}
