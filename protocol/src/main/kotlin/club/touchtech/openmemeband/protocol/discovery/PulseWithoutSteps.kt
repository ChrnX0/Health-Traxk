package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.HeartRates
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp

/**
 * The pulse of each minute awake, less what the steps add to it: what is left moves with what one lives through, and not with how much one walks.
 *
 * Steps raise the pulse at once, and a little for the better part of an hour after them. How much of each is learned from the minutes of this person, each
 * against the others of the same half hour of the clock. A minute in which the steps weigh [MOST_ADDED] beats or more doesn't count, for there the least
 * error in what they add would pass for something else.
 *
 * [PulseQuarters.still] leaves out the minutes after each step instead, and two thirds of the time awake with them: right for a whole day, but of what lasts
 * twenty minutes nothing would be left. How both were chosen, on 2,960 days of 47 people: docs/motor-de-descobertas.md.
 */
public class PulseWithoutSteps private constructor(
    /** The first of [minutes], counted from 1970 on the clock of the [zone]. It is the first of its day. */
    internal val first: Int,
    /** Whole days of them, NaN where nothing was read or it doesn't count. */
    internal val minutes: FloatArray,
    /** The one of [minutes] in which each was read, or null where that is itself throughout: with readings further apart each stands for those around it. */
    internal val readIn: IntArray?,
    internal val zone: ZoneId,
    /** The beats a minute that 100 steps a minute add at once, and those that they add when kept up. */
    internal val atOnce: Double,
    internal val keptUp: Double,
    /**
     * How many minutes lie between one reading and the next, on the middle one of the last [LATELY_DAYS] days that were read. The seldomer they are, the more
     * days it takes to tell a small difference. 0 where nothing was read.
     */
    public val every: Int,
) {
    /** The minutes that count. */
    public val size: Int get() = minutes.count { !it.isNaN() }

    /** What each half hour of the clock has in common, and how the pulse goes along with the two memories of the steps in it. */
    private class Learning {
        private val count = IntArray(HALF_HOURS)
        private val quicks = DoubleArray(HALF_HOURS)
        private val slows = DoubleArray(HALF_HOURS)
        private val pulses = DoubleArray(HALF_HOURS)
        private var quickQuick = USUAL_DAYS * QUICK_A_DAY
        private var slowSlow = USUAL_DAYS * SLOW_A_DAY
        private var quickSlow = USUAL_DAYS * BOTH_A_DAY
        private var quickPulse = USUAL_DAYS * (QUICK_A_DAY * USUAL_AT_ONCE + BOTH_A_DAY * USUAL_KEPT_UP)
        private var slowPulse = USUAL_DAYS * (BOTH_A_DAY * USUAL_AT_ONCE + SLOW_A_DAY * USUAL_KEPT_UP)

        fun add(minute: Int, quick: Double, slow: Double, pulse: Double) {
            val slot = minute % DAY_MIN / 30
            count[slot]++
            quicks[slot] += quick
            slows[slot] += slow
            pulses[slot] += pulse
            quickQuick += quick * quick
            slowSlow += slow * slow
            quickSlow += quick * slow
            quickPulse += quick * pulse
            slowPulse += slow * pulse
        }

        /** The two weights that leave the least of the pulse unexplained. Steps never lower it, so neither is less than zero. */
        fun weights(): Pair<Double, Double> {
            for (slot in 0 until HALF_HOURS) {
                val n = count[slot].takeIf { it > 0 } ?: continue
                quickQuick -= quicks[slot] * quicks[slot] / n
                slowSlow -= slows[slot] * slows[slot] / n
                quickSlow -= quicks[slot] * slows[slot] / n
                quickPulse -= quicks[slot] * pulses[slot] / n
                slowPulse -= slows[slot] * pulses[slot] / n
            }
            val apart = quickQuick * slowSlow - quickSlow * quickSlow
            val quick = (quickPulse * slowSlow - slowPulse * quickSlow) / apart
            val slow = (slowPulse * quickQuick - quickPulse * quickSlow) / apart
            if (quick >= 0 && slow >= 0) return quick to slow
            val quickAlone = (quickPulse / quickQuick).coerceAtLeast(0.0)
            val slowAlone = (slowPulse / slowSlow).coerceAtLeast(0.0)
            return if (quickAlone * quickPulse >= slowAlone * slowPulse) quickAlone to 0.0 else 0.0 to slowAlone
        }
    }

    public companion object {
        internal const val DAY_MIN = 24 * 60
        private const val HALF_HOURS = 48

        /** How long, in minutes, each of the two memories of the steps takes to fade to a third. */
        private const val QUICK_MIN = 2.0
        private const val SLOW_MIN = 45.0

        /** Beyond a brisk walk more steps a minute raise the pulse no further. */
        private const val MOST_STEPS = 130

        /** Beats a minute. */
        private const val MOST_ADDED = 8.0

        /**
         * What the steps of most people add. It counts as much as [USUAL_DAYS] of the days of this one, for the first days alone say little of it: after
         * three of them what is left of the steps was 1.3 beats with it and 2.2 without, and after fourteen 0.6 and 1.0.
         */
        private const val USUAL_AT_ONCE = 30.0
        private const val USUAL_KEPT_UP = 31.0
        private const val USUAL_DAYS = 3

        /** How much a common day tells of each of the two, and of both together. */
        private const val QUICK_A_DAY = 17.94
        private const val SLOW_A_DAY = 3.25
        private const val BOTH_A_DAY = 3.72

        /** The band can be set to read the pulse this seldom. */
        private const val MOST_APART = 30

        /** The days that tell how often it is read by now. */
        private const val LATELY_DAYS = 14

        /**
         * Of the [rates], up to one a minute, and the [steps] of each minute that had any, by when it began and oldest first. Neither the [sleeps] nor the
         * [workouts], with the [PulseQuarters.RESTED_MIN] minutes after them, count.
         */
        public fun of(rates: HeartRates, steps: List<Pair<Long, Int>>, sleeps: List<Span>, workouts: List<Span>, zone: ZoneId): PulseWithoutSteps {
            if (rates.size == 0) return PulseWithoutSteps(0, FloatArray(0), null, zone, USUAL_AT_ONCE, USUAL_KEPT_UP, 0)
            val clock = LocalMinutes(zone)
            val first = clock.of(rates.times.first()) / DAY_MIN * DAY_MIN
            val minutes = FloatArray((clock.of(rates.times.last()) / DAY_MIN + 1) * DAY_MIN - first) { Float.NaN }
            for (i in 0 until rates.size) minutes[clock.of(rates.times[i]) - first] = rates.bpm[i].toFloat()
            fun leaveOut() = (sleeps + workouts.map { Span(it.start, it.end + PulseQuarters.RESTED_MIN * 60) }).forEach { out ->
                val from = (clock.of(out.start) - first).coerceIn(0, minutes.size)
                minutes.fill(Float.NaN, from, (clock.after(out.end) - first).coerceIn(from, minutes.size))
            }
            leaveOut()
            val apart = apart(minutes)
            val readIn = readIn(minutes, apart)
            val walked = FloatArray(minutes.size)
            for ((time, count) in steps) {
                val at = clock.of(time) - first
                if (at in walked.indices) walked[at] = minOf(count, MOST_STEPS) / 100f
            }
            val learning = Learning()
            remembering(walked) { i, quick, slow -> if (!minutes[i].isNaN()) learning.add(i, quick, slow, minutes[i].toDouble()) }
            val (atOnce, keptUp) = learning.weights()
            remembering(walked) { i, quick, slow ->
                val added = atOnce * quick + keptUp * slow
                minutes[i] = if (added < MOST_ADDED) (minutes[i] - added).toFloat() else Float.NaN
            }
            if (readIn != null) {
                for (i in minutes.indices) minutes[i] = minutes[readIn[i]]
                leaveOut()
            }
            val lately = apart.filter { it > 0 }.takeLast(LATELY_DAYS).sorted()
            return PulseWithoutSteps(first, minutes, readIn, zone, atOnce, keptUp, if (lately.isEmpty()) 0 else lately[lately.size / 2])
        }

        /** How many minutes usually lie between one of the [minutes] that were read and the next, by the day: it may be changed at any time. */
        private fun apart(minutes: FloatArray): IntArray = IntArray(minutes.size / DAY_MIN) { day ->
            // How often each number of minutes lies between them.
            val gaps = IntArray(MOST_APART + 1)
            var last = -1
            for (i in day * DAY_MIN until (day + 1) * DAY_MIN) if (!minutes[i].isNaN()) {
                if (last >= 0) gaps[minOf(i - last, MOST_APART)]++
                last = i
            }
            var apart = 0
            var counted = 0
            while (counted < (gaps.sum() + 1) / 2) counted += gaps[++apart]
            apart
        }

        /**
         * With readings further [apart] each stands for the minutes around it, up to halfway to where the next ones would be: which of the [minutes] that is for
         * each of them, itself where none is near. Null where there is one a minute.
         */
        private fun readIn(minutes: FloatArray, apart: IntArray): IntArray? {
            var readIn: IntArray? = null
            for ((day, gap) in apart.withIndex()) {
                if (gap <= 1) continue
                val from = day * DAY_MIN
                val of = readIn ?: IntArray(minutes.size) { it }.also { readIn = it }
                for (at in from until from + DAY_MIN) if (!minutes[at].isNaN()) {
                    // One taken by hand in between has only the minutes that it is the nearest of.
                    for (i in maxOf(0, at - (gap - 1) / 2)..minOf(minutes.size - 1, at + gap / 2)) if (minutes[i].isNaN() && (of[i] == i || at - i < i - of[i])) of[i] = at
                }
            }
            return readIn
        }

        /** Goes through the minutes with what is left in each of the steps [walked] until then, by the memory that fades soon and by the other one. */
        private inline fun remembering(walked: FloatArray, minute: (Int, Double, Double) -> Unit) {
            val soon = 1 - exp(-1 / QUICK_MIN)
            val late = 1 - exp(-1 / SLOW_MIN)
            var quick = 0.0
            var slow = 0.0
            for (i in walked.indices) {
                quick += soon * (walked[i] - quick)
                slow += late * (walked[i] - slow)
                minute(i, quick, slow)
            }
        }
    }
}

/** Minutes since 1970 on the clock of a [zone]. They are asked for one after the other, so the offset is only looked up again where it changes. */
internal class LocalMinutes(private val zone: ZoneId) {
    private var since = 0L
    private var before = 0L
    private var offset = 0

    /** The minute that has the second [time]. */
    fun of(time: Long): Int {
        if (time < since || time >= before) {
            val at = Instant.ofEpochSecond(time)
            offset = zone.rules.getOffset(at).totalSeconds
            since = zone.rules.previousTransition(at.plusSeconds(1))?.toEpochSecond() ?: Long.MIN_VALUE
            before = zone.rules.nextTransition(at)?.toEpochSecond() ?: Long.MAX_VALUE
        }
        return Math.floorDiv(time + offset, 60L).toInt()
    }

    /** The first minute that has nothing of what ends at the second [time]. */
    fun after(time: Long): Int = of(time - 1) + 1
}
