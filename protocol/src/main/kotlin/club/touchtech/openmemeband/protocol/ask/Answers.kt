package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.overview.FourWeeks

/**
 * Answers [Question]s out of the user's own [AskData], with the same accounts that the pages of the app have. Nothing in it writes a number that the history
 * doesn't have, or a sentence. What it has read it keeps, so it is good for as long as the history stays as it is.
 *
 * What was decided where a question leaves something open: docs/perguntar-ao-historico.md.
 */
public class Answers(data: AskData) {
    private val history = History(data)
    private val data = data
    private val today = history.today
    private val days = OfDays(history)
    private val workouts = OfWorkouts(history, days)
    private val compared = Compared(history, days)

    public fun of(question: Question): Answer = when (question.about) {
        About.Goals -> goals(question)
        About.Everything -> everything(question)
        else -> one(question)
    }

    private fun one(q: Question): Answer {
        workouts.answer(q)?.let { return it }
        val track = history.track(q.about, q.only.part, if (q.about is About.Workouts) q.limit as? Limit.Value else null)!!
        return when (q.want) {
            Want.NEED -> need(q, track)
            Want.LEFT -> left(q, track)
            else -> days.answer(q, track) ?: compared.answer(q, track)
        } ?: Answer(q, Said.Nothing(Said.Nothing.Why.NOT_OF_IT))
    }

    /** How much would be enough, which only the sleep has an account of. Of all others it is the goal that the user has. */
    private fun need(q: Question, track: Track): Answer {
        if (track.key != "sleep") return if (track.key in data.goals) left(q, track) else days.answer(q.copy(want = Want.USUAL), track)!!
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
        val want = if (q.want in OF_EVERYTHING) q.want else Want.AMOUNT
        val pressure = About.Number("pressure")
        val each = (SPEAKING.map { About.Number(it) } + pressure + About.Workouts()).map { about ->
            // A mean of a day's pressures is what is usual of them, and the last one alone says little.
            of(asked.copy(about = about, want = want))
        }.filter { it.said !is Said.Nothing }
        return if (each.isEmpty()) Answer(q, Said.Nothing(if (data.begun == null) Said.Nothing.Why.NEVER else Said.Nothing.Why.NOT_THEN)) else Answer(asked, Said.Report(each))
    }

    private companion object {
        const val EXERCISE = "exercise"

        /** What speaks for each part of the health, in the order in which it is told. */
        val SPEAKING = listOf("sleep", "resting_hr", "hrv", "spo2", "steps", "active", "active_kcal", "stress", "readiness", "weight", "cpap_use", "cpap_events")
        val OF_EVERYTHING = setOf(Want.AGAINST, Want.GROUPS, Want.EACH, Want.AVERAGE)
        val OF_DAYS = setOf(Want.DAYS, Want.RUN, Want.LAST, Want.FIRST)
    }
}
