package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.discovery.quantile
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Standing
import java.time.LocalDate

/** Answers what is asked of a [Track] by itself: how much there was, on which days, and how that stands. What is held against something else is of [Compared]. */
internal class OfDays(private val history: History) {
    private val data = history.data
    private val today = history.today
    private val usuals = history.usuals

    fun answer(q: Question, track: Track): Answer? = when (q.want) {
        Want.AMOUNT -> amount(q, track)
        Want.AVERAGE -> average(q, track)
        Want.TOTAL -> together(q, track) { chosen -> track.total(chosen.days)?.let { Said.One(Said.How.TOTAL, Amount(it), also = track.average(chosen.over)?.value) } to chosen.days }
        Want.MEDIAN -> together(q, track) { chosen -> Said.One(Said.How.MEDIAN, median(track, chosen.over)) to chosen.over }
        Want.SPREAD -> together(q, track) { chosen -> spread(track, chosen.over) to chosen.over }
        Want.HOW -> how(q, track)
        Want.USUAL -> usual(q, track)
        Want.MOST, Want.LEAST, Want.BEST, Want.WORST -> ranked(q, track)
        Want.EACH -> each(q, track)
        Want.DAYS -> count(q, track)
        Want.LAST, Want.FIRST -> whenever(q, track)
        Want.RUN -> streak(q, track)
        else -> null
    }

    // ---------------------------------------------------------------- Which days

    /** The days that [q] means, from the first there is where that is null. Without a time in it they are as many as such a question can do with. */
    fun span(q: Question, back: Long? = null): Pair<Long?, Long> = q.span?.let { it.first?.toEpochDay() to it.last.toEpochDay() } ?: (back?.let { today - it + 1 } to today)

    /** How far back a question goes that asks for some days alone: until there are enough of them. */
    private fun enough(only: List<Which>): Long = when {
        only.any { it is Which.Tag || it is Which.Workouts || it is Which.Number || it is Which.Holiday } -> YEAR
        only.any { it is Which.Weekdays || it is Which.Kind } -> WEEKS_12
        else -> FourWeeks.DAYS.toLong()
    }

    /** [q] with the days it was answered for. */
    fun told(q: Question, first: Long, last: Long, by: Grain? = q.by): Question = q.copy(span = Span(LocalDate.ofEpochDay(first), LocalDate.ofEpochDay(last)), by = by)

    fun nothing(q: Question, track: Track, why: Said.Nothing.Why = Said.Nothing.Why.NOT_THEN, has: Int = 0, needs: Int = 0): Answer {
        val newest = track.takeIf { it.begun != null }?.newest(today)
        return Answer(q, Said.Nothing(if (newest == null) Said.Nothing.Why.NEVER else why, newest?.let(::row), has, needs))
    }

    fun row(day: Day): Row = Row(day.day, day.day, amount = day.amount)

    /** What [say] makes of the days that [q] means, and which of them it stands on. */
    private fun together(q: Question, track: Track, back: Long? = enough(q.only), say: (Chosen) -> Pair<Said?, List<Day>>): Answer {
        val (first, last) = span(q, if (q.want == Want.TOTAL) null else back)
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        if (chosen.days.isEmpty()) return nothing(q, track)
        val (said, of) = say(chosen)
        return Answer(told(q, chosen.first, chosen.last), said ?: return average(q.copy(want = Want.AVERAGE), track), chosen.basis(of), points(track, chosen.days, chosen.first, chosen.last))
    }

    // ---------------------------------------------------------------- How much

    private fun amount(q: Question, track: Track): Answer {
        val span = q.span
        return when {
            span == null && track.none -> together(q, track, back = null) { chosen -> count(track, chosen.days, lately = true) to chosen.days }
            span == null && q.only.isNotEmpty() -> average(q, track)
            span == null -> newest(q, track)
            span.first == span.last -> ofDay(q, track, span.last.toEpochDay())
            else -> together(q, track) { chosen ->
                when {
                    track.none -> count(track, chosen.days, lately = false) to chosen.days
                    // Of a time one asks for the steps there were, and for how long the nights were.
                    track.kind.adds && !track.ofTheMorning -> Said.One(Said.How.TOTAL, Amount(track.total(chosen.days)!!), also = track.average(chosen.over)?.value) to chosen.days
                    else -> averaged(track, chosen) to chosen.over
                }
            }
        }
    }

    private fun count(track: Track, days: List<Day>, lately: Boolean): Said.One {
        val weeks = days.filter { it.day > today - FourWeeks.DAYS }
        return Said.One(Said.How.COUNT, Amount(days.sumOf { it.value }), lately = if (lately && weeks.size < days.size) weeks.sumOf { it.value } else null)
    }

    /** Today's as far as it goes, the last night, or the last one there is of what isn't measured every day. */
    private fun newest(q: Question, track: Track): Answer {
        val day = track.newest(today) ?: return nothing(q, track)
        if (!track.pressure) return ofDay(q, track, day.day, if (track.number.told == NumberKind.Told.LATEST || track.kind.exact) Said.How.LATEST else Said.How.DAY)
        val readings = data.pressures(day.app, day.day, day.day)
        // The last one that counts, as its page shows it.
        val last = HomePressure.leftOut(readings).let { out -> readings.filterIndexed { i, _ -> out[i] == null } }.maxBy { it.at }
        val amount = when (track.key) {
            "systolic" -> Amount(last.systolic)
            "diastolic" -> Amount(last.diastolic)
            else -> Amount(last.systolic, last.diastolic)
        }
        return Answer(told(q, day.day, day.day), Said.One(Said.How.LATEST, amount, day.day, standing = standing(track)), Basis(day.day, day.day, 1, 1, mapOf(day.app to 1)))
    }

    private fun ofDay(q: Question, track: Track, day: Long, how: Said.How = Said.How.DAY): Answer {
        val chosen = history.choose(track, day, day, q.only) ?: return nothing(q, track)
        val there = chosen.days.singleOrNull() ?: return nothing(q, track)
        if (track.none) return Answer(told(q, day, day), count(track, chosen.days, lately = false), chosen.basis())
        val said = Said.One(how, there.amount, day, share = share(track, chosen.days), normal = usuals.of(track, day, there))
        return Answer(told(q, day, day), said, chosen.basis())
    }

    private fun average(q: Question, track: Track): Answer {
        // "Quantas vezes por semana" of what has a limit is a share of the days.
        if (q.limit != null) return count(q.copy(want = Want.DAYS, by = q.by ?: Grain.WEEK), track, enough(q.only))
        // Of what is done now and then an average of the days is next to nothing.
        val asked = if (track.none && q.by == null) q.copy(by = Grain.WEEK) else q
        val times = when (asked.by) {
            null, Grain.DAY -> 1.0
            Grain.WEEK -> 7.0
            Grain.MONTH -> DAYS_OF_YEAR / 12
            Grain.YEAR -> DAYS_OF_YEAR
            else -> null
        }
        // Seven nights have seven times the sleep of one, but not seven times the pulse.
        if (times == null || times > 1 && !track.kind.adds) return each(q, track)
        val back = if (track.none) WEEKS_12 else enough(q.only)
        return together(asked, track, back) { chosen ->
            val one = averaged(track, chosen)
            (if (times == 1.0) one else Said.One(Said.How.AVERAGE, Amount(one.amount.value * times), also = one.amount.value)) to chosen.over
        }
    }

    private fun averaged(track: Track, chosen: Chosen) = Said.One(
        Said.How.AVERAGE, track.average(chosen.over)!!, also = track.total(chosen.over), share = share(track, chosen.over),
        normal = usuals.ofAverage(track, chosen.over, chosen.first).takeIf { chosen.over.size == chosen.days.size && chosen.last - chosen.first < LONGEST_JUDGED },
    )

    /** Which part of the time asleep a stage of it is. */
    fun share(track: Track, days: List<Day>): Double? {
        if (track.key !in STAGES || days.isEmpty()) return null
        val slept = history.number("sleep").days(days.first().day, days.last().day).associate { it.day to it.value }
        val both = days.filter { it.day in slept }
        val stage = both.sumOf { it.value }
        val whole = both.sumOf { slept.getValue(it.day) } + if (track.key == "awake") stage else 0.0
        return if (whole > 0) stage / whole else null
    }

    /** The numbers of [days] in order, where a bedtime past midnight comes after one of the evening. */
    private fun sorted(track: Track, days: List<Day>, value: (Day) -> Double = { it.value }): DoubleArray =
        days.map(value).let { if (track.kind.clock) TwoGroups.unrolled(it) else it }.toDoubleArray().apply { sort() }

    private fun at(track: Track, sorted: DoubleArray, share: Double) = quantile(sorted, share).let { if (track.kind.clock) it.mod(Track.DAY_MINUTES) else it }

    private fun median(track: Track, days: List<Day>): Amount =
        Amount(at(track, sorted(track, days), 0.5), if (days.all { it.lower != null }) at(track, sorted(track, days) { it.lower!! }, 0.5) else null)

    private fun spread(track: Track, days: List<Day>): Said {
        val all = sorted(track, days)
        return Said.Spread(at(track, all, 0.05), at(track, all, 0.95), row(days.minBy { track.place(it.value) }), row(days.maxBy { track.place(it.value) }))
    }

    // ---------------------------------------------------------------- How it stands

    /** As the page of the whole health tells it, where nobody said of when. */
    private fun how(q: Question, track: Track): Answer {
        val span = q.span
        if (span != null && span.first == span.last) return ofDay(q, track, span.last.toEpochDay())
        if (span != null || q.only.isNotEmpty()) return average(q, track)
        val standing = standing(track)
        if (track.pressure && standing is Standing.Pressure && standing.period.all != null) return pressure(q, track, standing)
        val view = view(track)
        val moved = view?.change?.let { Said.Moved(it.by.value, it.answer) }
        if (track.number.told == NumberKind.Told.LATEST) {
            val last = newest(q, track)
            return last.copy(said = (last.said as? Said.One)?.copy(moved = moved, standing = standing) ?: last.said)
        }
        val average = average(q, track)
        val said = average.said as? Said.One ?: return average
        // The events of a CPAP weigh by the hours of each night there too.
        return average.copy(said = said.copy(moved = moved, standing = standing))
    }

    private fun pressure(q: Question, track: Track, standing: Standing.Pressure): Answer {
        val all = standing.period.all!!
        val (first, last) = standing.period.from.toEpochDay() to standing.period.to.toEpochDay()
        val amount = when (track.key) {
            "systolic" -> Amount(all.systolic.toDouble())
            "diastolic" -> Amount(all.diastolic.toDouble())
            else -> Amount(all.systolic.toDouble(), all.diastolic.toDouble())
        }
        val moved = data.overview?.numbers("systolic")?.change?.let { Said.Moved(it.by.value, it.answer) }
        val basis = Basis(first, last, standing.period.days, (last - first + 1).toInt(), mapOf(standing.source to standing.period.days))
        return Answer(told(q, first, last), Said.One(Said.How.AVERAGE, amount, moved = moved, standing = standing), basis, points(track, track.days(first, last), first, last))
    }

    fun view(track: Track): NumberView? = data.overview?.numbers(track.key ?: return null)

    private fun Overview.numbers(key: String): NumberView? = areas.firstNotNullOfOrNull { area -> area.numbers.firstOrNull { it.kind.key == key } }

    /** What is published for everybody of the number. */
    private fun standing(track: Track): Standing? = data.overview?.standings?.firstOrNull {
        when (it) {
            is Standing.Sleep -> track.key == "sleep"
            is Standing.Pressure -> track.pressure
            is Standing.Cpap -> track.key == "cpap_use"
            is Standing.RestingHr -> track.key == "resting_hr"
            is Standing.Oxygen -> track.key == "spo2"
            is Standing.Activity -> track.key == "active"
            is Standing.Strength -> false
        }
    }

    private fun usual(q: Question, track: Track): Answer {
        val normals = usuals.now(track)
        val days = track.days(today - WINDOW, today - 1)
        if (normals.isEmpty()) return nothing(q, track, Said.Nothing.Why.TOO_FEW, days.size, MIN_DAYS)
        val asked = (q.limit as? Limit.Value)?.let { Amount(it.value, it.lower) }
        val placed = if (asked == null) normals else normals.map { usuals.placed(track, it, asked) }
        return Answer(told(q, today - WINDOW, today - 1), Said.Normals(placed, asked, standing(track)), Basis(today - WINDOW, today - 1, days.size, WINDOW.toInt(), days.groupingBy { it.app }.eachCount()))
    }

    // ---------------------------------------------------------------- One by one

    private fun ranked(q: Question, track: Track): Answer {
        val by = q.by ?: Grain.DAY
        val (first, last) = span(q, if (by == Grain.WEEKDAY) WEEKS_12 else null)
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        val high = when (q.want) {
            Want.MOST -> true
            Want.LEAST -> false
            Want.BEST -> track.kind.good != AskNumbers.Good.LESS
            else -> track.kind.good == AskNumbers.Good.LESS
        }
        // What today has so far may already be the most, but is never the least.
        val days = (if (high && track.kind.adds) chosen.days else chosen.over).filter { day -> q.limit?.let { history.passes(it, track, day) == true } ?: true }
        val rows = grouped(track, days, by, ranked = true).ifEmpty { return nothing(q, track, if (days.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, days.size, least(by)) }
        // Of days as good as each other the last one comes first.
        val sorted = rows.sortedWith(compareBy<Row> { track.place(it.amount.value).let { value -> if (high) -value else value } }.thenByDescending { it.last })
        val shown = maxOf(q.top, SHOWN)
        val ends = if (track.kind.good == AskNumbers.Good.NEITHER && (q.want == Want.BEST || q.want == Want.WORST)) sorted.asReversed().take(q.top) else emptyList()
        val list = if (by == Grain.WEEKDAY) sorted else sorted.take(shown)
        return Answer(told(q, chosen.first, chosen.last, by), Said.Rows(list, ends, rows.size), chosen.basis(days), points(track, days, chosen.first, chosen.last))
    }

    private fun each(q: Question, track: Track): Answer {
        val span = q.span
        val by = q.by ?: span?.let { step(it.first?.toEpochDay() ?: track.begun ?: today, it.last.toEpochDay()) } ?: Grain.DAY
        val calendar = Calendar(data.now)
        val (first, last) = if (span != null) span(q) else when (by) {
            Grain.WEEK -> calendar.start(Grain.WEEK).minusWeeks(11).toEpochDay() to today
            Grain.MONTH -> calendar.start(Grain.MONTH).minusMonths(11).toEpochDay() to today
            Grain.YEAR -> null to today
            Grain.WEEKDAY -> today - WEEKS_12 + 1 to today
            else -> today - DAYS_14 + 1 to today
        }
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        if (chosen.days.isEmpty()) return nothing(q, track)
        val days = if (by == Grain.DAY) chosen.days else chosen.over
        val rows = grouped(track, days, by, ranked = false)
        return Answer(told(q, chosen.first, chosen.last, by), Said.Rows(rows), chosen.basis(days), points(track, days, chosen.first, chosen.last, by))
    }

    /** One row for each day, week, month, year or day of the week of [days]. To be [ranked] each needs enough of them, or one day would make the best week. */
    private fun grouped(track: Track, days: List<Day>, by: Grain, ranked: Boolean): List<Row> {
        if (by == Grain.DAY) return days.map(::row)
        val calendar = Calendar(data.now)
        fun row(of: List<Day>): Row? {
            if (of.size < if (ranked && !track.none) least(by) else 1) return null
            val each = track.average(of)!!
            // How often something was done is told by how often it was, and not by how often a day.
            return if (track.none) Row(amount = Amount(of.sumOf { it.value }), also = each.value, known = of.size) else Row(amount = each, also = track.total(of), known = of.size)
        }
        if (by == Grain.WEEKDAY) {
            // A night goes by the evening it began on.
            val evening = if (track.kind.days == AskNumbers.Days.NIGHT) 1L else 0L
            val all = days.groupBy { LocalDate.ofEpochDay(it.day - evening).dayOfWeek }
            return (0L until 7).map { data.now.firstDay.plus(it) }.mapNotNull { weekday -> all[weekday]?.let(::row)?.copy(weekday = weekday) }
        }
        return days.groupBy { calendar.start(by, it.date) }.toSortedMap().mapNotNull { (start, of) ->
            row(of)?.copy(first = start.toEpochDay(), last = minOf(calendar.end(by, start).toEpochDay(), today))
        }
    }

    private fun least(by: Grain): Int = when (by) {
        Grain.WEEK -> 4
        Grain.MONTH -> 10
        Grain.YEAR -> 28
        Grain.WEEKDAY -> 3
        else -> 1
    }

    private fun step(first: Long, last: Long): Grain = (last - first + 1).let { if (it <= 31) Grain.DAY else if (it <= 26 * 7) Grain.WEEK else Grain.MONTH }

    /** What [days] look like one after another: each by itself, or each week or month of them where they are many. */
    fun points(track: Track, days: List<Day>, first: Long, last: Long, by: Grain? = null): List<ExternalDays.Point> {
        if (days.size < 2) return emptyList()
        val grain = by?.takeIf { it == Grain.DAY || it == Grain.WEEK || it == Grain.MONTH || it == Grain.YEAR } ?: (last - first + 1).let { if (it <= 62) Grain.DAY else if (it <= 400) Grain.WEEK else Grain.MONTH }
        val values = days.map { it.value }.let { if (track.kind.clock) TwoGroups.unrolled(it) else it }
        val calendar = Calendar(data.now)
        return days.indices.groupBy { calendar.start(grain, days[it].date) }.toSortedMap().map { (start, of) ->
            val lower = of.mapNotNull { days[it].lower }
            val value = of.map(values::get).let { if (track.none) it.sum() else it.average() }
            val end = if (grain == Grain.DAY) start else calendar.end(grain, start)
            ExternalDays.Point(maxOf(start.toEpochDay(), first), minOf(end.toEpochDay(), last), value, if (lower.size == of.size) lower.average() else null)
        }
    }

    // ---------------------------------------------------------------- On which days

    /** What a day has to be, where nobody said: to have any. */
    private fun limit(q: Question): Limit = q.limit ?: Limit.Value(Limit.Than.MORE, 0.0)

    /** The number behind the words of a limit, which the answer tells. */
    private fun shown(q: Question, track: Track): Amount? = q.limit?.let { history.fixed(it, track) }?.let { Amount(it.value, it.lower) }

    private fun noGoal(q: Question, track: Track) = (q.limit == Limit.Word.GOAL || q.limit == Limit.Word.NO_GOAL) && track.key !in data.goals

    private fun count(q: Question, track: Track, back: Long? = null): Answer {
        if (noGoal(q, track)) return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val (first, last) = span(q, back)
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        val limit = limit(q)
        val told = chosen.days.mapNotNull { day -> history.passes(limit, track, day)?.let { day to it } }
        if (told.isEmpty()) return nothing(q, track, if (chosen.days.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, chosen.days.size, MIN_DAYS)
        fun so(days: List<Pair<Day, Boolean>>) = days.count { it.second } to days.size
        val weeks = told.filter { (day, _) -> day.day > today - FourWeeks.DAYS }
        val (days, of) = so(told)
        val list = told.filter { it.second }.map { row(it.first) }.asReversed()
        val said = Said.Count(days, of, if (q.span == null && weeks.size < told.size) so(weeks) else null, list, shown(q, track))
        return Answer(told(q, chosen.first, chosen.last), said, chosen.basis(told.map { it.first }), points(track, chosen.days, chosen.first, chosen.last))
    }

    private fun whenever(q: Question, track: Track): Answer {
        if (noGoal(q, track)) return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val (first, last) = span(q)
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        val limit = limit(q)
        val days = if (q.want == Want.LAST) chosen.days.asReversed() else chosen.days
        val day = days.firstOrNull { history.passes(limit, track, it) == true }
        if (day == null && chosen.days.none { history.passes(limit, track, it) != null }) return nothing(q, track, Said.Nothing.Why.TOO_FEW, chosen.days.size, MIN_DAYS)
        return Answer(told(q, chosen.first, chosen.last), Said.When(day?.let(::row), day?.let { today - it.day }, shown(q, track)), chosen.basis())
    }

    /** A day that nobody knows of ends a streak, and today does only once it is over. */
    private fun streak(q: Question, track: Track): Answer {
        if (noGoal(q, track)) return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val (first, last) = span(q)
        val chosen = history.choose(track, first, last, q.only) ?: return nothing(q, track)
        if (chosen.days.isEmpty()) return nothing(q, track)
        val limit = limit(q)
        val so = chosen.days.filter { history.passes(limit, track, it) == true }.map { it.day }
        val streaks = ArrayList<LongRange>()
        for (day in so) if (streaks.isNotEmpty() && streaks.last().last == day - 1) streaks += streaks.removeAt(streaks.lastIndex).first..day else streaks += day..day
        fun row(days: LongRange) = (days.last - days.first + 1).let { Row(days.first, days.last, amount = Amount(it.toDouble()), known = it.toInt()) }
        val waits = chosen.days.lastOrNull { it.day == today }?.let { history.passes(limit, track, it) == null } ?: true
        val now = streaks.lastOrNull()?.takeIf { it.last == today || it.last == today - 1 && waits }
        // Of two as long the last one.
        return Answer(told(q, chosen.first, chosen.last), Said.Streak(now?.let(::row), streaks.maxByOrNull { (it.last - it.first) * YEAR * YEAR + it.last }?.let(::row), shown(q, track)), chosen.basis())
    }

    companion object {
        const val YEAR = 365L
        private const val DAYS_OF_YEAR = 365.25
        const val WEEKS_12 = 84L
        private const val DAYS_14 = 14L
        private const val WINDOW = 42L
        const val MIN_DAYS = 7

        /** The best three say more than the best one. */
        private const val SHOWN = 3

        /** Over a longer time than a month what was usual before its first day says little of the last. */
        private const val LONGEST_JUDGED = 93L
        val STAGES = setOf("deep", "rem", "light", "awake")
    }
}
