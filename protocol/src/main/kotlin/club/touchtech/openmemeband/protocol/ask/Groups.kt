package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.TwoGroups
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import kotlin.math.abs

/** Answers what holds some days of a [Track] against the others, or it against another number, and what goes along with it. What a difference is worth is said by [Held]. */
internal class Groups(private val history: History, private val days: OfDays, private val held: Held) {
    private val data = history.data
    private val today = history.today

    fun answer(q: Question, track: Track): Answer? = when (q.want) {
        Want.GROUPS -> q.beside?.let { groups(q, listOf(track), it).single() }
        Want.TOGETHER -> q.other?.let { history.track(it) }?.let { together(q, track, it) }
        Want.CAUSES -> causes(q, track)
        else -> null
    }

    // ---------------------------------------------------------------- Some days against the others

    /** The days of a number that were so, and those that weren't. */
    private inner class Split(val q: Question, val chosen: Chosen, val with: List<Day>, val without: List<Day>, alike: Boolean) {
        val beside = held.beside(chosen.track, with, without, Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS, alike)
    }

    /** Each of [tracks] on the days that were [which] and on the others. */
    fun groups(q: Question, tracks: List<Track>, which: Which): List<Answer> {
        val found = tracks.map { track ->
            val asked = q.copy(about = track.about)
            // Either what another account says of it, or what is still to be judged.
            if (which is Which.Part) byPart(asked, track, which.part) to null else discovered(asked, track, which)?.let { it to null } ?: split(asked, track, which)
        }
        // Many numbers at once are looked at together. One alone is one of the many that people try, one habit after another.
        val judged = found.mapNotNull { it.second }
        val limits = if (tracks.size > 1) TwoGroups.limits(judged.map { it.beside.byLuck }) else judged.map { CLEAR / it.beside.byLuck.size.coerceAtLeast(1) }
        val told = judged.zip(limits).associate { (split, limit) -> split to told(split, limit) }
        return found.map { (answer, split) -> answer ?: told.getValue(split!!) }
    }

    private fun split(q: Question, track: Track, which: Which): Pair<Answer?, Split?> {
        val (first, last) = days.span(q, OfDays.YEAR)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track) to null
        val so = history.test(which, track, chosen.first, chosen.last)
        val (with, without) = chosen.over.mapNotNull { day -> so(day.day)?.let { day to it } }.partition { it.second }.let { (one, other) -> one.map { it.first } to other.map { it.first } }
        val asked = days.told(q, chosen.first, chosen.last)
        if (chosen.days.isEmpty()) return days.nothing(asked, track) to null
        if (with.isEmpty() || without.isEmpty()) return days.nothing(asked, track, Said.Nothing.Why.TOO_FEW, with.size, Habits.MIN_NIGHTS, without.size) to null
        // Days of the week are days of work or off themselves.
        val alike = which !is Which.Weekdays && which !is Which.Kind && which != Which.Holiday
        return null to Split(asked, chosen, with, without, alike)
    }

    private fun told(split: Split, limit: Double): Answer {
        val track = split.chosen.track
        val told = split.beside.told(limit)
        fun side(of: List<Day>, amount: Amount?) = Side(amount, track.total(of), of.size, split.chosen.part(of))
        // What the days with it would be without it, by the days around them that are like them in everything else, or only what each have on average.
        val one = side(split.with, told?.let { Amount(it[0].with, it.getOrNull(1)?.with) } ?: track.average(split.with))
        val other = side(split.without, told?.let { Amount(it[0].without, it.getOrNull(1)?.without) } ?: track.average(split.without))
        val by = held.by(track, one.amount, other.amount)
        val said = Said.Two(one, other, by, held.answer(split.beside, by, told), matched = told != null)
        return Answer(split.q, said, split.chosen.basis(split.with + split.without), days.points(track, split.chosen.over, split.chosen.first, split.chosen.last))
    }

    /** What the page of the discoveries tells of the same: nights with something before them against nights without. */
    private fun discovered(q: Question, track: Track, which: Which): Answer? {
        if (q.span != null || q.only.isNotEmpty()) return null
        val measure = Held.MEASURES[track.key] ?: return null
        val (habit, there) = when (which) {
            is Which.Tag -> which.key to which.there
            is Which.Workouts -> (if (which.sport == null) "auto_workout" else if (which.sport == Sports.WALK) "auto_walk" else return null) to which.there
            else -> return null
        }
        val found = data.habits[habit] ?: return null
        val told = found.differences.firstOrNull { it.measure == measure } ?: return null
        val with = Side(Amount(told.with), known = found.with.size)
        val without = Side(Amount(told.without), known = found.without.size)
        val (one, other) = if (there) with to without else without to with
        val by = held.by(track, one.amount, other.amount)
        val answer = if (there || told.answer == Habits.Answer.ALIKE || told.answer == Habits.Answer.UNKNOWN) told.answer else if (told.answer == Habits.Answer.HIGHER) Habits.Answer.LOWER else Habits.Answer.HIGHER
        val asked = days.told(q, today - OfDays.YEAR + 1, today)
        return Answer(asked, Said.Two(one, other, by, held.joined(listOf(answer), by), matched = true), Basis(today - OfDays.YEAR + 1, today, with.known + without.known, OfDays.YEAR.toInt()))
    }

    /** One part of the day against the rest of it, of what is measured at any hour, and what each part has. */
    private fun byPart(q: Question, track: Track, part: HomePressure.Part): Answer {
        val key = track.key ?: return days.nothing(q, track, Said.Nothing.Why.NOT_OF_IT)
        val (first, last) = days.span(q, OfDays.YEAR)
        val chosen = history.choose(track, first, last, q.only) ?: return days.nothing(q, track)
        if (chosen.days.isEmpty()) return days.nothing(q, track)
        fun of(parts: Set<HomePressure.Part>) = history.choose(history.number(key, parts), first, last, q.only)
        val asked = days.told(q, chosen.first, chosen.last)
        val (here, rest) = of(setOf(part)) to of(HomePressure.Part.entries.toSet() - part)
        val (one, other) = here?.over.orEmpty() to rest?.over.orEmpty()
        if (one.isEmpty() || other.isEmpty()) return days.nothing(asked, track, Said.Nothing.Why.TOO_FEW, one.size, Habits.MIN_NIGHTS, other.size)
        val rows = HomePressure.Part.entries.mapNotNull { each -> of(setOf(each))?.over.orEmpty().let { its -> track.average(its)?.let { Row(part = each, amount = it, known = its.size) } } }
        val beside = held.paired(track, one, other, Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS)
        val by = held.by(track, track.average(one), track.average(other))
        val said = Said.Two(
            Side(track.average(one), known = one.size, basis = here!!.part(one)), Side(track.average(other), known = other.size, basis = rest!!.part(other)),
            by, held.answer(beside, by, beside.told()), parts = rows,
        )
        return Answer(asked, said, chosen.basis(), days.points(track, chosen.days, chosen.first, chosen.last))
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
        val found = Held.MEASURES[track.key]?.let { discoveries(it, day) } ?: own(track, day)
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
        val sides = around(track, chosen.first).map { of ->
            val so = history.test(of, track, chosen.first, chosen.last)
            val (with, without) = chosen.over.mapNotNull { day -> so(day.day)?.let { day to it } }.partition { it.second }
            val alike = of is Which.Tag || of is Which.Workouts
            Triple(of, with.size, held.beside(track, with.map { it.first }, without.map { it.first }, Habits.MIN_NIGHTS, Habits.MIN_WITHOUT, Habits.REACH_DAYS, alike))
        }
        // All that is told on one page is looked at together, or luck alone would bring a cause for everything.
        val limit = TwoGroups.limits(listOf(sides.mapNotNull { (_, _, beside) -> beside.byLuck.firstOrNull() })).single()
        val told = sides.mapNotNull { (of, with, beside) -> beside.told(limit)?.first()?.let { Triple(of, with, it) } }
        val noticeable = held.noticeable(track, chosen.over) ?: 1.0
        val causes = told.filter { (_, _, it) -> it.answer == Habits.Answer.HIGHER || it.answer == Habits.Answer.LOWER }.sortedByDescending { (_, _, it) -> abs(it.by.value) / noticeable }
            .map { (of, with, it) -> Said.Cause(of, it.with, it.without, with, day?.let { on -> history.test(of, track, on, on)(on) }) }
        val alike = told.filter { (_, _, it) -> it.answer == Habits.Answer.ALIKE }.map { it.first }
        return Said.Causes(causes, alike, sides.size - causes.size - alike.size)
    }

    /** Whatever is known of the days since [first] that may go along with [track], but not itself. */
    private fun around(track: Track, first: Long): List<Which> {
        val tags = data.tags.values.flatMapTo(sortedSetOf()) { it.keys } - setOfNotNull((track.about as? About.Tag)?.key)
        val sports = data.workouts.filter { it.day >= first }.groupBy { it.sport }.filterValues { it.size >= Habits.MIN_NIGHTS }.keys.takeIf { it.size > 1 }.orEmpty()
        val workouts = if (track.about is About.Workouts) emptyList() else listOf(Which.Workouts()) + sports.map { Which.Workouts(it) }
        return tags.map { Which.Tag(it) } + workouts + if (data.calendar != null) Which.Kind(DayKind.OFF) else Which.Weekdays(Which.WEEKEND)
    }

    private companion object {
        /** How often luck alone may bring what is told of one habit, since people try one after another. */
        const val CLEAR = 0.01
    }
}
