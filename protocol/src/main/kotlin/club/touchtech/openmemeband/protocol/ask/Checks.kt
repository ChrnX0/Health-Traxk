package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate

/**
 * Tells whether it is as somebody asked, by the very numbers that their [Answer] shows: "corri 50 km em novembro?", "treino 3 vezes por semana?". What nobody
 * knows of may have been as well, and what today has still grows. [again] answers another question about the same.
 */
internal class Checks(private val history: History, private val days: OfDays, private val again: (Question) -> Answer) {
    private val today = history.today

    /** Null where nobody asked whether it is so, or where nothing says it. */
    fun of(q: Question, track: Track, answer: Answer): Check? {
        val said = answer.said
        // Of the days before the first there are somebody only speaks who names them.
        val cut = q.span != null && (answer.basis?.cut == true || (q.span.first?.toEpochDay() ?: Long.MAX_VALUE) < (track.begun ?: Long.MIN_VALUE))
        val limit = q.check
        return when {
            q.every -> (said as? Said.Count)?.let { every(it, cut) }
            limit == null -> if (said is Said.Count && q.span != null && q.span.first == q.span.last && q.by == null && said.of > 0) Check(said.days > 0) else null
            said is Said.One -> one(q, limit, track, said, answer, cut)
            said is Said.Trained -> limit.held(said.count.toDouble(), if (cut) MORE else 0.0, if (answer.basis?.open == true) MORE else 0.0)
            said is Said.Count -> if (q.want == Want.AVERAGE) {
                Check(limit.holds(AskNumbers.written(null, said.days.toDouble() / said.of.coerceAtLeast(1) * (days.times(answer.question.by) ?: 1.0))))
            } else {
                limit.held(said.days.toDouble(), if (cut) MORE else said.untold.toDouble(), if (said.open) 1.0 else 0.0)
            }
            said is Said.Streak -> streak(limit, said, answer.basis?.open == true)
            said is Said.Two -> said.by?.let { Check(limit.holds(track.written(it.value))) }
            said is Said.Rows -> fastest(q, limit, said, q.span == null || q.span.last.toEpochDay() == today)
            said is Said.Nothing -> none(q, limit, track, said, cut)
            else -> null
        }
    }

    /** One that wasn't is enough to say no, but yes needs all of them. */
    private fun every(said: Said.Count, cut: Boolean): Check? = when {
        said.days < said.of -> Check(false)
        said.untold > 0 || cut || said.of == 0 -> Check(null, said.open)
        else -> Check(true, said.open)
    }

    private fun one(q: Question, limit: Limit.Value, track: Track, said: Said.One, answer: Answer, cut: Boolean): Check {
        val basis = answer.basis!!
        val grows = said.how == Said.How.TOTAL || said.how == Said.How.COUNT || said.how == Said.How.HIGHEST || said.how == Said.How.DAY && track.grows
        if (!grows) {
            val so = limit.holds(track, Day(basis.last, said.amount.value, said.amount.lower))
            return Check(so, open = said.how == Said.How.DAY && basis.open, alone = alone(q, limit, said, answer))
        }
        // A day that nobody knows of had no more than the one with the most.
        val gaps = if (cut) MORE else (basis.wanted - basis.known).let { if (it == 0) 0.0 else if (said.how == Said.How.HIGHEST) MORE else it * most(q, track, answer) }
        return limit.held(track.written(said.amount.value), gaps, if (basis.open) MORE else 0.0)
    }

    private fun most(q: Question, track: Track, answer: Answer): Double {
        val figure = (q.about as? About.Workouts)?.figure ?: return track.days(answer.basis!!.first, answer.basis.last).maxOfOrNull { it.value } ?: 0.0
        return its(q.about, answer).maxOfOrNull { it.figure(figure) ?: 0.0 } ?: 0.0
    }

    /** The workouts that [answer] is of. */
    private fun its(about: About.Workouts, answer: Answer): List<AskData.Workout> = answer.workouts.toHashSet().let { of -> history.workouts(about.sport).filter { it.start in of } }

    /** How often it is so by itself, where the answer has only what it is on average. */
    private fun alone(q: Question, limit: Limit.Value, said: Said.One, answer: Answer): Pair<Int, Int>? {
        if (said.how != Said.How.AVERAGE && said.how != Said.How.MEDIAN || q.limit != null) return null
        val by = answer.question.by?.takeIf { it in Counted.PERIODS }
        val about = q.about
        if (about is About.Workouts && about.figure != null && by == null) {
            val known = its(about, answer).mapNotNull { it.figure(about.figure) }
            return known.count { limit.holds(about.figure.written(it)) } to known.size
        }
        // The first week of those that nobody named may as well be a whole one.
        val span = answer.question.span?.let { span -> if (by != null && q.span == null && span.first != null) Span(Calendar(history.data.now).start(by, span.first), span.last) else span }
        val each = again(answer.question.copy(want = Want.DAYS, by = by, span = span, limit = limit, check = null)).said as? Said.Count ?: return null
        return (each.days to each.of).takeIf { each.of > 0 }
    }

    private fun streak(limit: Limit.Value, said: Said.Streak, open: Boolean): Check {
        val longest = said.longest?.known ?: 0
        val told = limit.holds(longest.toDouble())
        if (told) return Check(true)
        // What goes on may still get there today, and so may what begins today.
        if (open && limit.holds(maxOf(longest, (said.now?.known ?: 0) + 1).toDouble())) return Check(false, open = true)
        return Check(if (said.maybe != null && limit.holds(said.maybe.amount.value)) null else false)
    }

    /** Whether the way that was asked for was gone in so many minutes. */
    private fun fastest(q: Question, limit: Limit.Value, said: Said.Rows, open: Boolean): Check? {
        val best = said.rows.firstOrNull() ?: return null
        val way = (q.limit as? Limit.Value)?.value ?: return null
        if (said.metres != null) return limit.holds(best.also!! / 60).let { Check(it, open = open && !it) }
        // Of the whole workout only its average is known, and a part of it may have been faster.
        return Check(if (!limit.rises && limit.holds(best.amount.value * way / 60_000)) true else null)
    }

    /** Without any it is none of it, but there is no average of nothing. */
    private fun none(q: Question, limit: Limit.Value, track: Track, said: Said.Nothing, cut: Boolean): Check? {
        val none = said.why == Said.Nothing.Why.NONE || said.why == Said.Nothing.Why.NEVER && q.about is About.Workouts && track.begun != null
        if (!none) return null
        val open = q.span == null || q.span.last.toEpochDay() == today
        return when (q.want) {
            Want.AMOUNT, Want.TOTAL, Want.DAYS, Want.RUN -> if (q.about is About.Workouts && q.about.figure?.adds == false) Check(false, open) else limit.held(0.0, if (cut) MORE else 0.0, if (open) MORE else 0.0)
            Want.BEST -> Check(if (cut) null else false, open)
            else -> null
        }
    }

    /** What there is [now] held against it, where [gaps] may have been more, and [today] may still bring so much. */
    private fun Limit.Value.held(now: Double, gaps: Double, today: Double): Check {
        val known = holds(now, now + gaps)
        if (today == 0.0) return Check(known)
        if (known == null) return if (rises) Check(false, open = true) else Check(null, open = true)
        return Check(known, open = holds(now, now + gaps + today) == null)
    }

    private companion object {
        const val MORE = Double.POSITIVE_INFINITY
    }
}
