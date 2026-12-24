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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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

    /** The app while it runs, with what it keeps when it closes. [model] is the band's, null when nobody knows it. */
    private inner class Running(test: TestScope, link: FakeBandLink, band: String, model: String?) {
        val scope = CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
        val memory = SettingMemory(context, scope, flowOf(band))
        val sync = BandSettingsSync(link, scope, BandSupport(context, scope, flowOf(band), flowOf(model)), memory) { null }.also { test.runCurrent() }
    }

    /** A band that [hides] takes the choice about the irregular rhythm and never says a word of it, as a Band 10 does. */
    private inner class Life(private val test: TestScope, seed: Int, private val hides: Boolean) {
        private val random = Random(seed)
        private val link = FakeBandLink()
        private val start = { Running(test, link, "AA:$seed", if (hides) "M2459B1" else null) }
        private var app = start()
        private val sync get() = app.sync
        private val done = mutableListOf<String>()
        private var now = 0L

        /** What the band has, and what each part was last set to, wherever that was. What it hides is off until the app turns it on. */
        private var has = Part.entries.fold(ByteArray(0)) { raw, part -> part.put(raw, if (hides && part == Part.RHYTHM) 1 else 0) }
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

        private val told
            get() = if (hides) HeartRateSettings.read(has).applyTo(checkNotNull(WorkoutHeartRateAlert.read(has)).applyTo(ByteArray(0))) else has

        private val chosen get() = IrregularRhythmSettings(app.memory.records.value.chosen(BandSettingsSync.IRREGULAR_RHYTHM).toBoolean())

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
                "8/10" -> answer(Incoming.Setting(SettingKind.HEART_RATE, told))
                "8/11" -> {
                    val got = checkNotNull(Message(bytes).message(10)?.bytes(8))
                    // What a message leaves out stays as it was.
                    has = (IrregularRhythmSettings.read(got) ?: checkNotNull(IrregularRhythmSettings.read(has))).applyTo(got)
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
                if (event is Incoming.Setting && event.raw.contentEquals(told)) untold = false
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
            val raw = sync.values.value[SettingKind.HEART_RATE] ?: return
            val part = Part.entries.random(random)
            onTheWay += part
            tappedAt = now
            if (hides && part == Part.RHYTHM) {
                val on = !chosen.enabled
                wanted[part] = IrregularRhythmSettings(on)
                done += "$now app: $part ${wanted[part]}"
                assertTrue(sync.writeRhythm(on))
                return
            }
            // Choosing what is already chosen changes nothing, and the screen doesn't send it.
            val new = generateSequence { part.put(raw, random.nextInt(90)) }.first { part.get(it) != part.get(raw) }
            wanted[part] = part.get(new)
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
                    val part = Part.entries.filterNot { hides && it == Part.RHYTHM }.random(random)
                    has = part.put(has, random.nextInt(90))
                    wanted[part] = part.get(has)
                    onTheWay -= part
                    turnedAt = now
                    untold = true
                    done += "$now wrist: $part ${wanted[part]}"
                }
                7 -> sync.readAgain(listOf(SettingKind.HEART_RATE)).also { done += "$now the page reads" }
                8 -> {
                    val closes = hides && random.nextBoolean()
                    done += if (closes) "$now the app is closed" else "$now out of reach"
                    link.isReady = false
                    radio.clear()
                    flying = 0
                    if (closes) {
                        app.scope.cancel()
                        app = start()
                    } else {
                        sync.onDisconnected()
                        app.memory.onDisconnected()
                    }
                    pass(random.nextInt(500, 20_000))
                    // What never got there is gone, and the app shows what the band has. What the band never tells is the app's to know.
                    onTheWay.filterNot { hides && it == Part.RHYTHM }.forEach { wanted[it] = it.get(has) }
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
            val shown = checkNotNull(sync.values.value[SettingKind.HEART_RATE])
            assertEquals("in the app, $story", wanted.toMap(), Part.entries.associateWith { if (hides && it == Part.RHYTHM) chosen else it.get(shown) })
        }
    }

    private fun live(hides: Boolean) = repeat(SEEDS) { seed ->
        runTest {
            val life = Life(this, seed, hides)
            repeat(5) {
                repeat(10) { life.act() }
                life.check()
            }
        }
    }

    @Test
    fun `the last choice for each setting stays`() = live(hides = false)

    @Test
    fun `so it does with one that the band never tells, even when the app closes`() = live(hides = true)

    private companion object {
        const val SEEDS = 200
        const val TICK_MS = 50

        /** Nobody goes from the app to the band's menus, or back, in less. */
        const val SWITCH_SIDES_MS = 3_000L
    }
}
