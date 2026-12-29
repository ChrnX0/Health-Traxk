package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.HomePressure
import java.time.LocalDate

/** Which days the words of a question mean: the times that they name, and the days of a kind. Made once it is known what the question is [about]. */
internal class SpokenDays(private val all: List<Chunk>, private val own: List<Chunk>, private val about: About?, private val tense: Tense?, private val now: AskNow) {
    private val calendar = Calendar(now)
    private val number: AskNumbers.Kind? = (about as? About.Number)?.let { AskNumbers[it.key] }

    /** Whether it is known in which part of the day it was. */
    private val parted: Boolean = about is About.Workouts || (about as? About.Number)?.key in AskNumbers.PRESSURES

    /** Whether the last night was named: then "ontem" is the one before it, though alone it means the last one too. */
    private val lastNight: Boolean = all.any { chunk -> chunk.period?.let(calendar::lastNight) == true }

    /** The times that found their use. Not the same as [Chunk.used], for some words also say what it is about: "minha noite de sono". */
    private val spent = HashSet<Chunk>()

    /** What tells which days count, wherever it stands in the question. */
    val open: List<Chunk> get() = all.filter { it.time && it !in spent }
    val kinds: List<Chunk> = all.filter { it.kind }

    /** Those of a kind that mean the last one of it, because the question speaks of what was: "quanto dormi no sábado". */
    val lastOnes: List<Chunk> = when {
        tense == Tense.PRESENT || own.has(Cue.AVERAGE, Cue.USUALLY) || kinds.size > 1 && kinds.any { it.the<Sense.Days>()!!.last == null } || everyOne() -> emptyList()
        else -> kinds.filter { !it.used && it.the<Sense.Days>()!!.last != null }
    }

    /** The times that don't meet the first one, and what all of them were. */
    private val more = ArrayList<Span>()
    private val grains = HashSet<Grain?>()

    /** "É maior na segunda?" asks of all Mondays, "está maior que na segunda?" of the last one. */
    private fun everyOne(): Boolean {
        val kind = kinds.singleOrNull() ?: return false
        val before = all.lastOrNull { it.to <= kind.from && (!it.filler || Cue.THAN in it) }
        return tense == Tense.IS && all.none { it.time } && own.has(*Cue.COMPARATIVES) && (before == null || Cue.THAN !in before && before.the<Sense.Compare>() == null)
    }

    /** What the days of the question have to be besides. */
    fun only(): List<Which> = kinds.filter { !it.used && it !in lastOnes }.map { chunk ->
        chunk.used = true
        chunk.the<Sense.Days>()!!.which
    }.let { all ->
        // "Às segundas e terças" is one kind of days.
        val days = all.filterIsInstance<Which.Weekdays>()
        if (days.size < 2) all else all - days.toSet() + Which.Weekdays(days.flatMap { it.days }.toSet())
    }

    /** Which part of the day, where that is known: "minha pressão de manhã", "treinei ontem à noite". */
    fun partly(): List<Which> = if (!parted) emptyList() else all.mapNotNull { chunk ->
        val part = chunk.the<Sense.At>()?.part ?: HomePressure.Part.EVENING.takeIf { chunk.period?.kind == Period.Kind.NIGHT && !chunk.old && !chunk.taken }
        part?.let {
            chunk.used = true
            Which.Part(it)
        }
    }.distinct()

    /** The days that [want] is asked of. Null where the words name none. */
    fun span(want: Want): Span? {
        val spans = named().mapNotNull { chunk ->
            spend(chunk)
            val period = period(chunk)
            val single = period.first == period.last && (chunk.old || chunk.taken)
            // One day says nothing of what is usual, where it was only spoken of before.
            if (period.near && period.kind == Period.Kind.SPAN || single && want !in OF_A_DAY) null else dated(period).also { grains += period.grain }
        }.let(::following)
        if (spans.isEmpty()) {
            own.firstOrNull { !it.used && it.the<Sense.Within>() != null }?.let { within ->
                within.used = true
                return dated(within.the<Sense.Within>()!!.period)
            }
            return if (own.take(Cue.EVER) != null && want in SEARCHES) Span(null, now.today) else null
        }
        own.filter { Cue.EVER in it }.forEach { it.used = true }
        // "Em janeiro deste ano": the smaller within the larger one.
        var span = spans.first()
        for (other in spans.drop(1)) meeting(span, other)?.let { span = it } ?: more.add(other)
        return span
    }

    /** "Terça e quarta", said on a Wednesday, are yesterday and today. */
    private fun following(spans: List<Span>): List<Span> = spans.mapIndexed { i, span ->
        val (today, yesterday) = now.today.let { Span(it, it) to it.minusDays(1) }
        if (i > 0 && span.first == span.last && span.last == today.last.minusWeeks(1) && spans[i - 1] == Span(yesterday, yesterday)) today else span
    }

    /** Two times that no word held together are held against each other: "peso hoje e há um mês". Those that follow each other are one where that says more. */
    fun settled(question: Question): List<Question> {
        val span = question.span
        if (span == null || more.isEmpty() || question.want == Want.AGAINST) return listOf(question)
        val spans = listOf(span) + more
        // How a day was, or whether it was so, is asked of each: "andei 10 mil passos ontem e hoje?".
        val each = spans.all { it.first == it.last } && (question.want == Want.DAYS || question.want == Want.HOW || question.want == Want.AMOUNT && question.about == (question.about as? About.Workouts)?.copy(figure = null))
        if (each) return spans.map { question.copy(span = it) }
        val stands = question.want in STANDS && question.limit == null && question.check == null
        if (stands && spans.size == 2) return listOf(question.copy(want = Want.AGAINST, by = null, span = spans[0], than = spans[1]))
        val sorted = spans.sortedBy { it.last }
        // What is asked with a yes or a no is asked of each.
        if (question.check != null || question.every || sorted.zipWithNext().any { (one, other) -> other.first == null || other.first > one.last.plusDays(1) }) return spans.map { question.copy(span = it) }
        val whole = Span(sorted.first().first, sorted.last().last)
        return listOf(if (stands) question.copy(want = Want.EACH, by = grains.singleOrNull() ?: Grain.DAY, span = whole) else question.copy(span = whole))
    }

    /** The times that no rule took yet, in their order. */
    fun named(): List<Chunk> = (open + lastOnes.filter { it !in spent }).sortedBy { it.from }
    fun period(chunk: Chunk): Period = chunk.period?.let { period -> period.during?.takeIf { tense == Tense.PRESENT } ?: period } ?: chunk.the<Sense.Days>()!!.last!!
    fun spend(chunk: Chunk) {
        spent += chunk
        chunk.used = true
    }

    /** The same is asked of [period] too. */
    fun add(period: Period) {
        more += dated(period)
    }

    /** Whether the only time that was named is one day. */
    val single: Boolean get() = named().singleOrNull()?.takeIf { !it.old && !it.taken }?.let(::period)?.let { it.first == it.last } == true

    private fun meeting(one: Span, other: Span): Span? {
        val first = listOfNotNull(one.first, other.first).maxOrNull()
        val last = minOf(one.last, other.last)
        return if (first != null && first > last) null else Span(first, last)
    }

    /** The days that [period] is for what is asked. */
    fun dated(period: Period): Span {
        val days = number?.days ?: (about as? About.Tag)?.let { AskNumbers.ofTag(it.key) } ?: AskNumbers.Days.DAY
        val night = days == AskNumbers.Days.NIGHT || days == AskNumbers.Days.ASLEEP && period.slept
        fun one(day: LocalDate) = minOf(day, now.today).let { Span(it, it) }
        return when (period.kind) {
            Period.Kind.SPAN -> Span(period.first, period.last)
            Period.Kind.NIGHT -> one(if (days == AskNumbers.Days.DAY) period.last.minusDays(1) else period.last)
            // A night goes by the evening it began on, but beside "hoje" by the morning, as that one does.
            Period.Kind.DAY -> one(if (!night || lastNight && period.near) period.last else period.last.plusDays(1))
        }
    }

    /** "Novembro comparado com o ano passado" is held against that month of it. */
    fun alike(one: Period, other: Period): Period =
        if (one.grain == Grain.MONTH && other.grain == Grain.YEAR && other.first == calendar.one(Grain.YEAR, 1).first) calendar.earlier(one, Sense.SameTime(Grain.YEAR, whole = true)) else other

    /** The time that somebody stands in who says "mais do que" [other]. */
    fun current(other: Period): Period = when {
        other.kind != Period.Kind.SPAN -> calendar.day(now.today, near = true)!!
        other.grain != null && other.first == calendar.one(other.grain, 1).first -> calendar.one(other.grain)
        else -> calendar.last(4, Grain.WEEK)!!
    }

    private companion object {
        /** Wants that look through all days there are where somebody says "já" or "alguma vez". */
        val SEARCHES = setOf(Want.DAYS, Want.LAST, Want.FIRST, Want.RUN, Want.MOST, Want.LEAST, Want.BEST, Want.WORST, Want.AMOUNT, Want.CHANGE)

        /** Wants that say how something stood in a time, so that two of those can be held against each other. */
        val STANDS = setOf(Want.AMOUNT, Want.AVERAGE, Want.MEDIAN, Want.HOW, Want.TREND, Want.CHANGE)

        /** Wants that one day can answer. */
        val OF_A_DAY = setOf(Want.AMOUNT, Want.HOW, Want.DAYS, Want.CAUSES, Want.AGAINST, Want.CHANGE)
    }
}
