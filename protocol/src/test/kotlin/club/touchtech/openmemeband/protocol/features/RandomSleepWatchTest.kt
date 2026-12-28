package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Nights drawn by chance, heard by two phones of the same band. One only loses the band. On the other Android closes the app meanwhile,
 * and it starts again from what it wrote down. Both must say of the wearer's sleep the same. Times in seconds.
 */
class RandomSleepWatchTest {
    private enum class Act(val weight: Int) { WAIT(8), STILL(5), MOVES(5), LINK(4), CLOSED(6) }

    private data class Step(val act: Act, val minutes: Int, val pick: Int)

    private class Phone(val closes: Boolean) {
        val log = ArrayList<WearLog.Entry>()
        var asleep: Boolean? = null
        var watch = SleepWatch(::said)

        private fun said(change: SleepWatch.Change) {
            asleep = change.asleep
            log += WearLog.Entry(
                change.at,
                when (change.asleep) {
                    true -> WearLog.Event.ON
                    false -> WearLog.Event.OFF
                    null -> WearLog.Event.UNKNOWN
                },
            )
        }

        fun start() {
            val since = SleepWatch.asleepSince(log)
            watch = SleepWatch(::said)
            since?.let { watch.resume(it) }
            asleep = null
            log.lastOrNull()?.takeIf { it.event != WearLog.Event.UNKNOWN }?.let { log += WearLog.Entry(it.at + 1, WearLog.Event.UNKNOWN) }
        }

        fun told() = "$asleep ${log.takeLast(5).map { "${it.event}@${it.at / 60}" }}"
    }

    private class Life {
        private val phones = listOf(Phone(closes = false), Phone(closes = true))
        private var now = 0L
        private var linked = false

        /** What the band thinks: since when its wearer lies still, and whether it asked for the phone's screen. */
        private var stillSince: Long? = null
        private var asks = false

        /** Both had the wearer asleep as the app was closed, and neither has heard more of it. */
        private var sleptThrough = false
        private var apartSince: Long? = null

        init {
            link()
        }

        private fun hear(what: (SleepWatch) -> Unit) = phones.forEach { what(it.watch) }

        private fun link() {
            linked = true
            hear { it.linked(now) }
        }

        private fun wants() = stillSince.let { it != null && now - it >= 120 }

        private fun minute(): String? {
            now += 60
            if (linked && wants() && !asks) {
                asks = true
                hear { it.asked(Ask.WATCH, now) }
            }
            hear { it.look(now) }
            return wrong()
        }

        private fun pass(minutes: Int): String? {
            repeat(minutes) { minute()?.let { return it } }
            return null
        }

        fun live(step: Step): String? = when (step.act) {
            Act.WAIT -> pass(step.minutes * (1 + step.pick % 6))
            Act.STILL -> {
                if (stillSince == null) stillSince = now
                pass(step.minutes)
            }
            Act.MOVES -> {
                stillSince = null
                if (asks && linked) hear { it.asked(Ask.STOP_WATCHING, now) }
                asks = false
                pass(step.minutes)
            }
            Act.LINK -> if (linked) {
                lost()
                hear { it.unlinked(now) }
                null
            } else {
                link()
                pass(step.minutes % 5)
            }
            Act.CLOSED -> closed(step)
        }

        private fun lost() {
            linked = false
            // It asks again when the phone is back.
            asks = false
        }

        private fun closed(step: Step): String? {
            val gap = step.minutes * 60L * if (step.pick % 3 == 0) 20 else 1
            // After fourteen hours it is another sleep, unless the band was only away for some minutes. Closed, the app can't tell.
            if (phones.all { it.asleep == true }) sleptThrough = phones.all { now + gap + 300 - SleepWatch.asleepSince(it.log)!! <= LONGEST }
            phones.filterNot { it.closes }.forEach { if (linked) it.watch.unlinked(now) }
            lost()
            when (step.pick % 4) {
                0 -> stillSince = null
                1 -> stillSince = now + gap / 2
            }
            now += gap
            apartSince = null
            phones.filter { it.closes }.forEach { it.start() }
            link()
            return pass(step.minutes % 4)
        }

        private fun wrong(): String? {
            val (open, closed) = phones
            if (open.asleep == closed.asleep) {
                apartSince = null
                if (open.asleep != null) sleptThrough = false
                return null
            }
            if (sleptThrough) return "asleep as the app was closed, and they no longer agree"
            // Closed in the quarter of an hour that the band takes for sleep, that is counted from the start again.
            val since = apartSince ?: now.also { apartSince = it }
            return if (linked && now - since > QUARTER + 120) "they don't come to agree" else null
        }

        fun told() = phones.joinToString(" | ") { it.told() } + " minute ${now / 60}, linked $linked, still since ${stillSince?.div(60)}"
    }

    private fun drawn(seed: Int, acts: Int): List<Step> {
        val draw = Random(seed)
        val bag = Act.entries.flatMap { act -> List(act.weight) { act } }
        return List(acts) { Step(bag.random(draw), 1 + draw.nextInt(40), draw.nextInt(1_000)) }
    }

    private fun play(steps: List<Step>): String? {
        val life = Life()
        steps.forEachIndexed { i, step -> life.live(step)?.let { return "$it at $i, $step: ${life.told()}" } }
        return null
    }

    /** The life with fewer acts, until none can be left out. */
    private fun shortest(steps: List<Step>): List<Step> =
        steps.indices.reversed().map { i -> steps.filterIndexed { at, _ -> at != i } }.firstOrNull { play(it) != null }?.let(::shortest) ?: steps

    @Test
    fun `closed by Android or only out of reach the wearer sleeps the same`() {
        val failed = (1..2_000).filter { play(drawn(it, 80)) != null }
        assertNull(
            failed.firstOrNull()?.let { seed ->
                val steps = shortest(drawn(seed, 80))
                "${failed.size} lives: ${failed.take(12)}\nseed $seed: ${play(steps)}\n" + steps.joinToString("\n") { "  $it" }
            },
        )
    }

    private companion object {
        const val QUARTER = 15 * 60L
        const val LONGEST = 14 * 3_600L
    }
}
