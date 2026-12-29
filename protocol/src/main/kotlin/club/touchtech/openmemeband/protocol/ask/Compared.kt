package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.ask.Held.Companion.LEAST
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import java.time.LocalDate

/** Answers what holds a [Track] against itself at another time. What a difference is worth is said by [Held]. */
internal class Compared(private val history: History, private val days: OfDays, private val held: Held) {
    private val data = history.data
    private val today = history.today

    fun answer(q: Question, track: Track): Answer? = when (q.want) {
        Want.AGAINST -> if (q.span != null && q.than != null) against(q, listOf(track), q.span, q.than).single() else null
        Want.TREND -> trend(q, track)
        Want.CHANGE -> change(q, track)
        else -> null
    }

    private fun side(chosen: Chosen, of: List<Day> = chosen.over) = Side(chosen.track.average(of), chosen.track.total(of), of.size, chosen.basis(of))

    // ---------------------------------------------------------------- One time against another

    /** A number in two times. What a day has so far is held against nothing but itself. */
    private inner class Both(val track: Track, val here: Chosen, val there: Chosen) {
        val one: List<Day> = here.over
        val other: List<Day> = there.over
        val sides: Pair<Side, Side> = side(here) to side(there)
        val by: Amount? = held.by(track, sides.first.amount, sides.second.amount)
        private val scales = track.key in SCALES
        private val beside = if (scales || one.isEmpty() || other.isEmpty()) null else (one + other).let { all -> held.beside(track, one, other, LEAST, LEAST, (all.maxOf { it.day } - all.minOf { it.day }).toInt()) }
        val byLuck: List<Double> get() = beside?.byLuck.orEmpty()

        /** Null where nobody can ask for it: of a day against a day. */
        fun answer(limit: Double): Habits.Answer? = when {
            scales -> held.joined(listOfNotNull(scales(track, there.last, here.last)), by)
            one.size < 2 || other.size < 2 -> null
            else -> held.answer(beside!!, by, beside.told(limit))
        }
    }

    private fun both(track: Track, span: Span, than: Span, only: List<Which>): Both? {
        val there = history.choose(track, than, only) ?: return null
        val here = history.choose(track, span, only)?.let { if (only.isEmpty()) now(it, than) else it } ?: return null
        return if (here.days.isEmpty() && there.days.isEmpty()) null else Both(track, here, there)
    }

    /** "Está mais alta que no sábado?" goes by the last measurement since then, where there is none of today yet. */
    private fun now(chosen: Chosen, than: Span): Chosen {
        val track = chosen.track
        if (chosen.days.isNotEmpty() || chosen.first != today || track.kind.adds || track.key !in AskNumbers.MEASURED) return chosen
        val day = track.newest(today)?.day?.takeIf { it > than.last.toEpochDay() } ?: return chosen
        return history.choose(track, day, day)!!
    }

    /** Each of [tracks] in [span] and in [than]. What is told at once is looked at together, or of a dozen numbers one would stand out by luck alone. */
    fun against(q: Question, tracks: List<Track>, span: Span, than: Span): List<Answer> {
        val both = tracks.map { both(it, span, than, q.only) }
        return both.zip(TwoGroups.limits(both.map { it?.byLuck.orEmpty() })).mapIndexed { i, (of, limit) ->
            val asked = q.copy(about = tracks[i].about)
            if (of == null) return@mapIndexed days.nothing(asked, tracks[i])
            // The two in a row, where they are close enough to be seen as one time.
            val all = (of.other + of.one).distinctBy { it.day }.sortedBy { it.day }
            val said = Said.Two(of.sides.first, of.sides.second, of.by, of.answer(limit), apart = held.apart(of.one, of.other))
            Answer(asked, said, points = if (all.isEmpty()) emptyList() else days.points(of.track, all, all.first().day, all.last().day))
        }
    }

    /** What each of [tracks] did from the time before [span] to it. Null where one of them has nothing to say of that. */
    fun moved(tracks: List<Track>, span: Span, only: List<Which> = emptyList()): List<Said.Moved?> {
        val than = Calendar(data.now).before(span) ?: return tracks.map { null }
        val both = tracks.map { both(it, span, than, only) }
        return both.zip(TwoGroups.limits(both.map { it?.byLuck.orEmpty() })) { of, limit -> of?.by?.let { by -> of.answer(limit)?.let { Said.Moved(by, it, than) } } }
    }

    // ---------------------------------------------------------------- Whether it has been changing

    /** What the last four weeks did, as the page of the whole health looks at them. */
    fun lately(q: Question, track: Track): Said.Moved? = (trend(q.copy(want = Want.TREND), track).said as? Said.Two)?.let { two -> two.by?.let { by -> two.answer?.let { Said.Moved(by, it) } } }

    /** Four weeks against the four before them or, of a longer time, its last four against its first. */
    private fun trend(q: Question, track: Track): Answer {
        val (first, last) = days.span(q, WEEKS)
        if (track.key in SCALES) return ofScale(q, track, first ?: track.begun ?: today, last)
        val length = first?.let { last - it + 1 }
        return if (length == null || length >= 2 * WEEKS) {
            val from = maxOf(first ?: Long.MIN_VALUE, track.begun ?: return days.nothing(q, track))
            if (last - from + 1 < 2 * WEEKS) weeks(q, track, from, last, from - (last - from + 1), from - 1) else weeks(q, track, last - WEEKS + 1, last, from, from + WEEKS - 1, whole = from)
        } else {
            val before = Calendar(data.now).before(span(first, last))!!
            weeks(q, track, first, last, before.first!!.toEpochDay(), before.last.toEpochDay())
        }
    }

    /** The days from [first] to [last] against those from [before] to [until]. What was in between is drawn too, where it is the end of a [whole] time that is held against its beginning. */
    private fun weeks(q: Question, track: Track, first: Long, last: Long, before: Long, until: Long, whole: Long? = null): Answer {
        val here = history.choose(track, first, last, q.only)
        val there = history.choose(track, before, until, q.only)
        val asked = q.copy(span = q.span ?: span(first, last), than = span(before, until))
        if (here == null || there == null || here.days.isEmpty()) return days.nothing(asked, track)
        val (one, other) = here.over to there.over
        // One is enough to say what it was, but not that anything changed.
        if (other.isEmpty()) return days.nothing(asked, track, Said.Nothing.Why.TOO_FEW, 0, MIN_OF_PERIOD)
        val drawn = history.choose(track, whole ?: before, last, q.only)!!
        fun told(side: Side, by: Amount?, answer: Habits.Answer, matched: Boolean = false) =
            Answer(asked, Said.Two(side(here), side, by, answer, matched, apart = held.apart(one, other)), drawn.basis(), days.points(track, drawn.over, drawn.first, drawn.last))
        // The page of the whole health looks at the same weeks, and at all numbers together.
        days.moved(track, one.last().app).takeIf { q.span == null && q.only.isEmpty() }?.let { moved ->
            val earlier = track.less(side(here).amount!!, moved.by)
            return told(side(there).copy(amount = earlier), held.by(track, side(here).amount, earlier), moved.answer, matched = true)
        }
        val by = held.by(track, side(here).amount, side(there).amount)
        // Who runs twice a week has eight days of it in four.
        val least = if (track.about is About.Workouts && !track.none) LEAST else minOf(MIN_OF_PERIOD, ((last - first + 1) / 2).toInt()).coerceAtLeast(LEAST)
        val beside = held.beside(track, one, other, least, least, (last - before).toInt())
        return told(side(there), by, held.answer(beside, by, beside.told()))
    }

    /** By how much it changed from the beginning of a time to its end. */
    private fun change(q: Question, track: Track): Answer {
        val (from, last) = days.span(q)
        val first = maxOf(from ?: Long.MIN_VALUE, track.begun ?: return days.nothing(q, track))
        // Around one day: the week before it against the week from it on.
        if (from == last) return weeks(q, track, last, minOf(last + 6, today), last - 7, last - 1)
        if (track.key in SCALES) return ofScale(q, track, first, last, lately = true)
        if (!track.kind.exact) return if (last - first + 1 >= 2 * WEEKS) trend(q.copy(span = span(first, last)), track) else trend(q, track)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        if (chosen.days.size < 2) return days.nothing(q, track, if (chosen.days.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, chosen.days.size, 2)
        val (one, other) = chosen.days.last() to chosen.days.first()
        fun side(day: Day) = Side(day.amount, null, 1, Basis(day.day, day.day, 1, 1, mapOf(day.app to 1)))
        val said = Said.Two(side(one), side(other), held.by(track, one.amount, other.amount), apart = one.source != other.source)
        return Answer(days.told(q, chosen.first, chosen.last), said, chosen.basis(), days.points(track, chosen.days, chosen.first, chosen.last))
    }

    private fun span(first: Long, last: Long) = Span(LocalDate.ofEpochDay(first), LocalDate.ofEpochDay(last))

    // ---------------------------------------------------------------- The scale

    /** The weight and the fat go by a trend of their own, for the water in a body alone moves them by a kilo from one day to the next. */
    private fun ofScale(q: Question, track: Track, first: Long, last: Long, lately: Boolean = false): Answer {
        val all = trend(track, last)
        fun change(from: Long) = ScaleTrend.change(all, LocalDate.ofEpochDay(last), (last - from + 1).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
        val change = change(first)
        val there = track.days(first, last)
        if (change == null) return days.nothing(q, track, if (there.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, there.size, ScaleTrend.FIRM_DAYS)
        fun side(day: ScaleTrend.Day) = Side(Amount(ScaleTrend.tenths(day.trend)), null, 1, day.day.toEpochDay().let { Basis(it, it, 1, 1) })
        val weeks = if (lately && last == today && last - first >= 2 * WEEKS) change(last - WEEKS + 1)?.let { Said.Moved(Amount(it.by), told(track, it)) } else null
        val said = Said.Two(side(change.to), side(change.from), Amount(change.by), told(track, change), lately = weeks)
        val drawn = track.days(minOf(first, change.from.day.toEpochDay()), last)
        return Answer(days.told(q, first, last), said, Basis(first, last, there.size, (last - first + 1).toInt(), there.groupingBy { it.app }.eachCount()), days.points(track, drawn, drawn.first().day, last))
    }

    /** Whether the weight or the fat changed from one day to another, by the trend that its own page goes by. */
    private fun scales(track: Track, from: Long, to: Long): Habits.Answer? {
        val (first, last) = minOf(from, to) to maxOf(from, to)
        val trend = trend(track, last)
        val change = ScaleTrend.Change(trend.lastOrNull { it.day.toEpochDay() <= first } ?: return null, trend.lastOrNull() ?: return null)
        if (change.days < ScaleTrend.APART) return null
        val answer = told(track, change)
        return if (from <= to || answer == Habits.Answer.UNKNOWN) answer else if (answer == Habits.Answer.HIGHER) Habits.Answer.LOWER else Habits.Answer.HIGHER
    }

    private fun told(track: Track, change: ScaleTrend.Change): Habits.Answer {
        val changed = if (track.key == HealthNumbers.WEIGHT.key) ScaleTrend.weightChanged(change) else ScaleTrend.fatChanged(change)
        return if (!changed) Habits.Answer.UNKNOWN else if (change.by > 0) Habits.Answer.HIGHER else Habits.Answer.LOWER
    }

    private fun trend(track: Track, until: Long): List<ScaleTrend.Day> = ScaleTrend.days(track.days(null, until).map { ScaleTrend.Reading(it.date.atTime(NOON, 0), it.value) })

    private companion object {
        /** What only a trend says something of, see [ScaleTrend]. */
        val SCALES = setOf<String?>(HealthNumbers.WEIGHT.key, HealthNumbers.BODY_FAT.key)
        const val WEEKS = FourWeeks.DAYS.toLong()
        const val MIN_OF_PERIOD = Habits.MIN_OF_PERIOD
        const val NOON = 12
    }
}
