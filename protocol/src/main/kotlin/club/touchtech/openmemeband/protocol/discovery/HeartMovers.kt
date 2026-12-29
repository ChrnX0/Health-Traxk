package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.PULLED_IN_SD
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Companion.WITHOUT_FIFTHS
import club.touchtech.openmemeband.protocol.discovery.PulseWithoutSteps.Companion.DAY_MIN
import java.time.LocalDate
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * What a faster or a calmer heart goes along with: a meeting, the messages of somebody, an app, a place, a song.
 *
 * Each moment of it is held against the same hours of other days without it, of work or off as its own and at most [REACH_DAYS] days away. Held against the
 * minutes right before it, whatever is done at an hour in which the pulse rises anyway would seem to raise it. And it is the pulse without what the steps add
 * ([PulseWithoutSteps]), for one walks to a meeting.
 *
 * A cold or a bad night raises the pulse of the whole day. So the hour before a moment is held against that hour of the other days too, and as much of what
 * set it apart as is usually still there later on ([stillThere]) isn't put down to the moment. What already rises in that hour because of what is about to
 * come is taken out with it: better to tell too little than what isn't there.
 *
 * The moments of one day are one number, for they go along with each other. What is left can still be luck, and a page holds many things, so all of them are
 * looked at together, those of a kind first as a whole ([TwoGroups.limits]).
 *
 * It can't tell what made the difference: a meeting comes with its people, its room and its coffee. [along] says what else was usually there.
 *
 * How it was chosen, and how often it is wrong on the days of real people: docs/motor-de-descobertas.md.
 */
public object HeartMovers {
    /** The smallest difference worth a word, in beats a minute. */
    public const val NOTICEABLE: Double = 3.0

    /** Days with it that are needed to tell anything of it. */
    public const val MIN_DAYS: Int = Habits.MIN_NIGHTS

    /** Other days that a moment needs to be held against them. */
    public const val MIN_OTHERS: Int = 5

    /** How far apart two days can be held against each other: as far back as anything counts as usual. */
    public const val REACH_DAYS: Int = PersonalRange.WINDOW_DAYS

    /** Days back worth looking at. */
    public const val WINDOW_DAYS: Int = Habits.WINDOW_DAYS

    /** A quarter of its minutes have to be read, but no fewer than the first of these and no more than the second. */
    private const val LEAST_MIN = 5
    private const val ENOUGH_MIN = 20

    /** Of the other days this much more is read to each side: the pulse of the hour, and not of what was done at that very minute. */
    private const val AROUND_MIN = 30

    /** After it the pulse takes this long to settle, so on the other days these minutes don't tell how it is without it either. */
    private const val AFTER_MIN = 30

    /** The hour before a moment, and how much of it has to be read. */
    private const val BEFORE_MIN = 60
    private const val LEAST_BEFORE_MIN = 10

    /** Of what sets that hour apart, how much is still there right after it, and in how many minutes it fades to a third. */
    private const val STILL_THERE = 0.85
    private const val FADES_MIN = 150.0

    /** A long moment is held against the other days hour by hour, for the pulse of a morning isn't that of an afternoon. */
    private const val PART_MIN = 60

    /** At this minute of the day hardly anybody is up. What goes on past it, as a stay of several days, is one moment more from there on. */
    private const val NEW_DAY_MIN = 4 * 60

    /** Less than one beat between two days says nothing. */
    private const val STEP = 1.0

    /** Something else is usually there with a thing when it is in this much of its moments, and in so much less of the same hours without it. */
    private const val USUALLY = 0.5

    /** The parts that [course] tells of: quarters of an hour. */
    private const val QUARTER_MIN = 15
    private const val MOST_QUARTERS = 12

    /** One time that it was there, or several without a pause between them. */
    public data class Moment(
        val span: Span,
        /** The average pulse in it, awake and without what the steps add. Null when too little of it was read. */
        val pulse: Double?,
        /** How far that is above what is usual at those hours or, negative, below. Null when too few other days tell. */
        val by: Double?,
        /** Where about nine in ten of those hours of the other days fall. Null while they are fewer than [PersonalRange.MIN_NIGHTS]. */
        val range: ClosedRange<Double>?,
        /** Whether it counts for what is told of all of them: it has [by], and its day isn't marked as unusual. */
        val counts: Boolean,
    ) {
        /** What the screens print of [range]. */
        public val whole: IntRange? get() = range?.integers()

        /** Where [pulse] falls, both as printed. */
        public val position: PersonalRange.Position? get() = if (pulse == null) null else whole?.position(pulse)
    }

    public data class Found(
        /** Whether the pulse is higher or lower with it, no different, or whether the days there are can't tell. */
        val answer: Answer,
        /** By how many beats a minute, from so many days. Null with fewer than [MIN_DAYS]. */
        val by: Estimate?,
        /** The days with a moment that counts. */
        val days: Int,
        /** The days on which it was read, but too few others tell how those hours are without it: it is there nearly always. */
        val alone: Int,
        /** Newest first. */
        val moments: List<Moment>,
    ) {
        /** Whether there is a difference to tell. */
        public val told: Boolean get() = answer == Answer.HIGHER || answer == Answer.LOWER

        /** Whether this difference may be due to an [other] thing that was there too. It isn't when that one makes none of its own, or the opposite one. */
        public fun mayBeDueTo(other: Found): Boolean = told && (other.answer == Answer.UNKNOWN || other.answer == answer)
    }

    /** How the pulse goes from an hour before to an hour after, by how far it is above what is usual at that hour. A part that too few days tell of is null. */
    public data class Course(
        /** Each quarter of the hour before. */
        val before: List<Estimate?>,
        /** From its beginning to its end, in equal parts of about a quarter of an hour, or longer ones where that would be too many. */
        val during: List<Estimate?>,
        /** Each quarter of the hour after. */
        val after: List<Estimate?>,
        /** How long the middle one of the moments is, in minutes. */
        val minutes: Int,
    )

    /**
     * What each of the [things] goes along with, by the moments that it was there in. They are all that is told on one page, and those of a [group], such as
     * the apps, are first looked at as a whole. The [unusual] days, as days since 1970, count neither with nor without it.
     */
    public fun <K> of(
        pulse: PulseWithoutSteps, things: Map<K, List<Span>>, unusual: Set<Long>, calendar: WorkCalendar, group: (K) -> Any?,
    ): Map<K, Found> {
        val days = Days(pulse, unusual, calendar)
        val compared = things.mapValues { (_, moments) -> days.compare(moments) }
        val groups = things.keys.groupBy(group).values.toList()
        val limits = TwoGroups.limits(groups.map { keys -> keys.mapNotNull { compared.getValue(it).byLuck } })
        val limitOf = groups.zip(limits).flatMap { (keys, limit) -> keys.map { it to limit } }.toMap()
        return compared.mapValues { (key, by) -> by.told(limitOf.getValue(key)) }
    }

    /** How the pulse goes along the [moments] of one thing. */
    public fun course(pulse: PulseWithoutSteps, moments: List<Span>, unusual: Set<Long>, calendar: WorkCalendar): Course =
        Days(pulse, unusual, calendar).course(moments)

    /**
     * What else is usually there with [one], the most often first, with the share of its moments that it was in. Any of it could be what makes the difference.
     * What is there nearly as often at those hours of the other days can't be, for it is on both sides.
     */
    public fun <K> along(pulse: PulseWithoutSteps, things: Map<K, List<Span>>, one: K, unusual: Set<Long>, calendar: WorkCalendar): List<Pair<K, Double>> =
        Days(pulse, unusual, calendar).along(things, one)

    /** How much of what set the hour before a moment apart is still there, on average, in the [minutes] that begin [after] minutes into it. */
    private fun stillThere(after: Int, minutes: Int): Double =
        STILL_THERE * FADES_MIN / minutes * (exp(-after / FADES_MIN) - exp(-(after + minutes) / FADES_MIN))

    /** Minutes of the pulse, by their place in it. */
    private class Stretch(val from: Int, val until: Int, val span: Span) {
        val length: Int get() = until - from
    }

    /** Whether something that was there in these stretches, which are in order, was there for enough of [one], or for as many minutes [later]. */
    private fun List<Stretch>.with(one: Stretch, later: Int = 0): Boolean {
        val from = one.from + later
        val until = one.until + later
        var shared = 0
        var next = binarySearchBy(from + 1) { it.until }.let { if (it < 0) -it - 1 else it }
        while (next < size && this[next].from < until) shared += minOf(until, this[next].until) - maxOf(from, this[next++].from)
        return shared > 0 && shared >= minOf(LEAST_MIN, one.length / 2)
    }

    /** The average [pulse] of any stretch in one step. */
    private class Averages(private val pulse: PulseWithoutSteps) {
        private val minutes = pulse.minutes
        private val sums = DoubleArray(minutes.size + 1)
        private val counts = IntArray(minutes.size + 1)

        /** Of the minutes of a stretch, but for what was read in the [left] ones or in the [after] minutes that follow them. */
        fun outside(left: List<Stretch>, after: Int): Averages = fill(left, after) { i, _ -> i }

        /**
         * Of what was read in a stretch, each reading by how many minutes it stands for, but for what was read in the [left] ones. One of right before a moment
         * stands for its first minutes too, and tells nothing of it: with a reading every half hour, half of what a message did would be lost in them.
         */
        fun readIn(left: List<Stretch> = emptyList()): Averages = fill(left, 0) { _, read -> read }

        private inline fun fill(left: List<Stretch>, after: Int, place: (Int, Int) -> Int): Averages {
            val out = BooleanArray(minutes.size)
            for (one in left) out.fill(true, one.from, minOf(out.size, one.until + after))
            sums.fill(0.0)
            counts.fill(0)
            for (i in minutes.indices) {
                val read = pulse.readIn?.get(i) ?: i
                if (minutes[i].isNaN() || out[read]) continue
                val at = place(i, read)
                sums[at + 1] += minutes[i].toDouble()
                counts[at + 1]++
            }
            for (i in minutes.indices) {
                sums[i + 1] += sums[i]
                counts[i + 1] += counts[i]
            }
            return this
        }

        fun count(from: Int, until: Int): Int = counts[until.coerceIn(0, minutes.size)] - counts[from.coerceIn(0, minutes.size)]

        /** NaN with fewer than [least] minutes. */
        fun of(from: Int, until: Int, least: Int): Double {
            val count = count(from, until)
            return if (count < least) Double.NaN else (sums[until.coerceIn(0, minutes.size)] - sums[from.coerceIn(0, minutes.size)]) / count
        }
    }

    /** The days that one is held against, and whether it counts itself. */
    private class Alike(val others: IntArray, val counts: Boolean)

    /** A moment held against its other days: [apart] is how far it is above them, and [left] how far each of [others] is from the middle of them. */
    private class Held(val moment: Moment, val from: Int, val day: Int, val minutes: Int, val apart: Double, val others: IntArray, val left: DoubleArray)

    private class Compared(val by: Double?, val luck: Luck?, val days: Int, val alone: Int, val moments: List<Moment>) {
        val byLuck: Double? = if (by == null) null else luck?.brings(by)

        fun estimate(): Estimate? = if (by == null || luck == null) null else Estimate(by, by - luck.margin, by + luck.margin, days)

        fun told(limit: Double): Found {
            val by = estimate()
            val answer = when {
                by == null || byLuck == null -> Answer.UNKNOWN
                by.low > -NOTICEABLE && by.high < NOTICEABLE -> Answer.ALIKE
                byLuck > limit || by.value in -NOTICEABLE..NOTICEABLE -> Answer.UNKNOWN
                by.value > 0 -> Answer.HIGHER
                else -> Answer.LOWER
            }
            return Found(answer, by, days, alone, moments)
        }
    }

    private class Days(private val pulse: PulseWithoutSteps, private val unusual: Set<Long>, private val calendar: WorkCalendar) {
        private val firstDay = (pulse.first / DAY_MIN).toLong()
        private val size = pulse.minutes.size / DAY_MIN
        private val all = Averages(pulse).readIn()

        /** Filled anew for each thing. */
        private val without = Averages(pulse)
        private val read = BooleanArray(size) { all.count(it * DAY_MIN, (it + 1) * DAY_MIN) > 0 }
        private val works = BooleanArray(size) { calendar.works(LocalDate.ofEpochDay(firstDay + it)) }
        private val alike = arrayOfNulls<Alike>(size)

        fun compare(moments: List<Span>): Compared {
            val ones = stretches(moments)
            without.outside(ones, AFTER_MIN)
            return compare(ones, all, before = true)
        }

        fun course(moments: List<Span>): Course {
            val ones = stretches(moments)
            without.outside(ones, AFTER_MIN)
            // The hour after one moment may be the hour before the next.
            val own = Averages(pulse).readIn(ones)
            val minutes = if (ones.isEmpty()) 0 else ones.map { it.length }.sorted()[ones.size / 2]
            fun quarters(from: (Stretch) -> Int) = List(BEFORE_MIN / QUARTER_MIN) { i ->
                compare(ones.map { Stretch(from(it) + i * QUARTER_MIN, from(it) + (i + 1) * QUARTER_MIN, it.span) }, own, before = false).estimate()
            }
            val parts = ((minutes + QUARTER_MIN / 2) / QUARTER_MIN).coerceIn(1, MOST_QUARTERS)
            return Course(
                quarters { it.from - BEFORE_MIN },
                List(parts) { i -> compare(ones.map { Stretch(it.from + it.length * i / parts, it.from + it.length * (i + 1) / parts, it.span) }, all, before = false).estimate() },
                quarters { it.until },
                minutes,
            )
        }

        fun <K> along(things: Map<K, List<Span>>, one: K): List<Pair<K, Double>> {
            val ones = stretches(things.getValue(one))
            without.outside(ones, AFTER_MIN)
            val told = ones.map { it to hold(it, all, before = true) }.filter { (_, held) -> held.moment.counts }
            if (told.isEmpty()) return emptyList()
            return things.entries.filter { it.key != one }.mapNotNull { (key, moments) ->
                val there = stretches(moments)
                val share = told.count { (at, _) -> there.with(at) }.toDouble() / told.size
                if (share < USUALLY) return@mapNotNull null
                val otherwise = told.map { (at, held) -> held.others.count { there.with(at, (it - held.day) * DAY_MIN) }.toDouble() / held.others.size }.average()
                (key to share).takeIf { share - otherwise >= USUALLY }
            }.sortedByDescending { it.second }
        }

        /** The [moments] by their minutes, in order, with those that touch as one and without what is outside of all that was read. */
        private fun stretches(moments: List<Span>): List<Stretch> {
            val clock = LocalMinutes(pulse.zone)
            val ones = ArrayList<Stretch>()
            for (span in moments.sortedBy { it.start }) {
                val from = (clock.of(span.start) - pulse.first).coerceAtLeast(0)
                val until = (clock.after(span.end) - pulse.first).coerceAtMost(pulse.minutes.size)
                if (until <= from) continue
                val last = ones.lastOrNull()
                if (last == null || from > last.until) ones += Stretch(from, until, span)
                else if (until > last.until) ones[ones.size - 1] = Stretch(last.from, until, Span(last.span.start, maxOf(last.span.end, span.end)))
            }
            return ones.flatMap(::byNight)
        }

        /** What goes on past [NEW_DAY_MIN], as one for each day. */
        private fun byNight(one: Stretch): List<Stretch> {
            val cuts = generateSequence(Math.floorDiv(one.from - NEW_DAY_MIN, DAY_MIN) * DAY_MIN + DAY_MIN + NEW_DAY_MIN) { it + DAY_MIN }.takeWhile { it < one.until }.toList()
            if (cuts.isEmpty()) return listOf(one)
            return (listOf(one.from) + cuts + one.until).zipWithNext { from, until ->
                Stretch(from, until, Span(one.span.start + (from - one.from) * 60L, if (until == one.until) one.span.end else one.span.start + (until - one.from) * 60L))
            }
        }

        private fun alike(day: Int): Alike = alike[day] ?: run {
            val near = (maxOf(0, day - REACH_DAYS)..minOf(size - 1, day + REACH_DAYS)).filter { read[it] }
            val ordinary = PersonalRange.ordinaryDays(near.mapTo(HashSet()) { firstDay + it }, unusual)
            Alike(near.filter { it != day && works[it] == works[day] && firstDay + it in ordinary }.toIntArray(), firstDay + day in ordinary).also { alike[day] = it }
        }

        /** All the moments of one thing. What is read of each comes from [own], and with [before] the hour before it counts. */
        private fun compare(ones: List<Stretch>, own: Averages, before: Boolean): Compared {
            val held = ones.map { hold(it, own, before) }
            val moments = held.map { it.moment }.asReversed()
            val counted = held.filter { it.moment.counts }.groupBy { it.day }.values.toList()
            val alone = held.filter { it.moment.pulse != null && it.moment.by == null }.mapTo(HashSet()) { it.day }.size
            val days = counted.size
            if (days < MIN_DAYS) return Compared(null, null, days, alone, moments)
            val each = DoubleArray(days) { day -> counted[day].let { of -> of.sumOf { it.minutes * it.apart } / of.sumOf { it.minutes } } }
            // How often each of the other days was asked, by its hours: what is odd about one of them is in every moment that was held against it.
            val lengths = ones.map { it.length }.sorted()
            val hours = maxOf(60, (lengths[(lengths.size - 1) / 2] + lengths[lengths.size / 2]) / 2 + 2 * AROUND_MIN)
            val pulls = HashMap<Int, Double>()
            for (of in counted) {
                val minutes = of.sumOf { it.minutes }.toDouble()
                for (one in of) for (other in one.others) pulls.merge(other * DAY_MIN + one.from % DAY_MIN / hours, one.minutes / minutes / days / one.others.size, Double::plus)
            }
            val asked = pulls.keys.mapTo(HashSet()) { it / DAY_MIN }.size
            val apart = counted.flatten().map { spread(it.left).pow(2) }.average()
            val ours = (WITHOUT_FIFTHS * spread(each)).pow(2) / days
            val theirs = WITHOUT_FIFTHS * WITHOUT_FIFTHS * apart * pulls.values.sumOf { it * it }
            // Pulling the outer tenths in takes one more from the few.
            val free = (ours + theirs).pow(2) / (ours * ours / (days - 2) + theirs * theirs / (asked - 1))
            return Compared(trimmedMean(each), Luck(sqrt(ours + theirs), free), days, alone, moments)
        }

        private fun hold(one: Stretch, own: Averages, before: Boolean): Held {
            val day = Math.floorDiv(one.from, DAY_MIN)
            val alike = if (day in 0 until size) alike(day) else Alike(IntArray(0), false)
            val others = alike.others
            fun minutes(i: Int) = (others[i] - day) * DAY_MIN
            // How the hour before was on each of the other days, and on this one, beside the middle of them.
            val hours = DoubleArray(others.size) { if (before) without.of(one.from - BEFORE_MIN + minutes(it), one.from + minutes(it), LEAST_BEFORE_MIN) else Double.NaN }
            val middleHour = middle(hours)
            fun besideIt(hour: Double) = (hour - middleHour).let { if (it.isNaN()) 0.0 else it }
            val ahead = if (before) besideIt(without.of(one.from - BEFORE_MIN, one.from, LEAST_BEFORE_MIN)) else 0.0

            val parts = maxOf(1, (one.length + PART_MIN / 2) / PART_MIN)
            var minutes = 0
            var read = 0.0
            var readMinutes = 0
            var apart = 0.0
            val left = DoubleArray(others.size)
            val exact = DoubleArray(others.size)
            val known = IntArray(others.size)
            for (part in 0 until parts) {
                val from = one.from + one.length * part / parts
                val until = one.from + one.length * (part + 1) / parts
                val least = ((until - from) / 4).coerceIn(LEAST_MIN, ENOUGH_MIN)
                val count = own.count(from, until)
                if (count < least) continue
                val pulse = own.of(from, until, least)
                read += count * pulse
                readMinutes += count
                val still = stillThere(from - one.from, until - from)
                // A day that had it at these very minutes too, or that wasn't read then, doesn't tell how they are without it.
                val same = DoubleArray(others.size) { without.of(from + minutes(it), until + minutes(it), least) - still * besideIt(hours[it]) }
                val around = DoubleArray(others.size) {
                    if (same[it].isNaN()) Double.NaN else without.of(from - AROUND_MIN + minutes(it), until + AROUND_MIN + minutes(it), least) - still * besideIt(hours[it])
                }
                val middle = middle(around)
                if (middle.isNaN()) continue
                minutes += count
                apart += count * (pulse - still * ahead - middle)
                for (i in others.indices) if (!same[i].isNaN()) {
                    left[i] += count * (around[i] - middle)
                    // One moment has only its own minutes, and moves more from day to day than those around it do together.
                    exact[i] += count * (same[i] - middle)
                    known[i] += count
                }
            }
            // A day that was read in less than half of it says little of the whole.
            val told = others.indices.filter { known[it] > 0 && known[it] * 2 >= minutes }
            val pulse = if (readMinutes == 0) null else read / readMinutes
            val by = if (told.size < MIN_OTHERS) null else apart / minutes
            val range = if (by == null || pulse == null) null else PersonalRange.rangeOf(told.map { pulse - by + exact[it] / known[it] }, STEP)
            return Held(
                Moment(one.span, pulse, by, range, by != null && alike.counts), one.from, day, minutes, by ?: 0.0,
                IntArray(told.size) { others[told[it]] }, DoubleArray(told.size) { left[told[it]] / known[told[it]] },
            )
        }

        /** The middle of those that are known, NaN with too few of them. */
        private fun middle(values: DoubleArray): Double {
            var count = 0
            val known = DoubleArray(values.size)
            for (value in values) if (!value.isNaN()) known[count++] = value
            return if (count < MIN_OTHERS) Double.NaN else trimmedMean(known.copyOf(count))
        }

        /** How far apart the [values] are. As in [PersonalRange], the outer tenths are pulled in, so that a few odd ones don't hide the rest. */
        private fun spread(values: DoubleArray): Double {
            val sorted = values.sortedArray()
            val floor = quantile(sorted, 0.1)
            val ceiling = quantile(sorted, 0.9)
            var mean = 0.0
            for (value in sorted) mean += value.coerceIn(floor, ceiling) / sorted.size
            var sum = 0.0
            for (value in sorted) sum += (value.coerceIn(floor, ceiling) - mean).pow(2)
            return maxOf(STEP, sqrt(sum / (sorted.size - 1)) / PULLED_IN_SD)
        }
    }
}
