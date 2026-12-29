package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Scale
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import java.time.LocalDate
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.sign

/**
 * Answers what holds a [Track] against itself at another time, some of its days against the others, or it against another number. Two averages always differ:
 * whether that is more than such days differ anyway is said by the one account that the discoveries and the four weeks go by ([TwoGroups]).
 */
internal class Compared(private val history: History, private val days: OfDays) {
    private val data = history.data
    private val today = history.today

    fun answer(q: Question, track: Track): Answer? = when (q.want) {
        Want.AGAINST -> if (q.span != null && q.than != null) against(q, track, q.span, q.than) else null
        Want.TREND -> trend(q, track)
        Want.CHANGE -> change(q, track)
        Want.GROUPS -> q.beside?.let { groups(q, track, it) }
        Want.TOGETHER -> q.other?.let { history.track(it) }?.let { together(q, track, it) }
        Want.CAUSES -> causes(q, track)
        else -> null
    }

    // ---------------------------------------------------------------- What a difference is worth

    private fun scale(track: Track, days: List<Day>): Scale? {
        MEASURES[track.key]?.let { return it.scale }
        val noticeable = track.number.noticeable ?: DayNumbers.worth(days.map { it.value }) ?: return null
        return Scale(noticeable / 2, noticeable, track.number.carry, ofClock = track.kind.clock)
    }

    /**
     * How the days of [one] lie above those of [other], [reach] days from them at most, held against each other as nights with a habit are against those without.
     * [alike] says whether days of work only count against days of work. Null where there are too few of either.
     */
    private fun held(track: Track, one: List<Day>, other: List<Day>, least: Int, leastOther: Int, reach: Int, alike: Boolean = true): TwoGroups.Compared? {
        val scale = scale(track, one + other) ?: return null
        val all = one + other
        val lengths = if (scale.byLength && all.isNotEmpty()) history.number("sleep").days(all.minOf { it.day }, all.maxOf { it.day }).associate { it.day to it.value } else emptyMap()
        fun points(days: List<Day>) = days.filter { it.day !in data.unusual }.mapNotNull { day ->
            val value = scale.scaled(day.value).takeIf { it.isFinite() } ?: return@mapNotNull null
            val length = if (scale.byLength) lengths[day.day] ?: return@mapNotNull null else 0.0
            TwoGroups.Point(day.day, alike && data.calendar.works(day.day) == false, day.source, value, length)
        }
        return TwoGroups.compare(scale, points(one), points(other), least, leastOther, reach)
    }

    private fun side(track: Track, chosen: Chosen, of: List<Day> = chosen.over) = Side(track.average(of), track.total(of), of.size, chosen.basis(of))

    /** How much more [one] is than [other], as whoever takes the one from the other on the page gets it. */
    private fun by(track: Track, one: Amount?, other: Amount?): Amount? {
        if (one == null || other == null) return null
        fun apart(one: Double, other: Double): Double {
            val by = AskNumbers.written(track.key, one) - AskNumbers.written(track.key, other)
            return if (track.kind.clock) by.IEEErem(Track.DAY_MINUTES) else by
        }
        return Amount(apart(one.value, other.value), if (one.lower != null && other.lower != null) apart(one.lower, other.lower) else null)
    }

    /** What [answer] is worth beside the difference [by] that the page shows: where the two go different ways nobody can tell. */
    private fun sure(answer: Habits.Answer?, by: Amount?): Habits.Answer = when (answer) {
        Habits.Answer.HIGHER -> if (by != null && by.value.sign < 0) Habits.Answer.UNKNOWN else answer
        Habits.Answer.LOWER -> if (by != null && by.value.sign > 0) Habits.Answer.UNKNOWN else answer
        null -> Habits.Answer.UNKNOWN
        else -> answer
    }

    private fun apart(one: List<Day>, other: List<Day>): Boolean = one.isNotEmpty() && other.isNotEmpty() && one.none { day -> other.any { it.source == day.source } }

    // ---------------------------------------------------------------- One time against another

    private fun against(q: Question, track: Track, span: Span, than: Span): Answer {
        val here = history.choose(track, span.first?.toEpochDay(), span.last.toEpochDay(), q.only)
        val there = history.choose(track, than.first?.toEpochDay(), than.last.toEpochDay(), q.only)
        if (here == null || there == null || here.days.isEmpty() && there.days.isEmpty()) return days.nothing(q, track)
        // What a day has so far is held against nothing but itself.
        val (one, other) = here.over to there.over
        val sides = side(track, here) to side(track, there)
        val by = by(track, sides.first.amount, sides.second.amount)
        val answer = if (one.size < 2 || other.size < 2) null else if (track.key in SCALES) sure(scales(track, there.last, here.last), by) else {
            val reach = (one + other).let { all -> all.maxOf { it.day } - all.minOf { it.day } }.toInt()
            sure(same(one, other) ?: held(track, one, other, LEAST, LEAST, reach)?.told(SURE)?.answer, by)
        }
        val said = Said.Two(sides.first, sides.second, by, answer, apart = apart(one, other))
        // The two in a row, where they are close enough to be seen as one time.
        val all = (other + one).distinctBy { it.day }.sortedBy { it.day }
        return Answer(q, said, points = if (all.isEmpty()) emptyList() else days.points(track, all, all.first().day, all.last().day))
    }

    /** Days that are all the same number, on both sides, tell so without any account. */
    private fun same(one: List<Day>, other: List<Day>): Habits.Answer? =
        Habits.Answer.ALIKE.takeIf { one.size >= LEAST && other.size >= LEAST && (one + other).map { it.value }.distinct().size == 1 }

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

    /** Whether it has been changing: four weeks against the four before them or, of a longer time, its last four against its first. */
    private fun trend(q: Question, track: Track): Answer {
        val (first, last) = days.span(q, WEEKS)
        if (track.key in SCALES) return ofScale(q, track, first ?: track.begun ?: today, last)
        val length = first?.let { last - it + 1 }
        return if (length == null || length >= 2 * WEEKS) {
            val from = first ?: track.begun ?: return days.nothing(q, track)
            if (last - from + 1 < 2 * WEEKS) weeks(q, track, from, last, from - (last - from + 1), from - 1) else weeks(q, track, last - WEEKS + 1, last, from, from + WEEKS - 1, whole = from)
        } else {
            weeks(q, track, first, last, first - length, first - 1)
        }
    }

    /** The days from [first] to [last] against those from [before] to [until]. What was in between is drawn too, where it is the end of a [whole] time that is held against its beginning. */
    private fun weeks(q: Question, track: Track, first: Long, last: Long, before: Long, until: Long, whole: Long? = null): Answer {
        val here = history.choose(track, first, last, q.only)
        val there = history.choose(track, before, until, q.only)
        val asked = q.copy(span = q.span ?: Span(LocalDate.ofEpochDay(first), LocalDate.ofEpochDay(last)), than = Span(LocalDate.ofEpochDay(before), LocalDate.ofEpochDay(until)))
        if (here == null || there == null || here.days.isEmpty()) return days.nothing(asked, track)
        val (one, other) = here.over to there.over
        // One is enough to say what it was, but not that anything changed.
        if (other.isEmpty()) return days.nothing(asked, track, Said.Nothing.Why.TOO_FEW, 0, MIN_OF_PERIOD)
        val sides = side(track, here) to side(track, there)
        val by = by(track, sides.first.amount, sides.second.amount)
        // The page of the whole health looks at the same weeks, and at all numbers together.
        val view = days.view(track)?.takeIf { q.span == null && q.only.isEmpty() && it.source == one.last().app }?.change
        // Who runs twice a week has eight days of it in four.
        val least = if (track.about is About.Workouts && !track.none) LEAST else minOf(MIN_OF_PERIOD, ((last - first + 1) / 2).toInt()).coerceAtLeast(LEAST)
        val answer = view?.answer ?: same(one, other) ?: held(track, one, other, least, least, (last - before).toInt())?.told(SURE)?.answer
        val drawn = history.choose(track, whole ?: before, last, q.only)!!
        return Answer(asked, Said.Two(sides.first, sides.second, by, sure(answer, by), apart = apart(one, other)), drawn.basis(), days.points(track, drawn.over, drawn.first, drawn.last))
    }

    /** By how much it changed from the beginning of a time to its end. */
    private fun change(q: Question, track: Track): Answer {
        val (from, last) = days.span(q)
        val first = maxOf(from ?: Long.MIN_VALUE, track.begun ?: return days.nothing(q, track))
        // Around one day: the week before it against the week from it on.
        if (from == last) return weeks(q, track, last, minOf(last + 6, today), last - 7, last - 1)
        if (track.key in SCALES) return ofScale(q, track, first, last, lately = true)
        if (!track.kind.exact) return if (last - first + 1 >= 2 * WEEKS) trend(q.copy(span = Span(LocalDate.ofEpochDay(first), LocalDate.ofEpochDay(last))), track) else trend(q, track)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        if (chosen.days.size < 2) return days.nothing(q, track, if (chosen.days.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, chosen.days.size, 2)
        val (one, other) = chosen.days.last() to chosen.days.first()
        fun side(day: Day) = Side(day.amount, null, 1, Basis(day.day, day.day, 1, 1, mapOf(day.app to 1)))
        val said = Said.Two(side(one), side(other), by(track, one.amount, other.amount), apart = one.source != other.source)
        return Answer(days.told(q, chosen.first, chosen.last), said, chosen.basis(), days.points(track, chosen.days, chosen.first, chosen.last))
    }

    /** The weight and the fat go by a trend of their own, for the water in a body alone moves them by a kilo from one day to the next. */
    private fun ofScale(q: Question, track: Track, first: Long, last: Long, lately: Boolean = false): Answer {
        val all = trend(track, last)
        fun change(from: Long) = ScaleTrend.change(all, LocalDate.ofEpochDay(last), (last - from + 1).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
        val change = change(first)
        val there = track.days(first, last)
        if (change == null) return days.nothing(q, track, if (there.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, there.size, ScaleTrend.FIRM_DAYS)
        fun side(day: ScaleTrend.Day) = Side(Amount(ScaleTrend.tenths(day.trend)), null, 1, day.day.toEpochDay().let { Basis(it, it, 1, 1) })
        val weeks = if (lately && last == today && last - first >= 2 * WEEKS) change(last - WEEKS + 1)?.let { Said.Moved(it.by, told(track, it)) } else null
        val said = Said.Two(side(change.to), side(change.from), Amount(change.by), told(track, change), lately = weeks)
        val drawn = track.days(minOf(first, change.from.day.toEpochDay()), last)
        return Answer(days.told(q, first, last), said, Basis(first, last, there.size, (last - first + 1).toInt(), there.groupingBy { it.app }.eachCount()), days.points(track, drawn, drawn.first().day, last))
    }

    // ---------------------------------------------------------------- Some days against the others

    private fun groups(q: Question, track: Track, beside: Which): Answer {
        if (beside is Which.Part) return byPart(q, track)
        discovered(q, track, beside)?.let { return it }
        val (first, last) = days.span(q, OfDays.YEAR)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        val so = history.test(beside, track, chosen.first, chosen.last)
        val (with, without) = chosen.over.mapNotNull { day -> so(day.day)?.let { day to it } }.partition { it.second }.let { (one, other) -> one.map { it.first } to other.map { it.first } }
        val asked = days.told(q, chosen.first, chosen.last)
        if (with.isEmpty() || without.isEmpty()) return days.nothing(asked, track, if (chosen.days.isEmpty()) Said.Nothing.Why.NOT_THEN else Said.Nothing.Why.TOO_FEW, minOf(with.size, without.size), LEAST)
        // Days of the week are days of work or off themselves.
        val alike = beside !is Which.Weekdays && beside !is Which.Kind && beside != Which.Holiday
        val told = held(track, with, without, Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS, alike)?.told(CLEAR)
        val drawn = days.points(track, chosen.over, chosen.first, chosen.last)
        if (told == null) {
            val sides = side(track, chosen, with) to side(track, chosen, without)
            val by = by(track, sides.first.amount, sides.second.amount)
            return Answer(asked, Said.Two(sides.first, sides.second, by, same(with, without) ?: Habits.Answer.UNKNOWN), chosen.basis(with + without), drawn)
        }
        val sides = Side(Amount(told.with), track.total(with), with.size, chosen.basis(with)) to Side(Amount(told.without), track.total(without), without.size, chosen.basis(without))
        val by = by(track, sides.first.amount, sides.second.amount)
        return Answer(asked, Said.Two(sides.first, sides.second, by, sure(told.answer, by), matched = true), chosen.basis(with + without), drawn)
    }

    /** What the page of the discoveries tells of the same: nights with something before them against nights without. */
    private fun discovered(q: Question, track: Track, beside: Which): Answer? {
        if (q.span != null || q.only.isNotEmpty()) return null
        val measure = MEASURES[track.key] ?: return null
        val (habit, there) = when (beside) {
            is Which.Tag -> beside.key to beside.there
            is Which.Workouts -> (if (beside.sport == null) "auto_workout" else if (beside.sport == Sports.WALK) "auto_walk" else return null) to beside.there
            else -> return null
        }
        val found = data.habits[habit] ?: return null
        val told = found.differences.firstOrNull { it.measure == measure } ?: return null
        val with = Side(Amount(told.with), known = found.with.size)
        val without = Side(Amount(told.without), known = found.without.size)
        val (one, other) = if (there) with to without else without to with
        val by = by(track, one.amount, other.amount)
        val answer = if (there || told.answer == Habits.Answer.ALIKE || told.answer == Habits.Answer.UNKNOWN) told.answer else if (told.answer == Habits.Answer.HIGHER) Habits.Answer.LOWER else Habits.Answer.HIGHER
        val asked = days.told(q, today - OfDays.YEAR + 1, today)
        return Answer(asked, Said.Two(one, other, by, sure(answer, by), matched = true), Basis(today - OfDays.YEAR + 1, today, with.known + without.known, OfDays.YEAR.toInt()))
    }

    /** The mornings, the afternoons and the evenings, of what is measured at any hour. */
    private fun byPart(q: Question, track: Track): Answer {
        val key = track.key ?: return days.nothing(q, track, Said.Nothing.Why.NOT_OF_IT)
        val (first, last) = days.span(q, OfDays.YEAR)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        if (chosen.days.isEmpty()) return days.nothing(q, track)
        val rows = HomePressure.Part.entries.mapNotNull { part ->
            val of = history.choose(history.number(key, part), first, last, q.only)?.over.orEmpty()
            track.average(of)?.let { Row(part = part, amount = it, known = of.size) }
        }
        return Answer(days.told(q, chosen.first, chosen.last), Said.Rows(rows), chosen.basis(), days.points(track, chosen.days, chosen.first, chosen.last))
    }

    // ---------------------------------------------------------------- What goes along with it

    private fun together(q: Question, track: Track, other: Track): Answer {
        val (first, last) = days.span(q, OfDays.YEAR)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        if (other.begun == null) return days.nothing(q.copy(about = other.about), other)
        // What a day brings shows in the night that follows it.
        val lag = if (track.ofTheMorning && !other.ofTheMorning) 1L else 0L
        val before = history.choose(other, first?.let { it - lag }, last) ?: return days.nothing(q.copy(about = other.about), other)
        fun of(track: Track, days: List<Day>) = days.map { it.value }.let { if (track.kind.clock && it.isNotEmpty()) TwoGroups.unrolled(it) else it }.let { values -> days.map { it.day }.zip(values).toMap() }
        val result = TwoMeasures.compare(of(other, before.over), of(track, chosen.over), lag.toInt())
        if (result.days == 0) return days.nothing(q, track, Said.Nothing.Why.TOO_FEW, 0, TwoMeasures.MIN_DAYS)
        val told = if (track.kind.clock) result.copy(whenHigh = result.whenHigh?.mod(Track.DAY_MINUTES), whenLow = result.whenLow?.mod(Track.DAY_MINUTES)) else result
        return Answer(days.told(q, chosen.first, chosen.last), Said.Together(told), chosen.basis().copy(known = result.days), days.points(track, chosen.over, chosen.first, chosen.last))
    }

    private fun causes(q: Question, track: Track): Answer {
        val span = q.span
        val day = span?.last?.toEpochDay()?.takeIf { span.first == span.last }
        // What it was like then goes first: nobody asks for a reason without a number in mind.
        val then = if (span == null) null else days.answer(q.copy(want = Want.AMOUNT, by = null), track)
        if (track.begun == null) return days.nothing(q, track)
        val found = MEASURES[track.key]?.let { discoveries(it, day) } ?: own(track, day)
        val asked = then?.question?.copy(want = Want.CAUSES) ?: days.told(q, today - OfDays.YEAR + 1, today)
        return Answer(asked, found.copy(day = then?.said as? Said.One), then?.basis, then?.points.orEmpty())
    }

    private fun discoveries(measure: Habits.Measure, day: Long?): Said.Causes {
        val all = data.habits.map { (habit, found) -> Triple(Which.Tag(habit), found, found.differences.firstOrNull { it.measure == measure }) }
        fun of(vararg answers: Habits.Answer) = all.filter { (_, _, told) -> told?.answer in answers }
        val causes = of(Habits.Answer.HIGHER, Habits.Answer.LOWER).sortedByDescending { (_, _, told) -> told!!.weight }.map { (which, found, told) ->
            val then = day?.let { if (it in found.with) true else if (it in found.without) false else data.tags[it]?.get(which.key) }
            Said.Cause(which, told!!.with, told.without, found.with.size, then)
        }
        return Said.Causes(causes, of(Habits.Answer.ALIKE).map { it.first }, all.count { (_, _, told) -> told == null || told.answer == Habits.Answer.UNKNOWN })
    }

    /** The same for a number that the discoveries don't look at. */
    private fun own(track: Track, day: Long?): Said.Causes {
        val chosen = history.choose(track, today - OfDays.YEAR + 1, today) ?: return Said.Causes(emptyList(), emptyList(), 0)
        val sports = data.workouts.filter { it.day >= chosen.first }.groupBy { it.sport }.filterValues { it.size >= Habits.MIN_NIGHTS }.keys
        val which = data.tags.values.flatMapTo(sortedSetOf()) { it.keys }.map { Which.Tag(it) } +
            (if (track.about is About.Workouts) emptyList() else listOf(Which.Workouts()) + sports.takeIf { it.size > 1 }.orEmpty().map { Which.Workouts(it) }) +
            if (data.calendar != null) Which.Kind(DayKind.OFF) else Which.Weekdays(Which.WEEKEND)
        val sides = which.filter { (it as? Which.Tag)?.key != (track.about as? About.Tag)?.key || it !is Which.Tag }.map { of ->
            val so = history.test(of, track, chosen.first, chosen.last)
            val (with, without) = chosen.over.mapNotNull { day -> so(day.day)?.let { day to it } }.partition { it.second }
            Triple(of, with.map { it.first }, held(track, with.map { it.first }, without.map { it.first }, Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS, alike = of is Which.Tag || of is Which.Workouts))
        }
        val told = sides.filter { it.third != null }
        // All that is told on one page is looked at together, or luck alone would bring a cause for everything.
        val limit = TwoGroups.limits(listOf(told.map { it.third!!.byLuck })).single()
        val answers = told.map { (of, with, held) -> Triple(of, with, held!!.told(limit)) }
        val noticeable = scale(track, chosen.over)?.noticeable ?: 1.0
        val causes = answers.filter { (_, _, it) -> it.answer == Habits.Answer.HIGHER || it.answer == Habits.Answer.LOWER }.sortedByDescending { (_, _, it) -> abs(it.by.value) / noticeable }
            .map { (of, with, it) -> Said.Cause(of, it.with, it.without, with.size, day?.let { on -> history.test(of, track, on, on)(on) }) }
        val alike = answers.filter { (_, _, it) -> it.answer == Habits.Answer.ALIKE }.map { it.first }
        return Said.Causes(causes, alike, sides.size - causes.size - alike.size)
    }

    private companion object {
        /** Numbers of a night that the discoveries look at. */
        val MEASURES: Map<String?, Habits.Measure> = Habits.Measure.entries.associateBy { HealthNumbers.of(it).key }

        /** What only a trend says something of, see [ScaleTrend]. */
        val SCALES = setOf<String?>(HealthNumbers.WEIGHT.key, HealthNumbers.BODY_FAT.key)
        const val WEEKS = FourWeeks.DAYS.toLong()
        const val MIN_OF_PERIOD = Habits.MIN_OF_PERIOD
        const val NOON = 12

        /** Days that each side needs for more than its average. */
        const val LEAST = 4

        /** How often luck alone may bring what is told, of one question that somebody asked... */
        const val SURE = 0.05

        /** ...and of one of the many that people try, one habit after another. */
        const val CLEAR = 0.01
    }
}
