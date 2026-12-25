package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Alarms switched and tasks ticked, in the app and on the wrist, in an order drawn from a seed, with a band that takes its
 * time, falls silent and goes out of reach. The screen shows each choice from the tap on, and at rest both sides have the last one.
 * Nobody has proof that the band answers in the order it was asked. Where one kind of answer overtakes another, both sides
 * still agree at rest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ListsInNoOrderTest {
    /** Four things that are on or off, on the band and in the app. */
    private abstract class Life(protected val test: TestScope, seed: Int, private val inOrder: Boolean) {
        protected val random = Random(seed)
        protected val link = FakeBandLink()
        protected val has = BooleanArray(COUNT)
        private val wanted = BooleanArray(COUNT)
        private val done = mutableListOf<String>()

        /** When each was last changed in the app, while the band has been answering ever since. */
        private val chosenAt = arrayOfNulls<Long>(COUNT)
        private val radio = ArrayDeque<Pair<Long, () -> Unit>>()
        private val strays = mutableListOf<Triple<Long, Any, () -> Unit>>()
        private var now = 0L
        private var silentUntil = 0L
        private var tappedAt = -SWITCH_SIDES_MS
        private var turnedAt = -SWITCH_SIDES_MS

        abstract fun onBand(event: Incoming)
        abstract fun shown(): List<Boolean>?
        abstract fun flip(which: Int, on: Boolean): Boolean
        abstract fun refresh()
        abstract fun readAgain()
        abstract fun gone()
        abstract fun arrived(bytes: ByteArray)
        open fun turned(which: Int) = Unit

        /** Whether it takes what is changed in the app while it is silent. Where it doesn't, the screen goes back and says so. */
        open val takesInSilence = true

        protected fun answer(event: Incoming) {
            if (now < silentUntil) return
            if (inOrder) return onRadio(20, 700) { onBand(event) }
            // Only two answers to the same question keep their order. What the band tells by itself comes at once.
            val soon = if (event is Incoming.TaskMarked) now else now + random.nextInt(20, 700)
            strays += Triple(maxOf(strays.lastOrNull { it.second == event.javaClass }?.first ?: 0, soon), event.javaClass) { onBand(event) }
        }

        private fun onRadio(least: Int, most: Int, act: () -> Unit) {
            radio += maxOf(radio.lastOrNull()?.first ?: 0, now + random.nextInt(least, most)) to act
        }

        fun start() {
            link.onSend = { bytes -> onRadio(5, 60) { arrived(bytes) } }
            refresh()
            pass(2_000)
        }

        private fun pass(ms: Int) = repeat(ms / TICK_MS) {
            now += TICK_MS
            test.advanceTimeBy(TICK_MS.toLong())
            test.runCurrent()
            while (radio.firstOrNull()?.first?.let { it <= now } == true) radio.removeFirst().second()
            strays.filter { it.first <= now }.also(strays::removeAll).forEach { it.third() }
            val shown = shown() ?: return@repeat
            chosenAt.forEachIndexed { i, at -> if (at != null) assertEquals("$i on screen at $now, ${story()}", wanted[i], shown[i]) }
        }

        private fun story() = "after\n${done.joinToString("\n")}\n"

        fun act() {
            when (random.nextInt(12)) {
                in 0..3 -> if (now - turnedAt >= SWITCH_SIDES_MS) repeat(random.nextInt(1, 5)) {
                    val i = random.nextInt(COUNT)
                    val on = !(shown() ?: return)[i]
                    wanted[i] = on
                    chosenAt[i] = now.takeIf { inOrder && it >= silentUntil }
                    tappedAt = now
                    done += "$now app: $i $on"
                    flip(i, on)
                    pass(random.nextInt(50, 900))
                }
                in 4..6 -> if (now - tappedAt >= SWITCH_SIDES_MS && now >= silentUntil) {
                    val i = random.nextInt(COUNT)
                    has[i] = !has[i]
                    wanted[i] = has[i]
                    chosenAt[i] = null
                    turnedAt = now
                    done += "$now wrist: $i ${has[i]}"
                    turned(i)
                }
                7 -> readAgain().also { done += "$now the page reads" }
                8 -> {
                    done += "$now out of reach"
                    link.isReady = false
                    radio.clear()
                    strays.clear()
                    chosenAt.fill(null)
                    gone()
                    pass(random.nextInt(500, 20_000))
                    // What never got there is gone, and the app shows what the band has.
                    has.copyInto(wanted)
                    link.isReady = true
                    done += "$now back"
                    refresh()
                    pass(2_000)
                }
                9 -> if (takesInSilence) {
                    silentUntil = now + random.nextInt(1_000, 20_000)
                    chosenAt.fill(null)
                    done += "$now silent until $silentUntil"
                }
                else -> pass(random.nextInt(100, 8_000))
            }
        }

        fun check() {
            silentUntil = 0
            pass(20_000)
            readAgain()
            pass(3_000)
            assertEquals("on the band, ${story()}", wanted.toList(), has.toList())
            assertEquals("in the app, ${story()}", wanted.toList(), shown())
        }
    }

    private class Alarms(test: TestScope, seed: Int, inOrder: Boolean) : Life(test, seed, inOrder) {
        private val alarms = BandAlarms(link, test.backgroundScope)

        private fun alarm(i: Int) = BandAlarm(id = i + 1, hour = 6 + i, minute = 0, repeat = AlarmRepeat.DAILY, days = 0, enabled = has[i], smart = false)

        override fun onBand(event: Incoming) = alarms.onBand(event)
        override fun shown() = alarms.book.value?.alarms?.map { it.enabled }
        override fun flip(which: Int, on: Boolean) = alarms.setEnabled(alarms.book.value!!.alarms[which], on)
        override fun refresh() = alarms.refresh().let { }
        override fun readAgain() = alarms.readAgain()
        override fun gone() = alarms.onDisconnected()
        override fun arrived(bytes: ByteArray) {
            when (FakeBandLink.commandOf(bytes)) {
                "17/0" -> answer(Incoming.AlarmList(List(COUNT, ::alarm), max = 10))
                "17/5" -> {
                    val info = Message(bytes).message(19)!!.message(3)!!
                    has[info.int(1)!! - 1] = info.message(2)!!.int(5) == 1
                    answer(Incoming.AlarmsChanged(subtype = 5, status = 0))
                }
            }
        }
    }

    /** [heeds]: takes a tick from the app as it is, and not only as an edit. */
    private class Tasks(test: TestScope, seed: Int, inOrder: Boolean, private val heeds: Boolean) : Life(test, seed, inOrder) {
        private val schedule = BandSchedule(link, test.backgroundScope, clock = { test.testScheduler.currentTime }) { true }
        override val takesInSilence get() = heeds

        private fun parsed(subtype: Int, body: Fields) = Incoming.parse(17, subtype, Fields().int(1, 17).int(2, subtype).message(19, body).encode())!!

        override fun onBand(event: Incoming) = schedule.onBand(event)
        override fun shown() = schedule.shownTasks.value?.tasks?.map { it.done }
        override fun flip(which: Int, on: Boolean) = schedule.setDone(schedule.shownTasks.value!!.tasks[which], on)
        override fun refresh() = schedule.refresh()
        override fun readAgain() = schedule.readTasksAgain()
        override fun gone() = schedule.onDisconnected()
        override fun turned(which: Int) = answer(parsed(20, Fields().message(18, Fields().int(1, which + 1).int(3, if (has[which]) 2 else 1))))
        override fun arrived(bytes: ByteArray) {
            val asked = Message(bytes).message(19)
            when (FakeBandLink.commandOf(bytes)) {
                "17/14" -> {
                    val day = Fields().int(1, 2026).int(2, 12).int(3, 25)
                    val time = Fields().int(1, 8).int(2, 0)
                    fun task(i: Int, on: Boolean) =
                        Fields().message(1, day).message(2, time).int(3, 0).text(5, "Task $i").int(7, 2).int(8, if (on) 2 else 1)
                    val list = Fields().apply { has.forEachIndexed { i, on -> message(1, Fields().int(1, i + 1).message(2, task(i, on))) } }.int(2, 50)
                    answer(parsed(14, Fields().message(10, list)))
                }
                "17/20" -> if (heeds) asked!!.message(18)!!.let { has[it.int(1)!! - 1] = it.int(3) == 2 }
                "17/17" -> {
                    asked!!.message(15)!!.let { has[it.int(1)!! - 1] = it.message(2)!!.int(8) == 2 }
                    answer(Incoming.TasksChanged(subtype = 17, newId = null, error = 0))
                }
            }
        }
    }

    private fun live(life: (TestScope, Int) -> Life) = repeat(SEEDS) { seed ->
        runTest {
            life(this, seed).run {
                start()
                repeat(5) {
                    repeat(10) { act() }
                    check()
                }
            }
        }
    }

    @Test
    fun `every alarm stays as it was last switched`() = live { test, seed -> Alarms(test, seed, inOrder = true) }

    @Test
    fun `every task stays as it was last ticked`() = live { test, seed -> Tasks(test, seed, inOrder = true, heeds = seed % 2 == 0) }

    @Test
    fun `alarms end the same on both sides with answers in any order`() = live { test, seed -> Alarms(test, seed, inOrder = false) }

    @Test
    fun `tasks end the same on both sides with answers in any order`() = live { test, seed -> Tasks(test, seed, inOrder = false, heeds = seed % 2 == 0) }

    private companion object {
        const val COUNT = 4
        const val SEEDS = 200
        const val TICK_MS = 50

        /** Nobody goes from the app to the band's menus, or back, in less. */
        const val SWITCH_SIDES_MS = 3_000L
    }
}
