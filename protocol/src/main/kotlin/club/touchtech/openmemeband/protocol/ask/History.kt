package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.ask.AskData.Workout
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthLimits
import club.touchtech.openmemeband.protocol.overview.NumberKind
import java.time.LocalDate

/** What [data] has, as a question needs it: each number from whoever tells most of it, which days were as somebody asks for, and what is a good one. */
internal class History(val data: AskData) {
    val today: Long = data.now.today.toEpochDay()
    val usuals: Usuals = Usuals(this)

    /** What one app told of a number from one day to another. */
    private class Told(val first: Long, val last: Long, val days: List<Day>)

    private val told = HashMap<Triple<String, String?, Set<HomePressure.Part>?>, Told>()

    /** The number that goes by [key], or only what was measured of it in these [parts] of the day. */
    fun number(key: String, parts: Set<HomePressure.Part>? = null): Track {
        val number = AskNumbers.number(key)
        val counts = number.told == NumberKind.Told.DAYS
        val begun = if (counts) data.begun else data.sources(key).minOfOrNull { it.first }
        return Track(About.Number(key), key, AskNumbers[key], number, begun, none = counts, AskNumbers.ofTheMorning(key)) { first, last -> days(key, first, last, parts) }
    }

    /** The workouts [about], or only those that pass [limit]: how many a day had, or its [About.Workouts.figure]. */
    fun workouts(about: About.Workouts, part: HomePressure.Part? = null, limit: Limit.Value? = null): Track {
        val figure = about.figure
        val byDay = workouts(about.sport, part, limit).groupBy { it.day }
        val adds = figure == null || figure.adds
        val number = NumberKind(if (figure == null) "workouts" else "workouts.$figure", HealthArea.FITNESS, wholeDay = adds)
        val kind = AskNumbers.Kind(AskNumbers.Days.DAY, null, if (figure == Figure.PACE) AskNumbers.Good.LESS else AskNumbers.Good.MORE, adds)
        return Track(about, null, kind, number, data.begun, none = adds) { first, last ->
            byDay.filterKeys { it in first..last }.mapNotNull { (day, its) -> its.figure(figure)?.let { Day(day, it, weight = its.weight(figure)) } }.sortedBy { it.day }
        }
    }

    fun workouts(sport: String?, part: HomePressure.Part? = null, limit: Limit.Value? = null): List<Workout> = data.workouts.filter { workout ->
        workout.day <= today && workout.isOf(sport) && (part == null || HomePressure.part(workout.at) == part) &&
            (limit == null || (limit.figure ?: Figure.TIME).let { figure -> workout.figure(figure)?.let { limit.holds(figure.written(it)) } } == true)
    }

    /** On which days the user measured, or noted, what [track] is of, and how many times. That there was none of it on a day is known, unlike how much it was. */
    fun measured(track: Track): Track {
        val kind = AskNumbers.Kind(track.kind.days, Measure.TIMES, AskNumbers.Good.MORE, adds = true)
        return Track(track.about, null, kind, NumberKind("measured", track.number.area), track.begun, none = true, track.ofTheMorning) { first, last ->
            track.days(first, last).map { Day(it.day, if (track.pressure) it.weight else if (it.value > 0 || !track.kind.adds) 1.0 else 0.0, app = it.app, source = it.source) }
        }
    }

    /** Whether each day, or each night, was so (1) or not (0). It is told on the morning after. */
    fun tag(about: About.Tag): Track {
        val kind = AskNumbers.Kind(AskNumbers.ofTag(about.key), null, AskNumbers.Good.NEITHER, adds = true)
        val night = kind.days == AskNumbers.Days.NIGHT
        val days = data.tags.mapNotNull { (day, tags) -> tags[about.key]?.let { Day(if (night) day else day - 1, if (it == about.there) 1.0 else 0.0) } }.sortedBy { it.day }
        return Track(about, null, kind, NumberKind("tag", HealthArea.MIND), days.firstOrNull()?.day, ofTheMorning = night) { first, last -> days.filter { it.day in first..last } }
    }

    fun track(about: About, part: HomePressure.Part? = null, limit: Limit.Value? = null): Track? = when (about) {
        is About.Number -> number(about.key, part?.let(::setOf))
        is About.Workouts -> workouts(about, part, limit)
        is About.Tag -> tag(about)
        About.Goals, About.Everything -> null
    }

    /** The days of [track] from [first], or from the first there is, to [last] that are all of [only]. Null when it never was known. */
    fun choose(track: Track, first: Long?, last: Long, only: List<Which> = emptyList()): Chosen? {
        val begun = track.begun ?: return null
        val from = maxOf(begun, first ?: begun)
        val some = only.any { it !is Which.Part }
        if (from > last) return Chosen(track, first ?: last, last, emptyList(), 0, cut = true, some, today)
        // The part of a day was looked at when it was read.
        val tests = only.filter { it !is Which.Part }.map { test(it, track, from, last) }
        fun counts(day: Long) = tests.all { it(day) == true }
        val days = track.days(from, last).filter { counts(it.day) }
        val known = days.any { it.day == today }
        val wanted = if (tests.isEmpty()) (last - from + 1).toInt() - if (last == today && !known) 1 else 0 else (from..last).count { (it != today || known) && counts(it) }
        return Chosen(track, from, last, days, wanted, cut = first != null && first < begun, some, today) { (from..last).filter(::counts) }
    }

    /** The same of a [span]. What a body weighs on a day is what it weighed the last time by then. */
    fun choose(track: Track, span: Span, only: List<Which> = emptyList()): Chosen? {
        val (first, last) = span.first?.toEpochDay() to span.last.toEpochDay()
        val chosen = choose(track, first, last, only)
        if (chosen == null || chosen.days.isNotEmpty() || first != last || !track.kind.exact || only.isNotEmpty()) return chosen
        val day = track.newest(last)?.day ?: return chosen
        return choose(track, day, day)
    }

    /** Tells of each day of [track] from [first] to [last] whether it was [which]. Null where nobody knows. */
    fun test(which: Which, track: Track, first: Long, last: Long): (Long) -> Boolean? {
        // What came before a night was on the day before the one it ended on.
        val back = if (track.ofTheMorning) 1L else 0L
        return when (which) {
            is Which.Weekdays -> {
                val evening = if (track.kind.days == AskNumbers.Days.NIGHT && !which.weekend && !which.week) 1L else 0L
                { day -> LocalDate.ofEpochDay(day - evening).dayOfWeek in which.days }
            }
            is Which.Kind -> { day -> data.calendar?.let { it.kind(LocalDate.ofEpochDay(day)) == which.kind } }
            Which.Holiday -> { day -> holiday(LocalDate.ofEpochDay(day)) }
            is Which.Tag -> { day -> data.tags[day - back + 1]?.get(which.key)?.let { it == which.there } }
            is Which.Workouts -> {
                val days = workouts(which.sport).mapTo(HashSet()) { it.day };
                { day -> (day - back).let { on -> if (on in days) which.there else if (on < (data.begun ?: Long.MAX_VALUE) || on == today) null else !which.there } }
            }
            is Which.Part -> { _ -> null }
            is Which.Number -> {
                val other = number(which.key)
                val shift = if (other.ofTheMorning) 0L else back
                val days = other.days(first - shift, last - shift).associateBy { it.day };
                { day -> days[day - shift]?.let { passes(which.limit, other, it) } }
            }
        }
    }

    private fun holiday(date: LocalDate): Boolean {
        val kept = data.calendar?.holidays.orEmpty().ifEmpty { NATIONAL }
        return kept.any { it.date(date.year) == date }
    }

    /** Whether [day] is as [limit] asks for. Null when nobody can tell, or not yet. */
    fun passes(limit: Limit, track: Track, day: Day): Boolean? {
        val value = fixed(limit, track)
        val open = track.wholeDay && day.day == today
        if (value == null) return usuals.place(track, day)?.let { place -> (limit as? Limit.Word)?.of(track.kind.good)?.let { place in it } }
        if (!open) return value.holds(track, day)
        val so = track.written(day.value)
        // What a day has so far only grows, but for its lowest pulse.
        return when {
            track.key == "hr_min" -> value.holds(Double.NEGATIVE_INFINITY, so)
            track.grows -> value.holds(so, Double.POSITIVE_INFINITY)
            else -> null
        }
    }

    /** The same of what [days] have on average, the first of which is [first]. */
    fun passes(limit: Limit, track: Track, days: List<Day>, first: Long): Boolean? {
        val average = track.average(days) ?: return null
        fixed(limit, track)?.let { return it.holds(track, Day(first, average.value, average.lower)) }
        return usuals.ofAverage(track, days, first)?.place?.let { place -> (limit as? Limit.Word)?.of(track.kind.good)?.let { place in it } }
    }

    /** The number that [limit] stands for, where it isn't what is usual on each day. */
    fun fixed(limit: Limit, track: Track): Limit.Value? = when (limit) {
        is Limit.Value -> limit
        Limit.Word.GOAL -> data.goals[track.key]?.let { Limit.Value(Limit.Than.AT_LEAST, it) }
        Limit.Word.NO_GOAL -> data.goals[track.key]?.let { Limit.Value(Limit.Than.LESS, it) }
        Limit.Word.HIGH, Limit.Word.LOW, Limit.Word.GOOD, Limit.Word.BAD -> published(limit as Limit.Word, track.key)
    }

    /** What a word means where something is published for everybody, or where the user gives marks from 1 to 5. */
    private fun published(word: Limit.Word, key: String?): Limit.Value? {
        fun least(value: Number) = Limit.Value(Limit.Than.AT_LEAST, value.toDouble())
        fun under(value: Number) = Limit.Value(Limit.Than.LESS, value.toDouble())
        val good = word == Limit.Word.GOOD
        return when (key) {
            "sleep" -> if (good) least(HealthLimits.SLEEP_MINUTES) else if (word == Limit.Word.HIGH) null else under(HealthLimits.SLEEP_MINUTES)
            "cpap_use" -> if (good) least(HealthLimits.CPAP_MINUTES) else if (word == Limit.Word.HIGH) null else under(HealthLimits.CPAP_MINUTES)
            "pressure", "systolic", "diastolic" -> {
                val limit = (if (key == "diastolic") HomePressure.DIASTOLIC_LIMIT else HomePressure.SYSTOLIC_LIMIT)
                val lower = HomePressure.DIASTOLIC_LIMIT.toDouble().takeIf { key == "pressure" }
                if (word == Limit.Word.LOW) null else (if (good) under(limit) else least(limit)).copy(lower = lower)
            }
            "readiness" -> if (good || word == Limit.Word.HIGH) least(Readiness.READY_FROM) else under(Readiness.STEADY_FROM)
            in MARKS -> if (good || word == Limit.Word.HIGH) least(4) else Limit.Value(Limit.Than.AT_MOST, 2.0)
            else -> null
        }
    }

    private fun days(key: String, first: Long, last: Long, parts: Set<HomePressure.Part>?): List<Day> {
        val sources = data.sources(key).filter { it.first <= last }
        val told = sources.map { it to told(key, it.app, first, last, parts) }.filter { (_, days) -> days.isNotEmpty() }
        if (told.size < 2) return told.singleOrNull()?.second.orEmpty()
        val own = told.firstOrNull { (source, _) -> source.app == null }?.second?.takeIf { days -> leads(days, told.map { it.second }, last - first + 1) }
        val byMost = told.sortedWith(compareByDescending<Pair<AskData.Source, List<Day>>> { it.second === own }.thenByDescending { it.second.size }.thenBy { it.first.app != null }.thenByDescending { it.first.days })
        // The others only tell of the days before and after.
        val all = ArrayList(byMost.first().second)
        byMost.drop(1).forEach { (_, days) ->
            val (from, to) = all.first().day to all.last().day
            all.addAll(0, days.filter { it.day < from })
            all.addAll(days.filter { it.day > to })
        }
        return all
    }

    /** Whether to go by this app's [own] devices, of [length] days, whoever else tells of more: the same as in the overview for its four weeks. */
    private fun leads(own: List<Day>, all: List<List<Day>>, length: Long): Boolean {
        val since = own.first().day
        val most = all.maxOf { days -> days.count { it.day >= since } }
        return own.size * WEEKS >= OWN_DAYS * minOf(length, WEEKS) && own.size * WEEKS >= OWN_DAYS * most
    }

    private fun told(key: String, app: String?, first: Long, last: Long, parts: Set<HomePressure.Part>?): List<Day> {
        val before = told[Triple(key, app, parts)]
        val there = before?.takeIf { it.first <= first && it.last >= last } ?: run {
            val from = minOf(first, before?.first ?: first)
            val to = maxOf(last, before?.last ?: last)
            Told(from, to, read(key, app, from, to, parts)).also { told[Triple(key, app, parts)] = it }
        }
        return if (there.first == first && there.last == last) there.days else there.days.filter { it.day in first..last }
    }

    private fun read(key: String, app: String?, first: Long, last: Long, parts: Set<HomePressure.Part>?): List<Day> {
        fun whose(source: String?) = if (app == null) source else "app:$app"
        if (key in AskNumbers.PRESSURES) {
            val readings = data.pressures(app, first, last)
            val out = HomePressure.leftOut(readings)
            val counted = readings.filterIndexed { i, it -> out[i] == null && (parts == null || HomePressure.part(it.at) in parts) }
            return counted.groupBy { HomePressure.day(it.at).toEpochDay() }.toSortedMap().map { (day, of) ->
                val upper = of.map { it.systolic }.average()
                val lower = of.map { it.diastolic }.average()
                Day(day, if (key == "diastolic") lower else upper, lower.takeIf { key == "pressure" }, of.size.toDouble(), app, whose(null))
            }
        }
        // As the page of the CPAP has them: by the hours of each night.
        val hours = if (key == "cpap_events") data.days("cpap_use", app, first, last).associate { it.day to it.value } else null
        return data.days(key, app, first, last).filter { it.value.isFinite() }.map { Day(it.day, it.value, null, if (hours == null) 1.0 else hours[it.day] ?: 0.0, app, whose(it.source)) }
    }

    companion object {
        /** Days of these four weeks that make this app's own devices the ones to go by, as in the overview. */
        private const val OWN_DAYS = 10
        private const val WEEKS = 28L

        private val NATIONAL = BrazilHoliday.entries.filter { it.national }.toSet()

        /** What the user gives a mark from 1 to 5. */
        private val MARKS = setOf("rating", "energy", "mood")
    }
}

/** Where a number is that this word stands for, when it goes by what is usual for the user. */
private fun Limit.Word.of(good: AskNumbers.Good): Set<Position>? = when (this) {
    Limit.Word.HIGH -> setOf(Position.ABOVE)
    Limit.Word.LOW -> setOf(Position.BELOW)
    Limit.Word.GOOD -> setOf(if (good == AskNumbers.Good.MORE) Position.ABOVE else if (good == AskNumbers.Good.LESS) Position.BELOW else Position.WITHIN)
    Limit.Word.BAD -> if (good == AskNumbers.Good.MORE) setOf(Position.BELOW) else if (good == AskNumbers.Good.LESS) setOf(Position.ABOVE) else setOf(Position.BELOW, Position.ABOVE)
    Limit.Word.GOAL, Limit.Word.NO_GOAL -> null
}

/** Whether a [day] of [track] is within it, as its number is written. Of a pressure one of the two is enough to be over, and both have to be under. */
internal fun Limit.Value.holds(track: Track, day: Day): Boolean {
    val value = track.written(day.value)
    val lower = lower
    if (day.lower == null || lower == null) {
        // A time of the evening is before one past midnight.
        return if (track.kind.clock) copy(value = track.place(this.value), to = to?.let(track::place)).holds(track.place(value)) else holds(value)
    }
    val under = copy(value = lower, to = lowerTo).holds(track.written(day.lower))
    return if (rises) holds(value) || under else holds(value) && under
}

/** How far [amount] of [track] is from being within it: 0 or less where it is. Of a pressure one of the two is enough to be over, and both have to be under. */
internal fun Limit.Value.gap(track: Track, amount: Amount): Double {
    fun gap(told: Double, from: Double, to: Double) = if (than == Limit.Than.BETWEEN) maxOf(from - told, told - to) else if (rises) from - told else told - from
    val upper = gap(track.place(amount.value), track.place(value), track.place(to ?: value))
    if (amount.lower == null || lower == null) return upper
    val under = gap(amount.lower, lower, lowerTo ?: lower)
    return if (rises) minOf(upper, under) else maxOf(upper, under)
}

internal fun Limit.Value.holds(told: Double): Boolean = when (than) {
    Limit.Than.MORE -> told > value
    Limit.Than.AT_LEAST -> told >= value
    Limit.Than.LESS -> told < value
    Limit.Than.AT_MOST -> told <= value
    Limit.Than.BETWEEN -> told >= value && told <= (to ?: value)
}

/** Whether all numbers from [least] to [most] are within it, or none of them is. Null where it is so only for some. */
internal fun Limit.Value.holds(least: Double, most: Double): Boolean? {
    val so = holds(least)
    if (so != holds(most)) return null
    return if (!so && than == Limit.Than.BETWEEN && least < value && most > (to ?: value)) null else so
}

/** Whether more of it brings somebody nearer to what it asks for. */
internal val Limit.Value.rises: Boolean get() = than == Limit.Than.MORE || than == Limit.Than.AT_LEAST
