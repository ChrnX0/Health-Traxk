package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.overview.FourWeeks

/**
 * Answers [Question]s out of the user's own [AskData], with the same accounts that the pages of the app have. Nothing in it writes a number that the history
 * doesn't have, or a sentence. What it has read it keeps, so it is good for as long as the history stays as it is.
 *
 * What was decided where a question leaves something open: docs/perguntar-ao-historico.md.
 */
public class Answers(private val data: AskData) {
    private val history = History(data)
    private val today = history.today
    private val held = Held(history)
    private val days = OfDays(history, held)
    private val workouts = OfWorkouts(history, days)
    private val compared = Compared(history, days, held)
    private val groups = Groups(history, days, held)

    public fun of(question: Question): Answer = when (question.about) {
        About.Goals -> goals(question)
        About.Everything -> everything(question)
        else -> one(ofWorkouts(question))
    }

    /** What is asked of workouts, by what the app has of them. */
    private fun ofWorkouts(q: Question): Question = when {
        q.about !is About.Workouts -> q
        // Their goal is one of minutes in a day.
        q.limit == Limit.Word.GOAL || q.limit == Limit.Word.NO_GOAL -> q.copy(about = About.Number(EXERCISE), want = if (q.want == Want.AMOUNT) Want.DAYS else q.want)
        // "Fiz dois treinos hoje?" asks for days that had so many.
        q.want == Want.AMOUNT && (q.limit as? Limit.Value)?.let { it.figure == null } == true -> q.copy(want = Want.DAYS)
        q.want == Want.USUAL || q.want == Want.NEED && EXERCISE !in data.goals -> q.copy(want = Want.AVERAGE)
        else -> q
    }

    private fun one(q: Question): Answer {
        val track = history.track(q.about, q.only.part, (q.limit as? Limit.Value)?.takeIf { it.figure != null })!!
        val answer = workouts.answer(q) ?: when (q.want) {
            Want.NEED -> need(q, track)
            Want.LEFT -> left(q, track)
            else -> days.answer(q, track) ?: compared.answer(q, track) ?: groups.answer(q, track)
        } ?: Answer(q, Said.Nothing(Said.Nothing.Why.NOT_OF_IT))
        return if (q.want == Want.HOW) moved(q, track, answer) else answer
    }

    /** How something stands says as well what it did: against the time before or, where nobody said of when, against the weeks before. */
    private fun moved(q: Question, track: Track, answer: Answer): Answer {
        val said = answer.said as? Said.One ?: return answer
        if (said.moved != null || q.span != null && q.span.first == q.span.last) return answer
        val moved = (if (q.span == null) compared.lately(q, track) else compared.moved(listOf(track), q.span, q.only).single()) ?: return answer
        // What is told by the week moves by the week.
        val times = if (track.none) days.times(answer.question.by) ?: 1.0 else 1.0
        return answer.copy(said = said.copy(moved = moved.copy(by = Amount(moved.by.value * times, moved.by.lower))))
    }

    /** How much would be enough, which only the sleep has an account of. Of all others it is the goal that the user has. */
    private fun need(q: Question, track: Track): Answer {
        if (track.key != "sleep") return if (track.key in data.goals || q.about is About.Workouts) left(q, track) else days.answer(q.copy(want = Want.USUAL), track)!!
        val need = data.need ?: return days.nothing(q, track, Said.Nothing.Why.TOO_FEW, track.days(today - SleepNeed.LOOK_BACK_DAYS + 1, today).size, SleepNeed.MIN_DAYS)
        val lately = track.days(today - FourWeeks.DAYS + 1, today)
        return Answer(q, Said.Need(need, track.average(lately)?.value), points = days.points(track, lately, today - FourWeeks.DAYS + 1, today))
    }

    private fun left(q: Question, track: Track): Answer {
        val (key, number) = if (q.about is About.Workouts) EXERCISE to history.number(EXERCISE) else track.key to track
        val goal = (q.limit as? Limit.Value)?.value ?: data.goals[key] ?: return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val day = q.span?.last?.toEpochDay() ?: today
        val has = number.days(day, day).singleOrNull()?.value
        return Answer(days.told(q, day, day), Said.Left(GoalDay(key ?: return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL)), goal, has), day))
    }

    /** Of one day which ones were reached, and of several on how many of them each was. */
    private fun goals(q: Question): Answer {
        if (data.goals.isEmpty()) return Answer(q, Said.Nothing(Said.Nothing.Why.NO_GOAL))
        val span = q.span
        val several = span != null && span.first != span.last || span == null && q.want !in setOf(Want.LEFT, Want.HOW, Want.AMOUNT)
        if (several) {
            val each = data.goals.keys.map { key -> of(q.copy(about = About.Number(key), want = if (q.want in OF_DAYS) q.want else Want.DAYS, limit = q.limit as? Limit.Word ?: Limit.Word.GOAL)) }
            return Answer(q, Said.Report(each))
        }
        val day = span?.last?.toEpochDay() ?: today
        val of = data.goals.map { (key, goal) -> GoalDay(key, goal, history.number(key).days(day, day).singleOrNull()?.value) }
        return Answer(days.told(q, day, day), Said.Goals(of))
    }

    /** The health as a whole: the page of it says it for these four weeks, and any other time is told by what speaks for each part of it. */
    private fun everything(q: Question): Answer {
        val overview = data.overview
        if (q.span == null && q.want != Want.GROUPS && q.want != Want.EACH && overview != null) return Answer(q, Said.Health(overview))
        val asked = if (q.span != null || q.want == Want.GROUPS) q else days.told(q, today - FourWeeks.DAYS + 1, today)
        val tracks = (SPEAKING.map { About.Number(it) } + About.Workouts()).map { history.track(it, q.only.part)!! }
        val each = when {
            q.want == Want.AGAINST && q.span != null && q.than != null -> compared.against(asked, tracks, q.span, q.than)
            q.want == Want.GROUPS && q.beside != null -> groups.groups(asked, tracks, q.beside)
            else -> report(asked.copy(want = if (q.want == Want.EACH || q.want == Want.AVERAGE) q.want else Want.AMOUNT), tracks)
        }.filter { it.said !is Said.Nothing }
        return if (each.isEmpty()) Answer(q, Said.Nothing(if (data.begun == null) Said.Nothing.Why.NEVER else Said.Nothing.Why.NOT_THEN)) else Answer(asked, Said.Report(each))
    }

    /** What each of [tracks] had in the time of [q] and, of more than one day, what it did from the time before. */
    private fun report(q: Question, tracks: List<Track>): List<Answer> {
        val span = q.span!!
        val moved = if (q.want == Want.EACH || span.first == span.last) tracks.map { null } else compared.moved(tracks, span, q.only)
        return tracks.zip(moved) { track, by ->
            val answer = one(q.copy(about = track.about))
            val said = answer.said
            if (by != null && said is Said.One) answer.copy(said = said.copy(moved = by)) else answer
        }
    }

    private companion object {
        const val EXERCISE = "exercise"

        /** What speaks for each part of the health, in the order in which it is told. */
        val SPEAKING = listOf("sleep", "resting_hr", "hrv", "spo2", "steps", "active", "active_kcal", "stress", "readiness", "weight", "cpap_use", "cpap_events", "pressure")
        val OF_DAYS = setOf(Want.DAYS, Want.RUN, Want.LAST, Want.FIRST)
    }
}
