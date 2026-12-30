package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords
import club.touchtech.openmemeband.protocol.ask.AskData.Workout
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.discovery.quantile
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What a workout has of [figure]: minutes, metres, kilocalories, beats a minute, points or, for the pace, seconds for each kilometre. Null where nobody measured it. */
internal fun Workout.figure(figure: Figure): Double? = when (figure) {
    Figure.TIME -> seconds / 60.0
    Figure.DISTANCE, Figure.LENGTH -> metres
    Figure.ENERGY -> kcal
    Figure.PACE -> pace
    Figure.HEART -> heart
    Figure.PEAK -> peak
    Figure.CLIMB -> climb
    Figure.LOAD -> load
}

/** [value] of it as the pages write it, in tenths of a kilometre and in whole minutes: see [WorkoutRecords.Kind]. */
internal fun Figure.written(value: Double): Double = when (this) {
    Figure.DISTANCE, Figure.LENGTH -> floor((value + 50) / 100) * 100
    // Sixty seconds that were added up in thirds of a minute are a whole one.
    Figure.TIME -> floor(value + 1e-6)
    else -> value.roundToLong().toDouble()
}

/** How much a workout counts in an average of [figure]: a pace by the way that was gone at it, and a pulse by the time. */
private fun Workout.weight(figure: Figure): Double = when (figure) {
    Figure.PACE -> metres ?: 0.0
    Figure.HEART -> seconds.toDouble()
    else -> 1.0
}

/** Figures of which several workouts have more than one. */
internal val Figure.adds: Boolean get() = this != Figure.PACE && this != Figure.HEART && this != Figure.PEAK

/** What they come to together: the sum of what adds up, the average of a pulse or a pace, and the highest peak. How many there are without a [figure]. Null where none has it. */
internal fun List<Workout>.figure(figure: Figure?): Double? {
    if (figure == null) return size.toDouble()
    val known = mapNotNull { workout -> workout.figure(figure)?.let { workout to it } }
    return when {
        known.isEmpty() -> null
        figure.adds -> known.sumOf { it.second }
        figure == Figure.PEAK -> known.maxOf { it.second }
        else -> average(figure)
    }
}

/** How much their day counts in an average of days, so that it is the same as that of the workouts. */
internal fun List<Workout>.weight(figure: Figure?): Double = if (figure == null) 1.0 else filter { it.figure(figure) != null }.sumOf { it.weight(figure) }.takeIf { !figure.adds && figure != Figure.PEAK } ?: 1.0

/** What one of them has on average. */
private fun List<Workout>.average(figure: Figure): Double? {
    val known = mapNotNull { workout -> workout.figure(figure)?.let { workout to it } }.ifEmpty { return null }
    val weights = known.sumOf { (workout, _) -> workout.weight(figure) }
    return if (weights > 0) known.sumOf { (workout, value) -> value * workout.weight(figure) } / weights else known.map { it.second }.average()
}

/** The one in the middle of those that have [figure]: one long workout doesn't pull it, as it pulls an average. */
private fun List<Workout>.median(figure: Figure): Double? {
    val known = mapNotNull { it.figure(figure) }.ifEmpty { return null }
    return quantile(known.toDoubleArray().apply { sort() }, 0.5)
}

/** Answers what is asked of workouts one by one, sport by sport, or of all of them. What is asked of the days that have them is of [OfDays], as for any number. */
internal class OfWorkouts(private val history: History, private val days: OfDays) {
    private val data = history.data
    private val today = history.today

    /** The workouts that a question is about, newest first, from the days [first] to [last]. */
    private class Some(val first: Long, val last: Long, val all: List<Workout>, val cut: Boolean)

    /** Null where [asked] is about the days. */
    fun answer(asked: Question): Answer? {
        val about = asked.about as? About.Workouts ?: return null
        // "Mais de dois treinos" is what a day has, and "mais de 10 km" what one of them has.
        if ((asked.limit as? Limit.Value)?.let { it.figure == null } == true) return null
        // The longest run went the furthest, but nobody says how far they went at yoga.
        val q = if (about.figure == Figure.LENGTH) asked.copy(about = about.copy(figure = length(about.sport))) else asked
        val figure = (q.about as About.Workouts).figure
        return when (q.want) {
            Want.AMOUNT, Want.TOTAL -> amount(q, figure)
            Want.AVERAGE, Want.MEDIAN -> if (figure == null || q.by != null) null else average(q, figure)
            Want.HOW -> if (figure == Figure.PEAK || q.span != null && figure == null) amount(q, figure) else if (figure == null) null else average(q, figure)
            Want.MOST, Want.LEAST, Want.BEST, Want.WORST -> if (q.by == Grain.SPORT) bySport(q, figure, about.figure == Figure.LENGTH) else if (q.by == null || q.by == Grain.WORKOUT) ranked(q, figure) else null
            Want.EACH -> if (q.by == Grain.SPORT) bySport(q, figure, about.figure == Figure.LENGTH) else if (q.by == Grain.WORKOUT) each(q, figure) else null
            Want.LAST, Want.FIRST -> whenever(q, figure)
            Want.GROUPS -> (q.beside as? Which.Part)?.let { byPart(q, figure) }
            Want.AGAINST -> (q.other as? About.Workouts)?.let { rivals(q, about, it) }
            else -> null
        }
    }

    /** What makes a workout of [sport] a long one: the way, where most of them have one. */
    private fun length(sport: String?): Figure = data.workouts.filter { it.isOf(sport) }.let { all ->
        if (sport != null && 2 * all.count { it.metres != null } > all.size) Figure.DISTANCE else Figure.TIME
    }

    private fun some(q: Question, sport: String? = (q.about as About.Workouts).sport, back: Long? = null): Some? {
        val begun = data.begun ?: return null
        val (first, last) = days.span(q, back)
        val from = maxOf(begun, first ?: begun)
        if (from > last) return Some(first ?: last, last, emptyList(), cut = true)
        val track = history.workouts(About.Workouts(sport))
        val tests = q.only.filter { it !is Which.Part }.map { history.test(it, track, from, last) }
        val all = history.workouts(sport, q.only.part, q.limit as? Limit.Value).filter { workout -> workout.day in from..last && tests.all { it(workout.day) == true } }
        return Some(from, last, all.sortedByDescending { it.start }, cut = first != null && first < begun)
    }

    /** Those of a year say how somebody trains now. Who did less than a few of them in it has all there are. */
    private fun recent(q: Question, sport: String? = (q.about as About.Workouts).sport): Some? {
        if (q.span != null) return some(q, sport)
        return some(q, sport, OfDays.YEAR)?.takeIf { it.all.size >= FEW } ?: some(q, sport)
    }

    /** Nothing to answer with, but for when the last such workout was and, of the time that was asked about, which one came the closest. */
    private fun nothing(q: Question, why: Said.Nothing.Why = Said.Nothing.Why.NONE): Answer {
        val sport = (q.about as About.Workouts).sport
        val limit = q.limit as? Limit.Value
        val until = q.span?.last?.toEpochDay() ?: today
        val figure = limit?.figure
        fun last(of: List<Workout>) = (of.filter { it.day <= until }.ifEmpty { of }).maxByOrNull { it.start }
        val newest = last(history.workouts(sport, limit = limit)) ?: last(history.workouts(sport)) ?: return Answer(q, Said.Nothing(Said.Nothing.Why.NEVER))
        val closest = if (figure == null) null else some(q.copy(limit = null))?.all?.filter { it.figure(figure) != null }?.minByOrNull { workout ->
            val value = figure.written(workout.figure(figure)!!)
            if (limit.than == Limit.Than.BETWEEN) maxOf(limit.value - value, value - limit.to!!) else if (limit.rises) -value else value
        }
        val unknown = why == Said.Nothing.Why.NONE && until < data.begun!!
        return Answer(q, Said.Nothing(if (unknown) Said.Nothing.Why.NOT_THEN else why, row(newest, figure), closest = closest?.let { row(it, figure) }))
    }

    private fun row(workout: Workout, figure: Figure?): Row =
        Row(workout.day, workout.day, sport = workout.sport, workout = workout.start, amount = Amount(figure?.let(workout::figure) ?: workout.figure(Figure.TIME)!!))

    /** An answer that stands on the workouts [of] some, of which those have the [figure]. */
    private fun told(q: Question, some: Some, said: Said, figure: Figure?, of: List<Workout> = some.all, by: Grain? = q.by): Answer {
        val known = if (figure == null) of else of.filter { it.figure(figure) != null }
        val track = history.workouts((q.about as About.Workouts).copy(figure = figure))
        val byDay = of.groupBy { it.day }
        val there = byDay.toSortedMap().mapNotNull { (day, its) -> its.figure(figure)?.let { Day(day, it, weight = its.weight(figure)) } }
        // A day without one has none of it, but no pace of nothing.
        val all = if (track.none) there.associateBy { it.day }.let { known -> (some.first..some.last).map { known[it] ?: Day(it, 0.0) } } else there
        return Answer(
            days.told(q, some.first, some.last, by), said, Basis(some.first, some.last, known.size, of.size, cut = some.cut, open = some.last == today),
            if (known.size > 1) days.points(track, all, some.first, some.last) else emptyList(), known.map { it.start },
        )
    }

    // ---------------------------------------------------------------- All of them together

    private fun amount(q: Question, figure: Figure?): Answer {
        val some = some(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val lately = some.all.filter { it.day > today - FourWeeks.DAYS }.takeIf { q.span == null && it.size < some.all.size }
        if (figure == null) {
            val said = Said.Trained(some.all.size, some.all.figure(Figure.TIME)!!, some.all.figure(Figure.DISTANCE), some.all.figure(Figure.ENERGY), lately?.size)
            return told(q, some, said, null)
        }
        val value = some.all.figure(figure) ?: return nothing(q, Said.Nothing.Why.NOT_OF_IT)
        val highest = if (figure == Figure.PEAK) some.all.first { it.peak == value } else null
        val how = if (highest != null) Said.How.HIGHEST else if (figure.adds) Said.How.TOTAL else Said.How.AVERAGE
        val said = Said.One(how, Amount(value), highest?.day, also = some.all.average(figure), lately = lately?.takeIf { figure.adds }?.let { it.figure(figure) ?: 0.0 }, hourly = hourly(some.all, figure))
        return told(q, some, said, figure)
    }

    private fun average(q: Question, figure: Figure): Answer {
        val some = recent(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val middle = q.want == Want.MEDIAN
        val value = (if (middle) some.all.median(figure) else some.all.average(figure)) ?: return nothing(q, Said.Nothing.Why.NOT_OF_IT)
        return told(q, some, Said.One(if (middle) Said.How.MEDIAN else Said.How.AVERAGE, Amount(value), also = some.all.figure(figure)?.takeIf { figure.adds && figure != Figure.LOAD }, hourly = hourly(some.all, figure)), figure)
    }

    /** What an hour burns, by all workouts whose energy is known. */
    private fun hourly(of: List<Workout>, figure: Figure?): Double? {
        if (figure != Figure.ENERGY) return null
        val known = of.filter { it.kcal != null }
        val hours = known.sumOf { it.seconds } / 3600.0
        return if (hours > 0) known.sumOf { it.kcal!! } / hours else null
    }

    // ---------------------------------------------------------------- One by one

    private fun ranked(q: Question, figure: Figure?): Answer {
        if (figure == null) return records(q)
        val some = some(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        within(q, figure)?.let { return it }
        val known = some.all.filter { it.figure(figure) != null }.ifEmpty { return nothing(q, Said.Nothing.Why.NOT_OF_IT) }
        // What was left out of the records, or can't have been done, doesn't come back for want of another.
        val kept = known.filter { it.start !in data.leftOut }
        val able = kept.filter { possible(it, figure) }.ifEmpty { if (figure == Figure.PACE) kept else emptyList() }
        if (able.isEmpty()) return nothing(q, Said.Nothing.Why.NOT_OF_IT)
        val high = when (q.want) {
            Want.MOST -> true
            Want.LEAST -> false
            Want.BEST -> figure != Figure.PACE
            else -> figure == Figure.PACE
        }
        // Of two that read the same the first one has it, as on the page of the records.
        val rows = able.map { row(it, figure) }.sortedWith(compareBy<Row> { figure.written(it.amount.value).let { value -> if (high) -value else value } }.thenBy { it.workout })
        return told(q, some, Said.Rows(rows.take(maxOf(q.top, SHOWN)), of = rows.size), figure, by = Grain.WORKOUT)
    }

    /** Whether what a workout has of [figure] can be one of the most there was. */
    private fun possible(workout: Workout, figure: Figure): Boolean {
        val (kind, value) = when (figure) {
            Figure.TIME -> WorkoutRecords.Kind.DURATION to workout.seconds
            Figure.DISTANCE -> WorkoutRecords.Kind.DISTANCE to workout.metres!!.roundToInt()
            Figure.CLIMB -> WorkoutRecords.Kind.CLIMB to workout.climb!!.roundToInt()
            // Over a few steps a watch may tell any pace.
            Figure.PACE -> return (workout.metres ?: 0.0) >= SHORTEST
            else -> return true
        }
        return WorkoutRecords.possible(kind, value, workout.seconds, workout.onFoot)
    }

    /** The best time over one of the usual distances, wherever in a workout it was gone. Null where nobody asked for one, or the way of no workout is known. */
    private fun within(q: Question, figure: Figure): Answer? {
        val limit = (q.limit as? Limit.Value)?.takeIf { figure == Figure.PACE && (it.figure ?: Figure.DISTANCE) == Figure.DISTANCE && it.than != Limit.Than.LESS && it.than != Limit.Than.AT_MOST } ?: return null
        val some = some(q.copy(limit = null)) ?: return null
        val onFoot = (q.about as About.Workouts).sport != Sports.RIDE
        val distance = BestTimes.Distance.entries.firstOrNull { it.onFoot == onFoot && abs(it.metres - limit.value) < 1 } ?: return null
        val times = data.bestTimes(distance)
        val rows = some.all.mapNotNull { workout -> times[workout.start]?.let { seconds -> row(workout, null).copy(amount = Amount(seconds * 1_000 / distance.metres), also = seconds.toDouble()) } }
        if (rows.isEmpty()) return null
        val slow = q.want == Want.WORST || q.want == Want.LEAST
        val sorted = when (q.want) {
            Want.LAST -> rows
            Want.FIRST -> rows.asReversed()
            else -> rows.sortedWith(compareBy<Row> { it.also!! * if (slow) -1 else 1 }.thenBy { it.workout })
        }
        val of = rows.mapTo(HashSet()) { it.workout }
        val said = if (q.want == Want.LAST || q.want == Want.FIRST) {
            Said.When(sorted.first(), today - sorted.first().first!!, metres = distance.metres)
        } else {
            Said.Rows(sorted.take(maxOf(q.top, SHOWN)), of = rows.size, metres = distance.metres)
        }
        return told(q, some, said, Figure.PACE, some.all.filter { it.start in of }, by = q.by)
    }

    /** The furthest, the longest, the quickest: what a sport has a record of. */
    private fun records(q: Question): Answer {
        val some = some(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val about = q.about as About.Workouts
        fun best(sport: String?, figure: Figure, limit: Limit? = null) = record(q.copy(about = About.Workouts(sport, figure), want = if (figure == Figure.PACE) Want.BEST else Want.MOST, limit = limit), figure)
        // Each sport by itself: nobody runs as far as they ride.
        val sports = if (about.sport != null) listOf(about.sport) else FAR.filter { sport -> some.all.any { it.isOf(sport) } }.sortedByDescending { sport -> some.all.count { it.isOf(sport) } }.take(2)
        val far = sports.mapNotNull { best(it, Figure.DISTANCE) }
        val fast = sports.flatMap { sport ->
            QUICK[sport].orEmpty().mapNotNull { distance -> best(sport, Figure.PACE, Limit.Value(Limit.Than.AT_LEAST, distance.metres, figure = Figure.DISTANCE))?.takeIf { (it.said as Said.Rows).metres != null } }
        }
        val rest = listOfNotNull(best(about.sport, Figure.TIME), best(about.sport, Figure.ENERGY))
        return told(q, some, Said.Report(far + fast + rest), null, by = Grain.WORKOUT)
    }

    /** The best of a [figure] and, where it is that of a time, whether it beat what there had been before it. */
    private fun record(q: Question, figure: Figure): Answer? {
        val answer = ranked(q, figure)
        val said = answer.said as? Said.Rows ?: return null
        val first = q.span?.first ?: return answer
        val before = (ranked(q.copy(span = Span(null, first.minusDays(1))), figure).said as? Said.Rows)?.takeIf { it.metres == said.metres }?.rows?.first() ?: return answer
        fun told(row: Row) = if (said.metres != null) -row.also!! else figure.written(row.amount.value) * if (figure == Figure.PACE) -1 else 1
        return answer.copy(said = said.copy(former = before, record = told(said.rows.first()) > told(before)))
    }

    private fun each(q: Question, figure: Figure?): Answer {
        val some = some(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val known = some.all.filter { figure == null || it.figure(figure) != null }.ifEmpty { return nothing(q, Said.Nothing.Why.NOT_OF_IT) }
        return told(q, some, Said.Rows(known.map { row(it, figure) }), figure)
    }

    private fun whenever(q: Question, figure: Figure?): Answer {
        val some = some(q) ?: return nothing(q)
        figure?.let { within(q, it) }?.let { return it }
        val known = some.all.filter { figure == null || it.figure(figure) != null }
        if (known.isEmpty()) return nothing(q, if (some.all.isEmpty()) Said.Nothing.Why.NONE else Said.Nothing.Why.NOT_OF_IT)
        val workout = if (q.want == Want.LAST) known.first() else known.last()
        return told(q, some, Said.When(row(workout, figure), today - workout.day), figure, listOf(workout))
    }

    // ---------------------------------------------------------------- Some against others

    /** Every sport beside the others, by what one workout of it has ([each]) or by what all of them have. */
    private fun bySport(q: Question, figure: Figure?, each: Boolean): Answer {
        val some = recent(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val rows = some.all.groupBy { it.sport }.mapNotNull { (sport, of) -> line(of, figure, each)?.copy(sport = sport) }.ifEmpty { return nothing(q, Said.Nothing.Why.NOT_OF_IT) }
        val rises = if (q.want == Want.BEST || q.want == Want.WORST) (q.want == Want.WORST) != (figure == Figure.PACE) else q.want == Want.LEAST
        val sorted = rows.sortedWith(compareBy<Row> { if (rises) it.amount.value else -it.amount.value }.thenBy { if (rises) it.also else it.also?.unaryMinus() })
        return told(q, some, Said.Rows(sorted), figure, by = Grain.SPORT)
    }

    /** Whether somebody who says that one sport has more of [figure] than another means all of its workouts together: it burns more where one of them does, however many there are. */
    private fun sums(figure: Figure?): Boolean = figure == null || figure == Figure.TIME || figure == Figure.DISTANCE || figure == Figure.CLIMB

    /** What some workouts have together of what is told by its [sums], or [each] of them on average. */
    private fun line(of: List<Workout>, figure: Figure?, each: Boolean = false): Row? {
        if (figure == null) return if (of.isEmpty()) null else Row(amount = Amount(of.size.toDouble()), also = of.figure(Figure.TIME), known = of.size)
        val known = of.filter { it.figure(figure) != null }.ifEmpty { return null }
        val one = if (figure == Figure.PEAK) known.figure(figure)!! else known.average(figure)!!
        // A sum of points for how hard it was says nothing that anybody can see on another page.
        val all = known.figure(figure).takeIf { figure.adds && figure != Figure.LOAD }
        return if (sums(figure) && !each) Row(amount = Amount(all!!), also = one, known = known.size) else Row(amount = Amount(one), also = all, known = known.size, hourly = hourly(known, figure))
    }

    private fun byPart(q: Question, figure: Figure?): Answer {
        val some = recent(q) ?: return nothing(q)
        if (some.all.isEmpty()) return nothing(q)
        val parts = some.all.groupBy { HomePressure.part(it.at) }
        val rows = HomePressure.Part.entries.mapNotNull { part -> parts[part]?.let { line(it, figure)?.copy(part = part, clock = begin(it)) } }.ifEmpty { return nothing(q, Said.Nothing.Why.NOT_OF_IT) }
        return told(q, some, Said.Rows(rows), figure)
    }

    /** The minute of the day before which half of the workouts [of] a part of it begin. */
    private fun begin(of: List<Workout>): Int = quantile(TwoGroups.unrolled(of.map { it.at.hour * 60.0 + it.at.minute }).toDoubleArray().apply { sort() }, 0.5).mod(Track.DAY_MINUTES).toInt()

    /** One sport against another, over the same time. */
    private fun rivals(q: Question, about: About.Workouts, other: About.Workouts): Answer {
        val figure = if (about.figure == Figure.LENGTH) Figure.TIME else about.figure
        val sums = sums(figure) && about.figure != Figure.LENGTH
        // Both over a year, or both over all there is.
        val both = listOf(about.sport, other.sport)
        val whole = q.span == null && both.any { (some(q, it, OfDays.YEAR)?.all?.size ?: 0) < FEW }
        val (one, two) = both.map { some(q, it, if (q.span != null || whole) null else OfDays.YEAR) ?: return nothing(q) }
        if (one.all.isEmpty() && two.all.isEmpty()) return nothing(q)
        fun side(some: Some, sport: String?): Side {
            val line = line(some.all, figure, each = true)
            // Whoever never did it has none of it together, but no pulse at it.
            val total = if (sums) line?.let { if (figure == null) it.amount.value else it.also } ?: 0.0 else line?.also
            val known = line?.known ?: 0
            return Side(
                line?.amount?.takeIf { figure != null }, total, known, Basis(some.first, some.last, known, some.all.size, cut = some.cut), sport,
                minutes = some.all.figure(Figure.TIME), hourly = line?.hourly,
            )
        }
        val sides = listOf(side(one, about.sport), side(two, other.sport))
        val by = sides.map { if (sums) it.total else it.amount?.value }.let { (a, b) -> if (a != null && b != null) Amount(a - b) else null }
        val said = Said.Two(sides[0], sides[1], by, sums = sums)
        return told(q, one, said, figure, (one.all + two.all).distinctBy { it.start }.sortedByDescending { it.start }).copy(points = emptyList())
    }

    private companion object {
        /** With fewer workouts of the last year than this all there are say more. */
        const val FEW = 3
        const val SHOWN = 3

        /** Metres from which a workout has a pace that is worth a rank. */
        const val SHORTEST = 1_000.0

        /** Sports that people go far in. */
        val FAR = listOf(Sports.RUN, Sports.RIDE, Sports.SWIM, Sports.WALK, Sports.HIKE)
        val QUICK = mapOf(
            Sports.RUN to listOf(BestTimes.Distance.RUN_1K, BestTimes.Distance.RUN_5K, BestTimes.Distance.RUN_10K, BestTimes.Distance.HALF_MARATHON),
            Sports.RIDE to listOf(BestTimes.Distance.RIDE_10K, BestTimes.Distance.RIDE_20K, BestTimes.Distance.RIDE_40K),
        )
    }
}
