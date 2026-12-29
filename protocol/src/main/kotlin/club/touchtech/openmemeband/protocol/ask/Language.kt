package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A language that questions are asked in. */
internal class Language(
    val tag: String,
    val lexicon: Words,
    /** Words that mean nothing here and yet are no slips of the ones that do, though they look like it. */
    val real: Set<String> = emptySet(),
    /** What only this language needs once the words are told apart: which of two words that look the same it was. */
    val settle: (words: List<Token>, chunks: List<Chunk>) -> Unit = { _, _ -> },
) {
    /** The same language, which also knows some [names]. */
    fun knowing(names: AskNames): Language = Named(lexicon, names).let { named ->
        Language(tag, named, real, settle = { words, chunks ->
            named.settle(chunks)
            settle(words, chunks)
        })
    }
}

internal fun units(vararg all: Pair<Measure, String>): Map<String, Measure> = all.flatMap { (unit, words) -> words.split(' ').map { it to unit } }.toMap()

/** Units of more than one word, with ";" between those that say the same. */
internal fun rows(vararg all: Pair<Measure, String>): List<Pair<List<String>, Measure>> = all.flatMap { (unit, rows) -> rows.split(';').map { it.trim().split(' ') to unit } }

/** "Às 7" is a time of the day, and no seven hours. After "antes das" it is one as well, but nobody means a time near it. */
internal fun atClock(chunks: List<Chunk>, i: Int) {
    val clock = chunks[i].the<Sense.Clock>() ?: return
    if (chunks.getOrNull(i - 1)?.the<Sense.Side>() == null) chunks[i].means(clock, Cue.O_CLOCK)
}

/** Who [slept] [until] ten o'clock, or until late, woke up then. */
internal fun wokeUp(slept: Chunk, until: Chunk?, clock: Chunk?) {
    slept.means(Sense.Act(Verb.WAKE, slept.the<Sense.Act>()?.tense))
    until?.means(Sense.Filler())
    clock?.the<Sense.Clock>()?.let { clock.means(it, Cue.O_CLOCK) }
}

/** "5 dos últimos 7 dias", "20 dos 30 dias de novembro": so many of those days. */
internal fun ofThem(chunks: List<Chunk>, i: Int) {
    val value = chunks[i].values.firstOrNull { it.unit == null && it.lower == null && it.value % 1 == 0.0 } ?: return
    val after = chunks.drop(i + 1).filter { !it.filler }
    val named = after.firstOrNull()?.takeIf { it.period == null && after.getOrNull(1)?.time == true }
    val days = named?.values?.firstOrNull { it.unit == Measure.DAYS || it.unit == Measure.NIGHTS }?.value ?: after.firstOrNull()?.period?.let { period -> period.first?.let { ChronoUnit.DAYS.between(it, period.last) + 1.0 } } ?: return
    if (days <= 1 || value.value > days) return
    chunks[i].means(*chunks[i].senses.filter { it !is Sense.Clock && it != value }.toTypedArray(), value.copy(unit = Measure.DAYS))
    named?.means(Sense.Filler())
}

/** The slots that every language has. */
internal fun Lexicon.common(numbers: Numbers) {
    known += numbers.words
    slot("@value") { words, at, _ -> numbers.values(words, at) }
    slot("@clock") { words, at, _ -> numbers.clocks(words, at) }
    slot("@n") { words, at, _ -> listOfNotNull(numbers.plain(words, at, counted = true)).filter { (_, n) -> n % 1 == 0.0 && n in 1.0..999.0 }.map { (end, n) -> end to n.toInt() } }
    slot("@year") { words, at, now ->
        val year = (words[at].parts as? Token.Parts.Number)?.value
        if (words[at].word.length == 4 && year != null && year % 1 == 0.0 && year.toInt() in 2000..now.today.year) listOf(at + 1 to year.toInt()) else emptyList()
    }
    slot("@written") { words, at, now ->
        val date = when (val parts = words[at].parts) {
            is Token.Parts.Date -> Calendar(now).date(parts.day, parts.month, parts.year)
            is Token.Parts.Slashed -> {
                val (day, month) = if (now.monthFirst) parts.second to parts.first else parts.first to parts.second
                Calendar(now).date(day, month, parts.third?.let { if (it < 100) 2000 + it else it })
            }
            else -> null
        }
        listOfNotNull(date?.let { at + 1 to it })
    }
    say("@value") { at<Sense.Value>(0) }
    say("@clock") { at<Sense.Clock>(0) }
}

/** From so many days before [last], by its day of the month alone: "de 28 a 3 de dezembro". */
internal fun Found.ending(day: Int, last: LocalDate): Period? {
    val inMonth = last.withDayOfMonth(1).let { month -> if (day <= last.dayOfMonth) month else month.minusMonths(1) }
    return if (day !in 1..inMonth.lengthOfMonth()) null else calendar.span(inMonth.withDayOfMonth(day), last)
}

/** From one to the other, which may also be meant as two apart. */
internal fun Found.between(one: Period?, other: Period?): Period? {
    if (one == null || other == null) return null
    val (first, last) = if ((one.first ?: LocalDate.MIN) <= (other.first ?: LocalDate.MIN)) one to other else other to one
    return Period(first.first, last.last, ends = one to other)
}
