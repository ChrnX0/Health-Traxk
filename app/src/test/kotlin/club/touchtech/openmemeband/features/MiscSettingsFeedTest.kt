package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.MiscSettings
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How alerts use the screen and how the band is worn: read after login, and changed on both sides. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MiscSettingsFeedTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    @Before
    fun forget() {
        context.getSharedPreferences(SettingMemory.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun TestScope.memory() = SettingMemory(context, backgroundScope, flowOf("AA:BB")) { testScheduler.currentTime }.also { runCurrent() }

    private fun SettingMemory.outcome(key: String) = records.value.lastChange(key)?.outcome

    @Test
    fun `what went unanswered after login is asked again`() = runTest {
        val memory = memory()
        memory.read(MiscSettingsFeed.WEARING, "0") // the band gave it on another day
        val misc = MiscSettingsFeed(link, backgroundScope, memory)
        misc.onReady()
        advanceTimeBy(60_000)
        link.sent.clear()
        misc.readAgain()
        advanceTimeBy(1_000)
        assertEquals("only what this band gives", listOf("2/14"), link.commands)
        misc.onBand(Incoming.Misc(MiscSettings(wearingMode = 1)))
        assertEquals(1, misc.values.value.wearingMode)
    }

    @Test
    fun `a change taken in silence shows at the next look`() = runTest {
        val misc = MiscSettingsFeed(link, backgroundScope, memory())
        misc.onBand(Incoming.Misc(MiscSettings(onlyWhenWorn = false)))
        misc.writeNotifications(MiscSettings(onlyWhenWorn = true))
        advanceTimeBy(11_000)
        assertEquals("shows what the band last said", false, misc.values.value.onlyWhenWorn)
        link.sent.clear()
        misc.readAgain()
        runCurrent()
        assertEquals(listOf("2/14"), link.commands)
    }

    @Test
    fun `a refused change says nothing about the next one`() = runTest {
        val memory = memory()
        val misc = MiscSettingsFeed(link, backgroundScope, memory)
        misc.onBand(Incoming.Misc(MiscSettings(wearingMode = 0)))
        misc.writeWearingMode(1)
        misc.writeWearingMode(2)
        misc.onBand(Incoming.Ack(2, 15, status = 3)) // an app was open on the band
        assertEquals("the second is still on its way", 2, misc.values.value.wearingMode)
        assertEquals(SettingOutcome.WAITING, memory.outcome(MiscSettingsFeed.WEARING))
        misc.onBand(Incoming.Ack(2, 15, status = 0))
        misc.onBand(Incoming.Misc(MiscSettings(wearingMode = 2)))
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome(MiscSettingsFeed.WEARING))
    }

    @Test
    fun `when both are refused it goes back to what the band has`() = runTest {
        val misc = MiscSettingsFeed(link, backgroundScope, memory())
        misc.onBand(Incoming.Misc(MiscSettings(wearingMode = 0)))
        misc.writeWearingMode(1)
        misc.writeWearingMode(2)
        repeat(2) { misc.onBand(Incoming.Ack(2, 15, status = 3)) }
        assertEquals(0, misc.values.value.wearingMode)
    }

    private enum class Part(val with: (Int) -> MiscSettings, val get: (MiscSettings) -> Any?) {
        WAKE({ MiscSettings(wakeScreen = it % 2 == 0) }, { it.wakeScreen }),
        LOCKED({ MiscSettings(onlyWhenLocked = it % 2 == 0) }, { it.onlyWhenLocked }),
        WORN({ MiscSettings(onlyWhenWorn = it % 2 == 0) }, { it.onlyWhenWorn }),
        WEARING({ MiscSettings(wearingMode = it % 3) }, { it.wearingMode }),
    }

    /**
     * Both sides change them in an order drawn from a seed, and the band takes its time, falls silent, says no and goes out of
     * reach. Nobody has proof that it answers in the order it was asked: where not [inOrder], one kind of answer overtakes
     * another, and both sides still agree at rest.
     */
    private class Life(private val test: TestScope, private val memory: SettingMemory, seed: Int, private val inOrder: Boolean) {
        private val random = Random(seed)
        private val link = FakeBandLink()
        private val misc = MiscSettingsFeed(link, test.backgroundScope, memory)
        private val done = mutableListOf<String>()
        private var now = 0L

        /** The band's own program sends all of them, whichever was asked for. Another may send only that. */
        private val together = seed % 2 == 0
        private var has = MiscSettings(wakeScreen = true, onlyWhenLocked = false, onlyWhenWorn = true, wearingMode = 0)
        private val wanted = Part.entries.associateWith { it.get(has) }.toMutableMap()
        private val flying = ArrayDeque<Part>()

        /** Last changed in the app, and nothing has stood in the way since: it shows from the tap on. */
        private val chosen = mutableSetOf<Part>()
        private val radio = ArrayDeque<Pair<Long, () -> Unit>>()
        private val strays = mutableListOf<Triple<Long, Any, () -> Unit>>()
        private var silentUntil = 0L

        /** An app is open on the band: it won't hear of another way to wear it. */
        private var busyUntil = 0L
        private var tappedAt = -SWITCH_SIDES_MS
        private var turnedAt = -SWITCH_SIDES_MS

        private fun onRadio(least: Int, most: Int, act: () -> Unit) {
            radio += maxOf(radio.lastOrNull()?.first ?: 0, now + random.nextInt(least, most)) to act
        }

        private fun answer(event: Incoming) {
            if (now < silentUntil) return
            if (inOrder) return onRadio(20, 700) { misc.onBand(event) }
            strays += Triple(maxOf(strays.lastOrNull { it.second == event.javaClass }?.first ?: 0, now + random.nextInt(20, 700)), event.javaClass) { misc.onBand(event) }
        }

        init {
            link.onSend = { bytes -> onRadio(5, 60) { arrived(bytes) } }
            misc.onReady()
            pass(4_000)
        }

        private fun arrived(bytes: ByteArray) {
            if (FakeBandLink.commandOf(bytes) == "2/14") {
                val alerts = Message(bytes).message(4)!!.message(34)!!.int(1) == MiscSettings.NOTIFICATIONS
                answer(Incoming.Misc(if (together) has else if (alerts) has.copy(wearingMode = null) else MiscSettings(wearingMode = has.wearingMode)))
                return
            }
            val change = (Incoming.parse(2, 42, bytes) as Incoming.Misc).settings
            val part = flying.removeFirst()
            val takes = part != Part.WEARING || now >= busyUntil
            if (takes) has = has.with(change)
            if (!takes && part !in flying) {
                done += "$now refused: $part"
                wanted[part] = part.get(has)
                chosen -= part
            }
            answer(Incoming.Ack(2, 15, status = if (takes) 0 else 3))
        }

        private fun pass(ms: Int) = repeat(ms / TICK_MS) {
            now += TICK_MS
            test.advanceTimeBy(TICK_MS.toLong())
            test.runCurrent()
            while (radio.firstOrNull()?.first?.let { it <= now } == true) radio.removeFirst().second()
            strays.filter { it.first <= now }.also(strays::removeAll).forEach { it.third() }
            chosen.forEach { assertEquals("$it on screen at $now, ${story()}", wanted[it], it.get(misc.values.value)) }
        }

        private fun story() = "after\n${done.joinToString("\n")}\n"

        fun act() {
            when (random.nextInt(13)) {
                in 0..3 -> if (now - turnedAt >= SWITCH_SIDES_MS) repeat(random.nextInt(1, 5)) {
                    val part = Part.entries.random(random)
                    val old = part.get(misc.values.value) ?: return
                    val change = generateSequence { part.with(random.nextInt(6)) }.first { part.get(it) != old }
                    wanted[part] = part.get(change)
                    if (inOrder && now >= silentUntil) chosen += part else chosen -= part
                    flying += part
                    tappedAt = now
                    done += "$now app: $part ${wanted[part]}"
                    change.wearingMode?.let(misc::writeWearingMode) ?: misc.writeNotifications(change)
                    pass(random.nextInt(50, 900))
                }
                in 4..6 -> if (now - tappedAt >= SWITCH_SIDES_MS && now >= silentUntil) {
                    val part = Part.entries.random(random)
                    has = has.with(part.with(random.nextInt(6)))
                    wanted[part] = part.get(has)
                    chosen -= part
                    turnedAt = now
                    done += "$now wrist: $part ${wanted[part]}"
                    if (part == Part.WEARING) answer(Incoming.Misc(MiscSettings(wearingMode = has.wearingMode)))
                }
                7 -> misc.readAgain().also { done += "$now the minute's look" }
                8 -> {
                    done += "$now out of reach"
                    link.isReady = false
                    radio.clear()
                    strays.clear()
                    flying.clear()
                    chosen.clear()
                    misc.onDisconnected()
                    pass(random.nextInt(500, 20_000))
                    // What never got there is gone, and the app shows what the band has.
                    Part.entries.forEach { wanted[it] = it.get(has) }
                    link.isReady = true
                    done += "$now back"
                    misc.onReady()
                    pass(4_000)
                }
                9 -> {
                    silentUntil = now + random.nextInt(1_000, 20_000)
                    chosen.clear()
                    done += "$now silent until $silentUntil"
                }
                10 -> {
                    busyUntil = now + random.nextInt(1_000, 20_000)
                    done += "$now an app open until $busyUntil"
                }
                else -> pass(random.nextInt(100, 8_000))
            }
        }

        fun check() {
            silentUntil = 0
            busyUntil = 0
            pass(20_000)
            misc.readAgain()
            pass(3_000)
            assertEquals("on the band, ${story()}", wanted.toMap(), Part.entries.associateWith { it.get(has) })
            assertEquals("in the app, ${story()}", wanted.toMap(), Part.entries.associateWith { it.get(misc.values.value) })
            assertEquals("still waiting, ${story()}", emptyList<String>(), memory.records.value.changes.filter { it.outcome == SettingOutcome.WAITING }.map { it.key })
        }
    }

    @Test
    fun `the last choice for each one stays`() = live(inOrder = true)

    @Test
    fun `and so it does with answers in any order`() = live(inOrder = false)

    private fun live(inOrder: Boolean) = repeat(SEEDS) { seed ->
        runTest {
            val life = Life(this, memory(), seed, inOrder)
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
