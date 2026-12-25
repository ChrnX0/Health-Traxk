package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * How many sets each muscle had in a week, from what was written down in a [StrengthLog].
 *
 * A set counts one for the muscles that do the work of the exercise and half for those that help. Of three ways to count the sets that only help (whole,
 * half or not at all), this is the one that best went along with how much a muscle grew and how much stronger it got, in 67 studies with 2,058 people
 * (Pelland et al. 2026, https://doi.org/10.1007/s40279-025-02344-w). A warm-up counts nothing: a number of sets says how much training there was when they are
 * taken to failure or near it (Baz-Valle et al. 2021, https://doi.org/10.1519/JSC.0000000000002776). How hard each of the others was isn't written down, so they
 * all count the same.
 */
public object MuscleSets {
    /** From this many sets in a week on, muscles grew more in the reviews behind the American College of Sports Medicine's 2026 position stand (https://doi.org/10.1249/MSS.0000000000003897). */
    public const val MORE_GROWTH: Int = 10

    /** Some [sets] of an [exercise]. */
    public data class Part(val exercise: String, val sets: Int)

    /** What a [muscle] had in a week: it did the work of the exercises in [main], on that many [days], and helped in those of [help]. */
    public data class Got(val muscle: Muscle, val main: List<Part>, val help: List<Part>, val days: Int) {
        /** Its sets, counted in halves. */
        val halves: Int = 2 * main.sumOf { it.sets } + help.sumOf { it.sets }
    }

    /** All that was written down in a week: [got] has each muscle that had anything, and [unknown] the exercises that nobody knows what they train. */
    public data class Week(val window: TrendWindow, val sessions: Int, val sets: Int, val got: List<Got>, val unknown: List<Part>) {
        /** The muscles that a week is asked about and that had nothing. */
        val none: List<Muscle> = Muscle.entries.filter { m -> m.asked && got.none { it.muscle == m } }

        public fun of(muscle: Muscle): Got? = got.firstOrNull { it.muscle == muscle }
    }

    /**
     * Each calendar week from the one of the first of [sessions] to the one holding [today], the empty ones too. A session is of the day it began, and one
     * without sets, kept for its note, or with nothing but warm-ups is none. [trains] says what an exercise trains by its name, or null when that isn't known.
     */
    public fun weeks(sessions: List<StrengthLog.Session>, today: LocalDate, firstDay: DayOfWeek, zone: ZoneId, trains: (String) -> Trained? = ExerciseMuscles::of): List<Week> {
        val done = sessions.map { it.work() }.filter { it.setCount > 0 }.sortedBy { it.start }.map { s -> Done(Instant.ofEpochSecond(s.start).atZone(zone).toLocalDate(), s) }
        // An exercise has one name, the one it was given last, and is looked up once.
        val names = done.flatMap { d -> d.session.exercises.map { StrengthLog.key(it.name) to it.name.trim() } }.toMap()
        val trained = names.mapValues { (_, name) -> trains(name) }
        val last = TrendWindow.weeks(today, 0, firstDay)
        val back = done.firstOrNull()?.let { ChronoUnit.WEEKS.between(TrendWindow.weeks(it.day, 0, firstDay).start, last.start) } ?: 0L
        val byWeek = done.groupBy { TrendWindow.weeks(it.day, 0, firstDay).start }
        return (back.coerceAtLeast(0L) downTo 0L).map { i ->
            val window = TrendWindow(last.start.minusWeeks(i), last.end.minusWeeks(i))
            week(window, byWeek[window.start].orEmpty(), names, trained)
        }
    }

    private class Done(val day: LocalDate, val session: StrengthLog.Session)

    private fun week(window: TrendWindow, done: List<Done>, names: Map<String, String>, trained: Map<String, Trained?>): Week {
        val sets = done.flatMap { d -> d.session.exercises.filter { it.sets.isNotEmpty() }.map { StrengthLog.key(it.name) to (d.day to it.sets.size) } }.groupBy({ it.first }, { it.second })

        // The one with the most sets first, and of two with as many the one that was done first.
        fun parts(exercises: Collection<String>) = exercises.map { Part(names.getValue(it), sets.getValue(it).sumOf { (_, n) -> n }) }.sortedByDescending { it.sets }
        val got = Muscle.entries.mapNotNull { muscle ->
            val main = sets.keys.filter { muscle in trained[it]?.main.orEmpty() }
            val help = sets.keys.filter { muscle in trained[it]?.help.orEmpty() && it !in main }
            if (main.isEmpty() && help.isEmpty()) null else Got(muscle, parts(main), parts(help), main.flatMap { sets.getValue(it) }.distinctBy { (day, _) -> day }.size)
        }
        return Week(window, done.size, done.sumOf { it.session.setCount }, got, parts(sets.keys.filter { trained[it] == null }))
    }
}
