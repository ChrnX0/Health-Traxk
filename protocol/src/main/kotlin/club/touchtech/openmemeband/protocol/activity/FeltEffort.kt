package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span

/**
 * How hard a workout was to whoever did it: one number for the whole of it, from 0, rest, to 10, the hardest effort they ever made. It needs no heart
 * rate, so it tells of strength and of games what the heart doesn't.
 *
 * Times the minutes, it adds up workouts of different kinds: over rides and basketball it went along with the points made from the heart rate (Foster et
 * al. 2001, https://pubmed.ncbi.nlm.nih.gov/11708692/), and 36 studies until 2016 looked at how well it holds (Haddad et al. 2017,
 * https://doi.org/10.3389/fnins.2017.00612). It is an opinion: one person's 7 says nothing about another's.
 */
public object FeltEffort {
    public val SCALE: IntRange = 0..10

    /**
     * It is meant to be asked half an hour after the end, so that the last effort doesn't weigh too much, and was about the same from one minute to these
     * many days later (Foster et al. 2021, https://doi.org/10.1123/ijspp.2020-0599). Nobody looked further.
     */
    public const val ASK_DAYS: Int = 14

    /** For how long after its end the app asks about a workout where nobody looked for it. The app's choice. */
    public const val REMIND_HOURS: Int = 48

    /** After so many questions in a row left without a number it no longer asks there. The app's choice. */
    public const val ENOUGH: Int = 3

    /** How many workouts one is held against. The app's choice. */
    public const val RECENT: Int = 12

    /** The number that a [workout] was given. */
    public data class Given(val workout: Span, val rating: Int)

    /** What was said at a moment to the question about a [workout]: a number, or none when the [rating] is null. */
    public data class Answer(val workout: Span, val rating: Int?, val at: Long)

    /** The [workout] to ask about. It is the [last] one if this too is left without a number. */
    public data class Question(val workout: Span, val last: Boolean)

    /** The workout that began at [start] and the number it was given. */
    public data class Rated(val start: Long, val rating: Int)

    /** The workouts [before] one, the oldest first, and how many of them were given a [lower] number, the [same] or a [higher] one. */
    public data class Against(val before: List<Rated>, val lower: Int, val same: Int, val higher: Int)

    /** Whether both are records of the same session: one may have given way to the other, as the phone's does to the band's. */
    public fun same(a: Span, b: Span): Boolean = a.start == b.start || SessionOverlap.same(a, b)

    /** The number of each of the [workouts], by when it began, also where it was given to another record of the [same] session. */
    public fun of(workouts: List<Span>, given: List<Given>): Map<Long, Int> {
        val own = given.associateBy { it.workout.start }
        return workouts.mapNotNull { w -> (own[w.start] ?: given.firstOrNull { same(it.workout, w) })?.let { w.start to it.rating } }.toMap()
    }

    /** The [rating] times the minutes of a workout of so many [seconds], whole as the screens tell them. */
    public fun points(rating: Int, seconds: Int): Int = rating * (seconds / 60)

    /** Whether a workout that ended at [end] is still recent enough to be asked about. */
    public fun canAsk(end: Long, now: Long): Boolean = now - end <= ASK_DAYS * 86_400L

    /**
     * Which of the [workouts] to ask about where nobody looked for it: the last one to end that has no answer yet. Whoever left [ENOUGH] in a row without a
     * number isn't asked, until they give one.
     */
    public fun question(workouts: List<Span>, answers: List<Answer>, now: Long): Question? {
        val left = answers.sortedBy { it.at }.takeLastWhile { it.rating == null }.size
        if (left >= ENOUGH) return null
        return workouts.filter { w -> now - w.end <= REMIND_HOURS * 3_600L && answers.none { same(it.workout, w) } }.maxByOrNull { it.end }
            ?.let { Question(it, last = left + 1 >= ENOUGH) }
    }

    /** Holds [mine] against the last [RECENT] of the [others] that began before it, or null when none did. */
    public fun against(mine: Rated, others: List<Rated>): Against? {
        val before = others.filter { it.start < mine.start }.sortedBy { it.start }.takeLast(RECENT)
        if (before.isEmpty()) return null
        return Against(before, before.count { it.rating < mine.rating }, before.count { it.rating == mine.rating }, before.count { it.rating > mine.rating })
    }
}
