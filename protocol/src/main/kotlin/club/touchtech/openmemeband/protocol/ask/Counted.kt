package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.overview.FourWeeks
import java.time.LocalDate

/**
 * Answers on which days something was so, or in which weeks, months or years: on how many, when for the last time, and how many in a row. A day that nobody
 * knows of is neither, and today is neither for as long as it may still change.
 */
internal class Counted(private val history: History, private val days: OfDays) {
    private val data = history.data
    private val today = history.today
    private val calendar = Calendar(data.now)

    /** A day, or a week, a month or a year, and whether it was [so]. Nobody can tell where that is null, or not yet where it [waits]. */
    private class One(val first: Long, val last: Long, val so: Boolean?, val waits: Boolean, val row: Row)

    /** What [q] counts: the days of [track], or each [by] of them, that are as [limit] asks for. They are told by what the [number] has of them. */
    private class What(val q: Question, val number: Track, val track: Track, val limit: Limit, val by: Grain?)

    /** Null where [q] doesn't ask for the days that something was so. */
    fun answer(q: Question, number: Track): Answer? {
        // "Quantas vezes por semana" of what has a limit is a share of the days.
        val often = q.want == Want.AVERAGE && q.limit != null
        if (q.want !in WANTS && !often) return null
        if ((q.limit == Limit.Word.GOAL || q.limit == Limit.Word.NO_GOAL) && number.key !in data.goals) return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val what = what(q, number, q.by?.takeIf { it in PERIODS && !often })
        val day = q.span?.takeIf { it.first == it.last }?.last?.toEpochDay()
        return when (q.want) {
            Want.LAST, Want.FIRST -> whenever(what)
            Want.RUN -> streak(what)
            // Nobody counts one day: "dormi bem ontem?" asks how that night was.
            Want.DAYS -> if (day != null && what.by == null && number.about is About.Number && !number.none) ofDay(what, day) else count(what)
            else -> count(what)
        }
    }

    private fun what(q: Question, number: Track, by: Grain?): What {
        val limit = q.limit
        val figure = (limit as? Limit.Value)?.figure
        val about = number.about
        val track = when {
            // Which workouts had so much was looked at when they were read, but a week has as much as all of its workouts.
            by != null && about is About.Workouts && figure != null -> history.workouts(about.copy(figure = figure), q.only.part)
            // What is measured now and then: a day without it is one on which nobody did.
            number.key in AskNumbers.MEASURED && (limit == NONE || limit == null && q.want != Want.LAST && q.want != Want.FIRST) -> history.measured(number)
            else -> number
        }
        return What(q, number, track, limit?.takeIf { by != null || figure == null } ?: ANY, by)
    }

    // ---------------------------------------------------------------- One day

    /** Whether a day was so, and what it had. */
    private fun ofDay(what: What, day: Long): Answer {
        val q = what.q
        val told = days.told(q, day, day)
        if (what.track !== what.number) {
            val there = what.number.days(day, day).isNotEmpty()
            if (there) return days.ofDay(q, what.number, day).copy(check = Check(what.limit == ANY))
            if (day < (what.number.begun ?: Long.MAX_VALUE)) return days.nothing(q, what.number)
            return days.nothing(told, what.number, Said.Nothing.Why.NONE).copy(check = Check(what.limit != ANY, open = day == today))
        }
        val answer = days.ofDay(q, what.number, day)
        val there = (answer.said as? Said.One)?.day?.let { what.number.days(it, it) }?.singleOrNull() ?: return answer
        val so = history.passes(what.limit, what.track, there)
        val open = so == null && what.track.wholeDay && there.day == today
        return answer.copy(check = Check(so ?: if (open) history.fixed(what.limit, what.track)?.holds(what.track, there) else null, open, shown(what)))
    }

    // ---------------------------------------------------------------- One by one

    /** The days that [what] is about. Without a time in it they are all there are, or the last weeks where somebody asks whether it always is so. */
    private fun choose(what: What): Chosen? {
        val q = what.q
        val (first, last) = days.span(q, if (what.by == null && (q.every || q.want == Want.AVERAGE)) days.enough(q.only) else null)
        val since = if (q.span == null && q.every && what.by != null) since(what.by) else first
        return history.choose(what.track, since, last, q.only)
    }

    /** The first day of the last twelve of [by], or null for years: there are never too many of these. */
    private fun since(by: Grain): Long? = if (by == Grain.YEAR) null else calendar.one(by, TWELVE - 1).first!!.toEpochDay()

    private fun each(what: What, chosen: Chosen): List<One> {
        val known = chosen.days.associateBy { it.day }
        if (what.by != null) return chosen.all.groupBy { calendar.start(what.by, LocalDate.ofEpochDay(it)) }.toSortedMap().map { (start, all) -> period(what, chosen, start, all.map(known::get)) }
        val own = if (what.track === what.number) known else what.number.days(chosen.first, chosen.last).associateBy { it.day }
        return chosen.all.map { day ->
            val so = known[day]?.let { history.passes(what.limit, what.track, it) }
            One(day, day, so, waits = so == null && day == today, days.row(own[day] ?: known[day] ?: Day(day, 0.0)))
        }
    }

    /** The week, month or year from [start] on, of whose days [all] were asked for: null is one that nobody knows of. */
    private fun period(what: What, chosen: Chosen, start: LocalDate, all: List<Day?>): One {
        val track = what.track
        val (first, end) = start.toEpochDay() to calendar.end(what.by!!, start).toEpochDay()
        val of = all.filterNotNull()
        val open = end >= today && chosen.last == today
        val last = minOf(end, today)
        val limit = what.limit
        if (limit is Limit.Value && track.grows) {
            // It has at least what is known of it: the rest may be on days that are missing, or weren't asked for.
            val whole = first >= chosen.first && end <= chosen.last && !open && of.size == all.size
            val total = if (track.kind.adds) of.sumOf { it.value } else of.maxOfOrNull { it.value } ?: 0.0
            val so = track.written(total).let { limit.holds(it, if (whole) it else Double.POSITIVE_INFINITY) }
            return One(first, last, so, waits = so == null && open, Row(first, last, amount = Amount(total), also = track.average(of)?.value, known = of.size))
        }
        val over = if (track.wholeDay) of.filter { it.day != today } else of
        val so = if (open || over.size < days.least(what.by, track)) null else history.passes(limit, track, over, first)
        return One(first, last, so, waits = open, Row(first, last, amount = track.average(over) ?: Amount(0.0), also = track.total(over), known = over.size))
    }

    // ---------------------------------------------------------------- What they say

    private fun count(what: What): Answer {
        val q = what.q
        val chosen = choose(what) ?: return days.nothing(q, what.number)
        val all = each(what, chosen)
        val told = all.filter { it.so != null }
        val open = all.lastOrNull()?.waits == true
        if (chosen.days.isEmpty()) return days.nothing(q, what.number)
        if (told.isEmpty() && !open) return days.nothing(q, what.number, Said.Nothing.Why.TOO_FEW, chosen.days.size, OfDays.MIN_DAYS)
        val so = told.filter { it.so == true }
        fun of(some: List<One>) = some.count { it.so == true } to some.size
        val since = if (what.by == null) today - FourWeeks.DAYS + 1 else since(what.by) ?: Long.MIN_VALUE
        val lately = told.filter { it.first >= since }.takeIf { q.span == null && it.size < told.size }
        val said = Said.Count(
            so.size, told.size, all.size - told.size - if (open) 1 else 0, open, lately?.let(::of), so.map { it.row }.asReversed(),
            if (q.every) told.filter { it.so == false }.map { it.row }.asReversed() else emptyList(),
            shown(what), if (so.isEmpty()) closest(what, told) else null, readings(what, so),
        )
        val asked = days.told(q, chosen.first, chosen.last, if (q.want == Want.AVERAGE) q.by ?: Grain.WEEK else q.by)
        return Answer(asked, said, basis(what, chosen, open), points(what, chosen), workouts(what, chosen, so))
    }

    private fun whenever(what: What): Answer {
        val q = what.q
        val chosen = choose(what) ?: return days.nothing(q, what.number)
        val all = each(what, chosen)
        val told = all.filter { it.so != null }
        if (chosen.days.isEmpty()) return days.nothing(q, what.number)
        if (told.isEmpty() && !all.last().waits) return days.nothing(q, what.number, Said.Nothing.Why.TOO_FEW, chosen.days.size, OfDays.MIN_DAYS)
        val one = if (q.want == Want.LAST) told.lastOrNull { it.so == true } else told.firstOrNull { it.so == true }
        val said = Said.When(one?.row, one?.let { today - it.last }, shown(what), closest = if (one == null) closest(what, told) else null)
        return Answer(days.told(q, chosen.first, chosen.last), said, basis(what, chosen, all.last().waits), workouts = workouts(what, chosen, listOfNotNull(one)))
    }

    /** A day that nobody knows of ends a streak, and today does only once it is over. */
    private fun streak(what: What): Answer {
        val q = what.q
        val chosen = choose(what) ?: return days.nothing(q, what.number)
        if (chosen.days.isEmpty()) return days.nothing(q, what.number)
        val all = each(what, chosen)
        val waits = all.last().waits
        val runs = runs(all) { all[it].so == true }
        val last = runs.lastOrNull()?.takeIf { chosen.last == today }
        val now = last?.takeIf { it.last == all.lastIndex - if (waits) 1 else 0 }
        // Of two as long the last one.
        val longest = runs.maxWithOrNull(compareBy({ it.count() }, { it.first }))
        fun so(at: Int) = all.getOrNull(at)?.so == true
        val maybe = runs(all) { so(it) || all[it].so == null && so(it - 1) && so(it + 1) }.maxByOrNull { it.count() }?.takeIf { it.count() > (longest?.count() ?: 0) }
        fun row(run: IntRange) = Row(all[run.first].first, all[run.last].last, amount = Amount(run.count().toDouble()), known = run.count { all[it].so != null })
        val said = Said.Streak(
            now?.let(::row), longest?.let(::row), shown(what), last?.takeIf { now == null }?.let(::row),
            lost = now == null && last != null && all.getOrNull(last.last + 1)?.let { it.so == null && !it.waits } == true, maybe?.let(::row),
        )
        return Answer(days.told(q, chosen.first, chosen.last), said, basis(what, chosen, waits), workouts = workouts(what, chosen, (now ?: longest)?.let(all::slice).orEmpty()))
    }

    private fun runs(all: List<One>, so: (Int) -> Boolean): List<IntRange> {
        val runs = ArrayList<IntRange>()
        for (at in all.indices.filter(so)) if (runs.lastOrNull()?.last == at - 1) runs += runs.removeAt(runs.lastIndex).first..at else runs += at..at
        return runs
    }

    /** Of [told], none of which is so, the one that came the closest: "ainda não, e a mais longa foi de 8,2 km". */
    private fun closest(what: What, told: List<One>): Row? {
        val limit = history.fixed(what.limit, what.track)?.takeIf { it != ANY && it != NONE } ?: return null
        return told.minWithOrNull(compareBy<One> { limit.gap(what.track, it.row.amount) }.thenByDescending { it.last })?.row
    }

    /** How many readings the days that were so have together. */
    private fun readings(what: What, so: List<One>): Int? =
        if (what.track === what.number || what.limit == NONE || !what.number.pressure || what.by != null) null else so.sumOf { one -> what.track.days(one.first, one.last).sumOf { it.value } }.toInt()

    /** The number behind the word of a limit, which the answer tells. */
    private fun shown(what: What): Limit.Value? = what.q.limit?.takeIf { it is Limit.Word }?.let { history.fixed(it, what.track) }

    private fun basis(what: What, chosen: Chosen, open: Boolean): Basis =
        // Of what is known on every day it matters on how many there was any.
        if (what.track === what.number) chosen.basis().copy(open = open) else chosen.basis().copy(open = open, sources = history.choose(what.number, chosen.first, chosen.last, what.q.only)!!.basis().sources)

    private fun points(what: What, chosen: Chosen) = (if (what.track === what.number) chosen else history.choose(what.number, chosen.first, chosen.last, what.q.only)!!).let {
        days.points(it.track, it.days, it.first, it.last, what.by)
    }

    /** The workouts of the days that were [so], newest first. */
    private fun workouts(what: What, chosen: Chosen, so: List<One>): List<Long> {
        val about = what.number.about as? About.Workouts ?: return emptyList()
        val limit = (what.q.limit as? Limit.Value)?.takeIf { it.figure != null && what.by == null }
        val asked = chosen.all.toHashSet()
        val on = so.flatMapTo(HashSet()) { one -> (one.first..one.last).filter { it in asked } }
        return history.workouts(about.sport, what.q.only.part, limit).filter { it.day in on }.map { it.start }.sortedDescending()
    }

    companion object {
        private val WANTS = setOf(Want.DAYS, Want.LAST, Want.FIRST, Want.RUN)

        /** What a day has to be, where nobody said: to have any. */
        val ANY: Limit.Value = Limit.Value(Limit.Than.MORE, 0.0)
        val NONE: Limit.Value = Limit.Value(Limit.Than.AT_MOST, 0.0)
        val PERIODS: Set<Grain> = setOf(Grain.WEEK, Grain.MONTH, Grain.YEAR)
        private const val TWELVE = 12
    }
}
