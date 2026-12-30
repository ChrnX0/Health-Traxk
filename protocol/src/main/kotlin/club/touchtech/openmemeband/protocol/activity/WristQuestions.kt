package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZonedDateTime

/** A yes-or-no question the user wants to be asked once a day, on the wrist and on the phone. */
public object WristQuestions {
    /** [minute] is of the day, on the phone's clock. With a [medicine] it is its reminder, and a yes notes it as taken. */
    public data class Question(val id: String, val text: String, val minute: Int, val on: Boolean = true, val medicine: String = "")

    public data class Answer(val question: String, val day: Long, val yes: Boolean, val at: Long)

    /** [question] waits for an answer about [day] (epoch day). */
    public data class Ask(val question: Question, val day: Long)

    /** Phones wake late from deep sleep; past this the moment is gone, and asking would only disturb. */
    public const val LATE_MINUTES: Long = 180

    /** What to ask at [now]. [asked] is the last day each question was asked about; a day in [answers] needs no asking. */
    public fun due(questions: List<Question>, asked: Map<String, Long>, now: ZonedDateTime, answers: List<Answer> = emptyList()): List<Ask> = questions.filter { it.on }.mapNotNull { q ->
        // Late enough and it is already the next day.
        listOf(now.toLocalDate(), now.toLocalDate().minusDays(1)).firstOrNull { day ->
            val at = moment(q, day, now)
            !at.isAfter(now) && at.plusMinutes(LATE_MINUTES).isAfter(now) && (asked[q.id] ?: Long.MIN_VALUE) < day.toEpochDay()
        }?.let { Ask(q, it.toEpochDay()) }?.takeIf { ask -> answers.none { it.question == q.id && it.day == ask.day } }
    }

    /** When the next question comes, in epoch seconds; null with none on. */
    public fun next(questions: List<Question>, now: ZonedDateTime): Long? = questions.filter { it.on }.minOfOrNull { q ->
        val today = moment(q, now.toLocalDate(), now)
        (if (today.isAfter(now)) today else moment(q, now.toLocalDate().plusDays(1), now)).toEpochSecond()
    }

    /** How many of the last [days] days up to [today] were answered yes, and how many were answered at all. */
    public fun tally(answers: List<Answer>, question: String, today: Long, days: Int = 7): Pair<Int, Int> {
        val recent = answers.filter { it.question == question && it.day in today - days + 1..today }.associateBy { it.day }.values
        return recent.count { it.yes } to recent.size
    }

    private fun moment(q: Question, day: LocalDate, now: ZonedDateTime): ZonedDateTime = day.atTime(q.minute / 60, q.minute % 60).atZone(now.zone)
}
