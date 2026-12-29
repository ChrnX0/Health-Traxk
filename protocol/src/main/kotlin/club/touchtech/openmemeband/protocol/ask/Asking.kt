package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.ask.AskNumbers.PRESSURES
import club.touchtech.openmemeband.protocol.ask.Limit.Than
import club.touchtech.openmemeband.protocol.ask.Topics.key
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Makes the question that one [phrase] asks. */
internal class Asking(private val phrase: Phrase, private val now: AskNow, /** Whether no word was left that nobody knows here. */ private val known: Boolean) {
    private val parts = phrase.parts
    private val all = parts.all
    private val calendar = Calendar(now)

    /** The times that found their use. Not the same as [Chunk.used], for some words also say what it is about: "minha noite de sono". */
    private val spent = HashSet<Chunk>()

    fun questions(): List<Question> {
        val also = phrase.also.mapNotNull { beside(it)?.which }
        val beside = if (parts.other.isEmpty()) null else beside(parts)
        val main = Main(if (beside == null && !parts.causes) all else parts.main)
        val question = if (parts.causes) main.causes() else if (beside != null) main.compared(beside) else main.plain()
        return if (question == null) emptyList() else main.settled(question).map { it.copy(only = it.only + also) }
    }

    private val words: List<Chunk> get() = all + phrase.also.flatMap { it.all }

    /** What no rule took of what says something. */
    fun left(questions: List<Question>): List<Chunk> {
        // "Meu sono à noite" is all of it, and "meu peso de manhã" the only one of that day.
        val single = questions.any { (it.about as? About.Number)?.let { about -> !AskNumbers.ofWholeDays(about.key) && about.key !in PRESSURES } == true }
        return words.filter { chunk ->
            val part = single && chunk.any(Cue.AT_NIGHT, Cue.BY_DAY)
            !chunk.filler && !chunk.used && !part && !(chunk.asksHour && byClock(questions)) && !(chunk.taken && chunk.unit != null) && chunk.senses.none { it in HARMLESS }
        }
    }

    /** Whether somebody asks at what hour, or for a part of the day, where only whole days are known. */
    fun byHour(questions: List<Question>): Boolean {
        val whole = questions.any { question -> listOf(question.about, question.other).any { it is About.Number && AskNumbers.ofWholeDays(it.key) } }
        return words.any { chunk ->
            if (chunk.asksHour) !chunk.used && !byClock(questions) else whole && !chunk.filler && !chunk.old && !chunk.taken && (chunk.period?.night == true || chunk.any(Cue.BY_DAY, Cue.AT_NIGHT))
        }
    }

    private val Chunk.asksHour: Boolean get() = any(Cue.WHAT_TIME, Cue.HOUR_OF_DAY)

    /** Whether all that is asked is a time of the day, or began at one. */
    private fun byClock(questions: List<Question>): Boolean = questions.all { it.about !is About.Number || AskNumbers[it.about.key].clock || it.about.key == "bedtime_off" }

    // The circumstances.

    /** Days of a kind, or another number that goes along. */
    private class Beside(val which: Which?, val other: About?)

    private fun beside(parts: Parts): Beside? {
        val (part, there) = parts.other to parts.there
        val topic = Topics.of(part).firstOrNull()
        part.filter { it.any(Cue.NOT, Cue.WITHOUT) }.forEach { it.used = true }
        val about = topic?.use()?.about ?: Topics.guess(part) ?: return part.firstOrNull { it.kind }?.let { chunk ->
            chunk.used = true
            Beside(chunk.the<Sense.Days>()!!.which, null)
        }
        part.filter { chunk -> chunk.unit?.let { Topics.fits(about, it) } == true }.forEach { it.used = true }
        return when (about) {
            is About.Tag -> {
                // "Em casa ou viajando" names the same days twice.
                part.filter { Cue.OR in it }.forEach { it.used = true }
                Beside(Which.Tag(about.key, there == about.there), null)
            }
            is About.Workouts -> Beside(Which.Workouts(about.sport, there), null)
            is About.Number -> number(about, part, there, parts.cause)
            else -> null
        }
    }

    private fun number(about: About.Number, part: List<Chunk>, there: Boolean, cause: Boolean): Beside {
        val limits = Limits(part, about)
        val value = limits.value()
        if (value == null && about.key == "cpap_use" && !part.has(Cue.MORE, Cue.LESS)) return Beside(Which.Tag(HABIT_CPAP, there), null)
        if (value == null && about.key == "bedtime" && part.take(Cue.LATE) != null) return Beside(Which.Tag(HABIT_LATE_BED, there), null)
        // "Quando estou estressado" is when there is much of it, and "o estresse atrapalha" speaks of all there is.
        val limit = value ?: limits.word() ?: if (about.key == "stress" && !cause && !part.has(Cue.MORE, Cue.LESS)) Limit.Word.HIGH else null
        if (limit != null) return Beside(Which.Number(if (part.has(Cue.AVERAGE)) about.key else peak(about.key, limit), if (there) limit else Limits.not(limit) ?: limit), null)
        part.filter { it.any(*COMPARATIVES) }.forEach { it.used = true }
        return Beside(null, about)
    }

    /** The day's average pulse says nothing of whether it ever was "acima de 160". */
    private fun peak(key: String, limit: Limit?): String = when ((limit as? Limit.Value)?.than.takeIf { key == "heart_rate" }) {
        Than.MORE, Than.AT_LEAST -> "hr_max"
        Than.LESS, Than.AT_MOST -> "hr_min"
        Than.BETWEEN, null -> key
    }

    /** What is asked, and all there is to say of it but the circumstances. */
    private inner class Main(private val part: List<Chunk>) {
        private val topics = Topics.of(part)
        private val tense = part.flatMap { it.tenses }.let { tenses -> listOf(Tense.PAST, Tense.PRESENT, Tense.IS).firstOrNull { it in tenses } }
        private val own = part.filterNot { it.filler }

        /** What tells which days count, wherever it stands in the question. */
        private val open: List<Chunk> get() = all.filter { it.time && it !in spent }
        private val kinds = all.filter { it.kind }

        /** Where days are asked about themselves, "quantos dias de descanso", what they are. */
        private var themselves: Which.Workouts? = null
        private val about: About? = about()
        private val kind: AskNumbers.Kind? = (about as? About.Number)?.let { AskNumbers[it.key] }

        /** Whether it is known in which part of the day it was. */
        private val parted: Boolean = about is About.Workouts || (about as? About.Number)?.key in PRESSURES

        private fun has(vararg cues: Cue): Boolean = own.has(*cues)
        private fun use(vararg cues: Cue) = own.filter { it.any(*cues) }.forEach { it.used = true }
        private fun next(chunk: Chunk): Chunk? = all.firstOrNull { it.from >= chunk.to && !it.filler }

        private fun about(): About? {
            val first = topics.firstOrNull() ?: return Topics.guess(part) ?: whole()
            first.use()
            val about = first.about
            return when {
                about is About.Workouts && about.sport == null && own.take(Cue.ENOUGH) != null -> About.Number("active")
                first.number in setOf("sleep", "bedtime", "wake", "bedtime_off") && own.take(Cue.REGULAR) != null -> About.Number("bedtime_off")
                about is About.Tag && has(Cue.WITHOUT, Cue.NOT) && !has(Cue.HOW_LONG_AGO) -> about.copy(there = false).also { use(Cue.WITHOUT, Cue.NOT) }
                else -> about
            }
        }

        /** What speaks of no number in particular. */
        private fun whole(): About? = when {
            own.take(Cue.GOAL, Cue.GOALS) != null -> About.Goals
            own.take(Cue.ALL_OF_IT) != null -> About.Everything
            // "Meus recordes" are kept for the workouts.
            has(Cue.RECORD) -> About.Workouts()
            kinds.singleOrNull()?.the<Sense.Days>()?.which is Which.Workouts -> kinds.single().let { chunk ->
                chunk.used = true
                (chunk.the<Sense.Days>()!!.which as Which.Workouts).also { themselves = it }.let { About.Workouts(it.sport) }
            }
            // "Como foi o jogo?" is about something that nobody knows here.
            !known -> null
            // "Estou ficando mais rápido?" is asked by whoever runs.
            has(Cue.FASTEST, Cue.SLOWEST) && tense != null && !has(Cue.WHAT, Cue.WHEN) -> About.Workouts(Sports.RUN, Figure.PACE)
            own.take(Cue.HOW, Cue.CHANGES, Cue.IMPROVES, Cue.WORSENS) != null -> About.Everything
            // "Estou melhor que no mês passado?", but not "em que dia fui melhor".
            has(Cue.BETTER, Cue.WORSE) && tense != null && !has(Cue.WHAT, Cue.WHEN) -> About.Everything
            // "Estou bem?", but not "isso é bom?".
            has(Cue.GOOD, Cue.BAD) && tense != null && !has(Cue.WHAT, Cue.WHEN, Cue.HOW_MUCH, Cue.THIS) -> About.Everything
            // "Este mês x mês passado".
            has(Cue.COMPARE, Cue.THAN) && maxOf(open.size, kinds.size) > 1 -> About.Everything
            else -> null
        }

        private fun ask(want: Want, by: Grain? = null, top: Int = 1, limit: Limit? = null, span: Span? = span(want), than: Span? = null): Question {
            about!!
            own.filter { chunk -> chunk.unit?.let { Topics.fits(about, it) } == true }.forEach { it.used = true }
            val of = if (about is About.Number && want != Want.USUAL && !has(Cue.AVERAGE)) About.Number(peak(about.key, limit)) else about
            return Question(of, want, by, top, span, than, only() + partly(), limit = limit)
        }

        // Which days.

        private val asAll: Boolean get() = tense == Tense.PRESENT || has(Cue.AVERAGE, Cue.USUALLY)

        /** Those of a kind that mean the last one of it, because the question speaks of what was: "quanto dormi no sábado". */
        private val lastOnes: List<Chunk> = if (asAll || kinds.size > 1 && kinds.any { it.the<Sense.Days>()!!.last == null }) emptyList() else kinds.filter { !it.used && it.the<Sense.Days>()!!.last != null }

        private fun only(): List<Which> = kinds.filter { !it.used && it !in lastOnes }.map { chunk ->
            chunk.used = true
            chunk.the<Sense.Days>()!!.which
        }.let { all ->
            // "Às segundas e terças" is one kind of days.
            val days = all.filterIsInstance<Which.Weekdays>()
            if (days.size < 2) all else all - days.toSet() + Which.Weekdays(days.flatMap { it.days }.toSet())
        }

        /** Which part of the day, where that is known: "minha pressão de manhã", "treinei ontem à noite". */
        private fun partly(): List<Which> = if (!parted) emptyList() else all.mapNotNull { chunk ->
            val part = chunk.the<Sense.At>()?.part ?: HomePressure.Part.EVENING.takeIf { chunk.period?.kind == Period.Kind.NIGHT && !chunk.old && !chunk.taken }
            part?.let {
                chunk.used = true
                Which.Part(it)
            }
        }.distinct()

        /** The times that don't meet the first one, and what all of them were. */
        private val more = ArrayList<Span>()
        private val grains = HashSet<Grain?>()

        private fun span(want: Want): Span? {
            val spans = named().mapNotNull { chunk ->
                spend(chunk)
                val period = period(chunk)
                val single = period.first == period.last && (chunk.old || chunk.taken)
                // One day says nothing of what is usual, where it was only spoken of before.
                if (period.near && period.kind == Period.Kind.SPAN || single && want !in OF_A_DAY) null else dated(period).also { grains += period.grain }
            }
            if (spans.isEmpty()) {
                own.firstOrNull { !it.used && it.the<Sense.Within>() != null }?.let { within ->
                    within.used = true
                    return dated(within.the<Sense.Within>()!!.period)
                }
                return if (own.take(Cue.EVER) != null && want in SEARCHES) Span(null, now.today) else null
            }
            use(Cue.EVER)
            // "Em janeiro deste ano": the smaller within the larger one.
            var span = spans.first()
            for (other in spans.drop(1)) meeting(span, other)?.let { span = it } ?: more.add(other)
            return span
        }

        /** Two times that no word held together are held against each other: "peso hoje e há um mês". Those that follow each other are one where that says more. */
        fun settled(question: Question): List<Question> {
            val span = question.span
            if (span == null || more.isEmpty() || question.want == Want.AGAINST) return listOf(question)
            val spans = listOf(span) + more
            val stands = question.want in STANDS && question.limit == null
            if (stands && spans.size == 2) return listOf(question.copy(want = Want.AGAINST, by = null, span = spans[0], than = spans[1]))
            val sorted = spans.sortedBy { it.last }
            if (sorted.zipWithNext().any { (one, other) -> other.first == null || other.first > one.last.plusDays(1) }) return spans.map { question.copy(span = it) }
            val whole = Span(sorted.first().first, sorted.last().last)
            return listOf(if (stands) question.copy(want = Want.EACH, by = grains.singleOrNull() ?: Grain.DAY, span = whole) else question.copy(span = whole))
        }

        /** The times that no rule took yet, in their order. */
        private fun named(): List<Chunk> = (open + lastOnes.filter { it !in spent }).sortedBy { it.from }
        private fun period(chunk: Chunk): Period = chunk.period?.let { period -> period.during?.takeIf { tense == Tense.PRESENT } ?: period } ?: chunk.the<Sense.Days>()!!.last!!
        private fun spend(chunk: Chunk) {
            spent += chunk
            chunk.used = true
        }

        private fun meeting(one: Span, other: Span): Span? {
            val first = listOfNotNull(one.first, other.first).maxOrNull()
            val last = minOf(one.last, other.last)
            return if (first != null && first > last) null else Span(first, last)
        }

        /** The days that [period] is for what is asked. */
        private fun dated(period: Period): Span {
            val days = kind?.days ?: if (about is About.Tag) AskNumbers.Days.NIGHT else AskNumbers.Days.DAY
            val night = days == AskNumbers.Days.NIGHT || days == AskNumbers.Days.ASLEEP && period.slept
            fun one(day: LocalDate) = minOf(day, now.today).let { Span(it, it) }
            return when (period.kind) {
                Period.Kind.SPAN -> Span(period.first, period.last)
                Period.Kind.NIGHT -> one(if (days == AskNumbers.Days.DAY) period.last.minusDays(1) else period.last)
                Period.Kind.DAY -> one(if (!night) period.last else if (period.near) now.today else period.last.plusDays(1))
            }
        }

        // What days have to be.

        private fun limit(words: Boolean, taken: Chunk? = null, flips: Boolean = true): Limit? {
            val about = about!!
            if (themselves?.there == false) return NONE
            val not = own.firstOrNull { it.any(Cue.NOT, Cue.WITHOUT) && Cue.EVER !in it }?.also { it.used = true }
            if (about == About.Goals) {
                use(Cue.REACHES)
                return if (not != null) Limit.Word.NO_GOAL else null
            }
            val limits = Limits(own, about)
            val limit = limits.value(taken) ?: if (words || has(Cue.GOAL)) limits.word() else null
            if (not == null || !flips) return limit
            // "Dias sem treino", "não meditei".
            return if (limit != null) Limits.not(limit) ?: limit else if (about is About.Workouts || kind?.adds == true) NONE else null
        }

        /** How many of the best: "as 5 melhores noites", "os 3 dias com mais passos". */
        private fun count(): Chunk? = own.firstOrNull { chunk ->
            val value = chunk.the<Sense.Value>()
            !chunk.used && value != null && value.lower == null && value.value % 1 == 0.0 && value.value in 1.0..100.0 && (value.unit == null || value.unit.ofDays)
        }

        // The ways to ask, from the plainest words to those that leave the most open.

        fun causes(): Question? {
            if (about == null) return null
            use(Cue.WHY, Cue.WHAT_AFFECTS, Cue.AFFECTS, Cue.MAKES, Cue.WITH, Cue.NOT, *COMPARATIVES, *CHANGING, *JUDGING)
            return ask(Want.CAUSES)
        }

        fun compared(beside: Beside): Question {
            // "Quantos dias dormi com o cpap" counts the days of the cpap.
            val counted = has(Cue.HOW_MUCH, Cue.SHARE) && own.any { it.unit?.let { unit -> unit.ofDays || unit == Measure.TIMES } == true }
            val alone = own.none { it.any(*COMPARATIVES, *CHANGING, *JUDGING) || it.the<Sense.Value>() != null }
            if (counted && alone && (about as? About.Number)?.key == "sleep") {
                val which = beside.which
                val what = if (which is Which.Tag) About.Tag(which.key, which.there) else if (which is Which.Workouts && which.there) About.Workouts(which.sport) else null
                if (what != null) return ask(Want.DAYS).copy(about = what)
            }
            val about = about ?: About.Everything
            use(Cue.HOW_MUCH, Cue.HOW, Cue.AVERAGE, Cue.USUALLY, Cue.COMPARE, Cue.GREATEST, Cue.SMALLEST, *COMPARATIVES, *CHANGING, *JUDGING)
            val span = if (this.about == null) null else span(Want.GROUPS)
            val question = Question(about, if (beside.which != null) Want.GROUPS else Want.TOGETHER, only = if (this.about == null) emptyList() else only() + partly(), beside = beside.which, other = beside.other)
            // One night can't be held against itself: "o cochilo piora minha noite?".
            return if (span == null || span.first == span.last) question else question.copy(span = span)
        }

        fun plain(): Question? {
            if (about == null) return null
            if (about == About.Everything) return against() ?: kindsOfDays() ?: overview()
            return missing() ?: inARow() ?: longAgo() ?: time() ?: against() ?: lastOne() ?: kindsOfDays() ?: partsOfTheDay() ?: each() ?: lap() ?: superlative() ?: days() ?: change() ?: trend() ?: usual() ?: need() ?: figures() ?: how() ?: bare()
        }

        private fun overview(): Question {
            val question = ask(Want.HOW)
            use(Cue.CHANGES, Cue.HOW, Cue.BETTER, Cue.WORSE, Cue.IMPROVES, Cue.WORSENS, *JUDGING)
            // "Como foi meu dia?"
            val today = question.span == null && part.any { Cue.ALL_OF_IT in it && it.unit == Measure.DAYS && !it.many }
            return if (today) question.copy(span = Span(now.today, now.today)) else question
        }

        /** "Quantos passos faltam para a meta?", "how many steps until 10k?" */
        private fun missing(): Question? {
            val goal = about == About.Goals || has(Cue.GOAL)
            val until = own.firstOrNull { chunk -> chunk.the<Sense.Side>()?.after == false && next(chunk)?.let { it.values.isNotEmpty() && it.the<Sense.Clock>() == null } == true }
            val asked = when {
                has(Cue.MISSING) -> goal || about is About.Number && (has(Cue.HOW_MUCH) || own.any { it.values.isNotEmpty() })
                // "Quantos passos a mais preciso para bater a meta?"
                goal -> has(Cue.NEED) && has(Cue.REACHES) && has(Cue.HOW_MUCH)
                else -> until != null && has(Cue.HOW_MUCH) && about is About.Number
            }
            if (!asked) return null
            until?.used = true
            val limit = if (goal) null else limit(words = false)
            use(Cue.MISSING, Cue.GOAL, Cue.GOALS, Cue.HOW_MUCH, Cue.REACHES, Cue.NEED, Cue.MORE)
            return ask(Want.LEFT, limit = limit)
        }

        private fun inARow(): Question? {
            if (own.take(Cue.IN_A_ROW) == null) return null
            use(Cue.HOW_LONG_AGO, Cue.GREATEST, Cue.LONGEST, Cue.RECORD)
            return ask(Want.RUN, limit = limit(words = true))
        }

        private fun longAgo(): Question? {
            if (own.take(Cue.HOW_LONG_AGO) == null) return null
            // "Há quanto tempo não durmo 8 horas" looks for the last night that had them.
            val gone = has(Cue.NOT, Cue.WITHOUT) || tense == Tense.PAST
            return ask(if (gone) Want.LAST else Want.RUN, limit = limit(words = true, flips = false)).also { use(Cue.LAST_ONE, Cue.LAST_TIME) }
        }

        private fun time(): Question? {
            val want = if (own.take(Cue.LAST_TIME) != null) Want.LAST else if (own.take(Cue.FIRST_TIME) != null) Want.FIRST else return null
            use(Cue.WHEN)
            return ask(want, limit = limit(words = true))
        }

        private fun lastOne(): Question? {
            val night = open.firstOrNull { it.period!!.lastOne }
            if (night != null) {
                val limit = limit(words = true) ?: return null
                spend(night)
                return ask(Want.LAST, limit = limit)
            }
            if (!has(Cue.LAST_ONE)) return null
            if (about !is About.Workouts && about !is About.Tag) {
                val limit = limit(words = false) ?: return null
                use(Cue.LAST_ONE, Cue.WHEN)
                return ask(Want.LAST, limit = limit)
            }
            use(Cue.LAST_ONE, Cue.WHEN, Cue.AVERAGE)
            val count = count() ?: return ask(Want.LAST, limit = limit(words = false))
            count.used = true
            return ask(Want.EACH, Grain.WORKOUT, count.the<Sense.Value>()!!.value.toInt(), limit(words = false, taken = count))
        }

        /** Two times side by side. */
        private fun against(): Question? {
            val named = named()
            val periods = named.map(::period)
            val compared = has(Cue.COMPARE)
            // "Que" holds two times apart only after "mais", and "mais que" takes it in where no number follows.
            val than = own.firstOrNull { chunk ->
                val after = next(chunk)
                val time = after != null && (after in named || Cue.THE_ONE_BEFORE in after)
                time && (Cue.THAN in chunk && Cue.WHAT !in chunk || chunk.the<Sense.Compare>() != null && Cue.REACHES !in chunk)
            } ?: all.firstOrNull { chunk ->
                val after = next(chunk)
                Cue.THAN in chunk && chunk.filler && after != null && (after in named || Cue.THE_ONE_BEFORE in after) && own.any { it.to <= chunk.from && it.any(*COMPARATIVES, *CHANGING) }
            }
            val or = own.any { Cue.OR in it && named.any { time -> time.to <= it.from } && named.any { time -> time.from >= it.to } }
            val same = own.firstOrNull { it.the<Sense.SameTime>() != null }
            val ends = periods.singleOrNull()?.ends
            val (one, other) = when {
                // "Este mês e o mesmo período do ano passado".
                same != null -> same.the<Sense.SameTime>()!!.let { sense -> (periods.firstOrNull() ?: if (sense.whole) calendar.one(Grain.MONTH) else calendar.last(4, Grain.WEEK)!!).let { it to calendar.earlier(it, sense) } }
                ends != null && (compared || or) -> ends
                periods.size > 1 && (than != null || compared || or) -> periods[0] to periods[1]
                periods.size == 1 && own.filterNot { it.time }.take(Cue.THE_ONE_BEFORE) != null -> periods[0] to (calendar.before(periods[0]) ?: return null)
                periods.size == 1 && than != null && than.from < named[0].from -> current(periods[0]) to periods[0]
                periods.size == 1 && compared -> periods[0] to (calendar.before(periods[0]) ?: return null)
                else -> return null
            }
            named.take(2).forEach(::spend)
            than?.used = true
            same?.used = true
            use(Cue.COMPARE, Cue.THAN, Cue.OR, Cue.WITH, Cue.HOW_MUCH, Cue.AVERAGE, Cue.TOTAL, Cue.USUALLY, *COMPARATIVES, *CHANGING)
            val span = dated(one)
            // "Mais hoje do que ontem" are two nights, though either word alone means the last one.
            val against = dated(alike(one, other)).let { if (it == span && it.first != null) Span(it.first.minusDays(1), it.last.minusDays(1)) else it }
            return ask(Want.AGAINST, span = span, than = against)
        }

        /** "Novembro comparado com o ano passado" is held against that month of it. */
        private fun alike(one: Period, other: Period): Period =
            if (one.grain == Grain.MONTH && other.grain == Grain.YEAR && other.first == calendar.one(Grain.YEAR, 1).first) calendar.earlier(one, Sense.SameTime(Grain.YEAR, whole = true)) else other

        /** The time that somebody stands in who says "mais do que" [other]. */
        private fun current(other: Period): Period = when {
            other.kind != Period.Kind.SPAN -> calendar.day(now.today, near = true)!!
            other.grain != null && other.first == calendar.one(other.grain, 1).first -> calendar.one(other.grain)
            else -> calendar.last(4, Grain.WEEK)!!
        }

        /** Days of one kind against the others: "durmo mais no fim de semana?". */
        private fun kindsOfDays(): Question? {
            val named = kinds.filter { !it.used && it !in lastOnes }.ifEmpty { kinds.takeIf { it.size > 1 }.orEmpty() }
            if (named.isEmpty()) return null
            val which = named.map { it.the<Sense.Days>()!!.which }
            val single = which.all { it is Which.Weekdays && it.days.size == 1 }
            val or = which.size > 1 && has(Cue.OR)
            val both = which.size > 1 && !single && (or || has(Cue.COMPARE, Cue.THAN) || apart(which[0], which[1]))
            // "Como durmo em dias de treino?" is of no use without the other days beside it.
            val noted = which.all { it is Which.Workouts || it is Which.Tag } && !has(Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN)
            if (!both && (has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.WHAT_TIME, Cue.SHARE) || !or && !noted && !has(*COMPARATIVES, *CHANGING))) return null
            use(Cue.OR, Cue.THAN, Cue.COMPARE, Cue.HOW_MUCH, Cue.AVERAGE, Cue.GREATEST, Cue.SMALLEST, *COMPARATIVES, *CHANGING)
            if (or && single) return ask(Want.EACH, Grain.WEEKDAY)
            named.forEach { it.used = true }
            return ask(Want.GROUPS).copy(beside = which.first())
        }

        /** "Minha pressão é mais alta de manhã ou à noite?" */
        private fun partsOfTheDay(): Question? {
            if (!parted) return null
            val named = own.mapNotNull { it.the<Sense.At>()?.part }.distinct()
            if (named.isEmpty() || named.size == 1 && (has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.OF_ALL) || !has(*COMPARATIVES, *CHANGING))) return null
            use(Cue.OR, Cue.THAN, Cue.COMPARE, Cue.WITH, Cue.HOW_MUCH, Cue.HOW, Cue.AVERAGE, Cue.USUALLY, Cue.GREATEST, Cue.SMALLEST, *COMPARATIVES, *CHANGING, *JUDGING)
            val question = ask(Want.GROUPS)
            return question.copy(only = question.only.filter { it !is Which.Part }, beside = Which.Part(named.first()))
        }

        /** Whether no day can be both. */
        private fun apart(one: Which, other: Which): Boolean = when (one) {
            is Which.Weekdays -> other is Which.Weekdays && (one.days intersect other.days).isEmpty() || other == Which.Holiday && one.week
            is Which.Kind -> other is Which.Kind && other.kind != one.kind || other == Which.Holiday && one.kind == DayKind.WORK
            else -> other != one
        }

        private fun each(): Question? {
            val free = !has(*SUPERLATIVES)
            // "Quais esportes fiz", "quantos esportes diferentes", but "quanto esporte fiz" asks how much.
            val sports = own.firstOrNull { it.unit == Measure.SPORTS && (it.many || own.lastOrNull { before -> before.to <= it.from }?.any(Cue.WHAT) == true) }
            if (sports != null && free && !has(*COMPARATIVES)) {
                use(Cue.HOW_MUCH)
                return ask(Want.EACH, Grain.SPORT)
            }
            // "Quanto ando em uma semana" is said of every one of them.
            val within = own.firstOrNull { it.the<Sense.Within>() != null && tense == Tense.PRESENT && it.unit?.grain != null && !has(*COMPARATIVES, *CHANGING) }
            val per = own.firstOrNull { it.the<Sense.Per>() != null } ?: within
            val (grain, each) = per?.the<Sense.Per>() ?: Sense.Per(within?.unit?.grain ?: Grain.DAY)
            val history = has(Cue.HISTORY) && own.none { chunk -> judged(chunk) }
            if (per == null && !history || !history && !each && grain == Grain.DAY || !free) return null
            per?.used = true
            // "Quantas noites por semana durmo menos de 6 horas?"
            val limit = if (grain == Grain.SPORT) null else limit(words = own.any { (it.unit?.ofDays == true || it.unit == Measure.TIMES) && counted(it) })
            use(Cue.HISTORY, Cue.HOW_MUCH, Cue.AVERAGE, Cue.HOW_OFTEN, Cue.USUALLY, Cue.TOTAL, Cue.REACHES)
            // "Quantas vezes treino por semana" asks for what is usual, "treinos por semana" for each of them.
            val usual = !each && !history && grain != Grain.WEEKDAY && (tense == Tense.PRESENT || grain == Grain.WORKOUT)
            return ask(if (usual) Want.AVERAGE else Want.EACH, grain.takeIf { per != null }, limit = limit)
        }

        /** "Em quanto tempo corri 5 km". */
        private fun lap(): Question? {
            if ((about as? About.Workouts)?.figure != Figure.PACE || has(*COMPARATIVES, *SUPERLATIVES) || !part.counts(Measure.HOURS, Measure.MINUTES)) return null
            val limit = limit(words = false) ?: return null
            use(Cue.HOW_MUCH, Cue.USUALLY)
            return ask(if (tense == Tense.PRESENT || has(Cue.AVERAGE)) Want.AVERAGE else Want.LAST, limit = limit).also { use(Cue.AVERAGE) }
        }

        private fun superlative(): Question? {
            val noun = own.firstOrNull { it.unit?.grain != null && !counted(it) }
            val top = count()
            val named = noun?.unit?.grain ?: top?.the<Sense.Value>()?.unit?.grain
            val sport = about is About.Workouts
            // "Qual treino queimou mais calorias" asks for the one of them, and "qual treino queima mais" for the kind of it.
            val which = sport && own.takeWhile { it.the<Sense.Sport>() == null }.has(Cue.WHAT) && own.any { it.the<Sense.Sport>() != null }
            val sorts = which && (about as About.Workouts).sport == null && tense == Tense.PRESENT
            // "Estou correndo mais rápido?" compares with before, "minha corrida mais rápida" with the other ones.
            val strong = own.firstOrNull { it.any(*SUPERLATIVES) }?.takeUnless { chunk -> chunk.any(Cue.FASTEST, Cue.SLOWEST) && sport && named == null && !has(Cue.WHEN) && !chunk.any(Cue.WHAT, Cue.OF_ALL) && own.none { it.the<Sense.Sport>() != null } }
            // "Estou dormindo mais" compares with before, "em que dia dormi mais" with the other days.
            val word = strong ?: own.firstOrNull { it.any(*COMPARATIVES) }?.takeIf { chunk ->
                has(Cue.WHEN) || named != null || which || sport && chunk.any(Cue.BETTER, Cue.WORSE) && (has(Cue.WHAT) || next(chunk)?.let { it.the<Sense.Sport>() != null || it.the<Sense.Fig>() != null || it.unit == Measure.HOURS || it.values.any { value -> value.unit?.into(Measure.METERS) != null } } == true)
            } ?: return pulse()
            val grain = named ?: when {
                sorts -> Grain.SPORT
                sport -> Grain.WORKOUT
                has(Cue.WHEN) && tense != Tense.PAST && tense != null -> Grain.WEEKDAY
                else -> Grain.DAY
            }
            val pace = (about as? About.Workouts)?.figure == Figure.PACE
            val want = when {
                word.any(Cue.BETTER, Cue.FASTEST) || Cue.RECORD in word && pace -> Want.BEST
                word.any(Cue.WORSE, Cue.SLOWEST) -> Want.WORST
                word.any(Cue.LESS, Cue.SMALLEST, Cue.SHORTEST, Cue.EARLIER) -> Want.LEAST
                else -> Want.MOST
            }
            listOfNotNull(word, noun, top).forEach { it.used = true }
            use(Cue.WHEN, Cue.WITH)
            val limit = if (sport) limit(words = false, taken = top) else null
            val question = ask(want, grain, top?.the<Sense.Value>()?.value?.toInt() ?: 1, limit)
            // The least beat of one night is a number of that night.
            return if ((about as? About.Number)?.key in PEAKS && question.span?.let { it.first == it.last } == true) question.copy(want = Want.AMOUNT, by = null) else question
        }

        /** Whether [chunk] says of what there are how many, or which: "quantos dias", "quais noites", "os dias em que". */
        private fun counted(chunk: Chunk): Boolean {
            // "Quantas boas noites".
            val before = own.lastOrNull { it.to <= chunk.from && !it.any(*JUDGING) }
            if (before?.any(Cue.HOW_MUCH, Cue.SHARE) == true) return true
            // "Noite com mais despertares" is the first of them all.
            return Cue.IF in chunk && (has(Cue.HOW_MUCH) || (before == null || Cue.HISTORY in before) && next(chunk)?.any(*COMPARATIVES) != true)
        }

        /** "Noites ruins", "boas noites": a unit of days and right beside it how they have to be. */
        private fun judged(chunk: Chunk): Boolean =
            chunk.unit?.ofDays == true && (all.firstOrNull { it.from >= chunk.to }?.any(*JUDGING) == true || chunk.many && all.lastOrNull { it.to <= chunk.from }?.any(Cue.GOOD, Cue.BAD) == true)

        /** "A frequência máxima" of many days is the greatest of them. */
        private fun pulse(): Question? {
            val key = (about as? About.Number)?.key ?: return null
            if (key !in PEAKS || has(*COMPARATIVES, *CHANGING, *JUDGING, Cue.HOW, Cue.AVERAGE, Cue.NORMAL) || limit(words = false) != null) return null
            if (!has(Cue.EVER) && open.none { it.period!!.let { period -> period.first != period.last } }) return null
            return ask(if (key == "hr_max") Want.MOST else Want.LEAST, Grain.DAY)
        }

        private fun days(): Question? {
            if (themselves != null) {
                use(Cue.HOW_MUCH, Cue.HISTORY)
                return ask(Want.DAYS, limit = limit(words = false))
            }
            // "Quais dias treinei": without a word for the best of them it is all of them.
            val unit = own.firstOrNull { it.unit?.ofDays == true && (counted(it) || judged(it) || own.lastOrNull { before -> before.to <= it.from }?.any(Cue.WHAT) == true) }
            val timesOf = own.firstOrNull { it.unit == Measure.TIMES && counted(it) }
            val share = own.take(Cue.SHARE)
            val often = own.take(Cue.HOW_OFTEN)
            val part = (about as? About.Number)?.key in STAGES && unit == null
            val counts = unit != null || timesOf != null || share != null && !part || often != null
            // "13 por 8 é normal?"
            if (!counts && has(Cue.NORMAL)) return null
            val limit = limit(words = counts || has(Cue.EVER))
            if (!counts && limit == null) return null
            val grain = unit?.unit?.grain?.takeIf { it != Grain.DAY }
            use(Cue.HOW_MUCH, Cue.REACHES, Cue.WITH, Cue.IF, Cue.HISTORY)
            return when {
                // A workout is counted by itself: "quantas corridas de mais de 5 km".
                about is About.Workouts && unit == null -> ask(if (often != null) Want.AVERAGE else Want.AMOUNT, Grain.WEEK.takeIf { often != null }, limit = limit)
                // "Quantas vezes acordo por noite".
                limit == null && timesOf != null && kind?.unit == Measure.TIMES -> figures() ?: bare()
                else -> ask(Want.DAYS, grain, limit = limit)
            }
        }

        private fun change(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            val within = own.any { it.the<Sense.Within>() != null }
            if (!lost && !has(*CHANGING) || !has(Cue.HOW_MUCH) && !(lost && (open.isNotEmpty() || within) && tense != Tense.PRESENT)) return null
            use(Cue.HOW_MUCH, *CHANGING)
            return ask(Want.CHANGE)
        }

        private fun trend(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            if (!lost && !has(Cue.TREND, Cue.THAN_BEFORE, Cue.FASTEST, Cue.SLOWEST, *CHANGING, *COMPARATIVES) || has(Cue.NEED)) return null
            use(Cue.TREND, Cue.THAN_BEFORE, Cue.THAN, Cue.MUCH, Cue.LITTLE, Cue.HOW, Cue.FASTEST, Cue.SLOWEST, *CHANGING, *COMPARATIVES)
            val question = ask(Want.TREND)
            // A day or two say nothing of a trend, but they stand somewhere.
            val span = question.span ?: return question
            return if (span.first != null && ChronoUnit.DAYS.between(span.first, span.last) < 3) question.copy(want = Want.HOW) else question
        }

        private fun usual(): Question? {
            if (!has(Cue.NORMAL)) return null
            val limit = limit(words = false)
            if (limit == null && !has(Cue.WHAT, Cue.HOW_MUCH, Cue.WHAT_TIME)) return null
            use(Cue.NORMAL)
            // The usual time to go to bed is the average one.
            return ask(if (kind?.clock == true && limit == null) Want.AVERAGE else Want.USUAL, limit = limit)
        }

        private fun need(): Question? {
            if (own.take(Cue.NEED) == null) return null
            use(Cue.HOW_MUCH, *COMPARATIVES)
            own.filter { it.the<Sense.Per>() != null }.forEach { it.used = true }
            return ask(Want.NEED)
        }

        private fun figures(): Question? {
            val daily = own.firstOrNull { it.the<Sense.Per>()?.grain == Grain.DAY }
            val varies = own.any { Cue.SPREAD in it && it.key == null || Cue.REGULAR in it && !it.used }
            val want = when {
                has(Cue.MEDIAN) -> Want.MEDIAN
                varies -> Want.SPREAD
                has(Cue.TOTAL) -> Want.TOTAL
                has(Cue.AVERAGE, Cue.USUALLY) || daily != null -> Want.AVERAGE
                else -> return null
            }
            daily?.used = true
            use(Cue.MEDIAN, Cue.SPREAD, Cue.REGULAR, Cue.TOTAL, Cue.AVERAGE, Cue.USUALLY, Cue.MUCH, Cue.LITTLE)
            val question = ask(want)
            // "Calorias no total" of one day are also those the body needs at rest.
            val whole = want == Want.TOTAL && (about as? About.Number)?.key == "active_kcal" && question.span?.let { it.first == it.last } == true
            return if (whole) question.copy(about = About.Number("total_kcal"), want = Want.AMOUNT) else question
        }

        private fun how(): Question? {
            if (!has(Cue.HOW, Cue.NORMAL, Cue.REGULAR, *JUDGING)) return null
            use(Cue.HOW, Cue.NORMAL, Cue.THAN, Cue.NOT, Cue.WHAT, Cue.CHANGES, *JUDGING)
            return ask(Want.HOW)
        }

        /** Where the words say no more than what it is about. */
        private fun bare(): Question {
            val asked = has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHAT_TIME, Cue.SHARE) || kind?.clock == true && own.take(Cue.WHEN) != null
            // "Quantos passos tenho hoje?"
            val day = named().singleOrNull()?.takeIf { !it.old && !it.taken }?.let(::period)?.let { it.first == it.last } == true
            val want = when {
                about is About.Tag || about == About.Goals -> Want.DAYS
                asked && !day && tense == Tense.PRESENT && (about is About.Workouts || kind?.habit == true) -> Want.AVERAGE
                asked || tense == Tense.PAST || has(Cue.LAST_ONE) || named().isNotEmpty() -> Want.AMOUNT
                else -> Want.HOW
            }
            use(Cue.LAST_ONE, Cue.WHAT_TIME, Cue.REACHES, Cue.EVER, Cue.SHARE)
            return ask(want, Grain.WEEK.takeIf { want == Want.AVERAGE && about is About.Workouts && about.figure in OF_A_WEEK })
        }
    }

    private companion object {
        const val HABIT_CPAP = "auto_cpap"
        const val HABIT_LATE_BED = "auto_late_bed"

        /** Of what adds up, no more than nothing. */
        val NONE = Limit.Value(Than.AT_MOST, 0.0)

        val COMPARATIVES = arrayOf(Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.LATER, Cue.EARLIER)
        val CHANGING = arrayOf(Cue.UP, Cue.DOWN, Cue.IMPROVES, Cue.WORSENS, Cue.CHANGES)
        val JUDGING = arrayOf(Cue.GOOD, Cue.BAD, Cue.HIGH, Cue.LOW, Cue.ENOUGH, Cue.LITTLE, Cue.MUCH, Cue.LATE, Cue.EARLY)
        val SUPERLATIVES = arrayOf(Cue.OF_ALL, Cue.GREATEST, Cue.SMALLEST, Cue.RECORD, Cue.LONGEST, Cue.SHORTEST, Cue.FASTEST, Cue.SLOWEST)

        /** Wants that look through all days there are where somebody says "já" or "alguma vez". */
        val SEARCHES = setOf(Want.DAYS, Want.LAST, Want.FIRST, Want.RUN, Want.MOST, Want.LEAST, Want.BEST, Want.WORST, Want.AMOUNT)

        /** Wants that say how something stood in a time, so that two of those can be held against each other. */
        val STANDS = setOf(Want.AMOUNT, Want.AVERAGE, Want.MEDIAN, Want.HOW, Want.TREND, Want.CHANGE)

        /** Wants that one day can answer. */
        val OF_A_DAY = setOf(Want.AMOUNT, Want.HOW, Want.DAYS, Want.CAUSES, Want.AGAINST, Want.CHANGE)

        /** What of the workouts is told by the week where somebody asks for what they are used to. Null is how many they are. */
        val OF_A_WEEK = setOf(null, Figure.TIME, Figure.DISTANCE, Figure.CLIMB)

        /** What a night is made of, so that a share of it is told of one night too. */
        val STAGES = setOf("deep", "rem", "light", "awake")

        /** Numbers that are the most or the least of something already. */
        val PEAKS = setOf("hr_max", "hr_min", "night_low")

        /** Words that lose nothing by not being used. */
        val HARMLESS: Set<Sense> = setOf(Cue.WHAT, Cue.WHAT_DOES, Cue.HOW_MUCH, Cue.HOW, Cue.AND, Cue.MUCH, Cue.HAVE, Cue.WITH, Cue.IF, Cue.REACHES)
    }
}
