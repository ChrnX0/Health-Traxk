package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Limit.Than
import club.touchtech.openmemeband.protocol.ask.Topics.key
import club.touchtech.openmemeband.protocol.ask.Topics.names
import club.touchtech.openmemeband.protocol.ask.Topics.night
import club.touchtech.openmemeband.protocol.ask.Topics.workout
import club.touchtech.openmemeband.protocol.ask.Understood.Why
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Makes a question of the words that [Cover] told apart.
 *
 * Every chunk of them that says something is used by the rule that takes it. What no rule took is told back, so that nobody is answered something that they
 * didn't ask without knowing it.
 */
internal class Reading(private val cover: Cover, private val language: Language, private val now: AskNow, private val before: Question?) {
    private val words = cover.words
    private val all = cover.chunks
    private val content = all.filterNot { it.filler }
    private val calendar = Calendar(now)

    /** What tells which days count, wherever it stands in the question. */
    private val times = all.filter { it.the<Sense.Time>() != null }
    private val kinds = all.filter { it.the<Sense.Days>() != null }

    /** The times that found their use. Not the same as [Chunk.used], for some words also say what it is about: "minha noite de sono". */
    private val spent = HashSet<Chunk>()
    private val open: List<Chunk> get() = times.filter { it !in spent }

    fun understood(): Understood {
        all.firstNotNullOfOrNull { it.the<Sense.No>() }?.let { return Understood.Refused(it.why, fixed = cover.fixed) }
        all.firstOrNull { it.the<Sense.Illness>() != null }?.let { chunk ->
            val illness = chunk.the<Sense.Illness>()!!
            // "Apneias desta noite" asks for the number, "tenho apneia?" for a doctor.
            if (!illness.measured || all.has(Cue.HAVE)) return Understood.Refused(Why.DIAGNOSIS, illness.about?.let(About::Number), fixed = cover.fixed)
            chunk.means(Sense.Thing(illness.about!!))
        }
        val question = read()
        val left = leftOut(question)
        return if (question == null) Understood.Refused(Why.NOTHING, unknown = left, fixed = cover.fixed) else Understood.Asked(question, left, cover.fixed)
    }

    // The parts of a question.

    /** What is asked, and under what circumstances, "durmo pior" and "quando bebo", or by the doing of what, where the [other] is a [cause]. */
    private class Parts(val main: List<Chunk>, val other: List<Chunk> = emptyList(), val there: Boolean = true, val cause: Boolean = false, val causes: Boolean = false)

    private fun subjects(part: List<Chunk>): List<Chunk> = part.filter { it.names }.ifEmpty { part.filter { it.night } }

    private fun split(): Parts = causal() ?: condition() ?: Parts(all)

    /** One thing that changes another: "o álcool afeta meu sono", "o que melhora minha VFC", "relação entre passos e sono". */
    private fun causal(): Parts? {
        if (content.has(Cue.WHY, Cue.WHAT_AFFECTS)) return if (subjects(content).isEmpty()) null else Parts(all, causes = true)
        for (word in content) {
            val clear = word.any(Cue.AFFECTS, Cue.MAKES, Cue.AFFECTED_BY, Cue.RELATION, Cue.THE_MORE)
            if (!clear && !word.any(Cue.IMPROVES, Cue.WORSENS, Cue.UP, Cue.DOWN, Cue.CHANGES)) continue
            val left = all.filter { it.to <= word.from }
            val right = all.filter { it.from >= word.to }
            val sayers = subjects(left)
            val told = subjects(right)
            // "Minha VFC cai quando bebo" and "meu sono piorou e a VFC caiu" have no doer before the verb.
            if (!clear && (told.isEmpty() || right.takeWhile { it != told.first() }.has(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER, Cue.AND, Cue.OR, Cue.THAN))) continue
            val asked = left.filterNot { it.filler }
            if (!clear && sayers.isEmpty() && !(asked.has(Cue.WHAT_DOES) && !word.any(Cue.CHANGES))) continue
            word.used = true
            if (sayers.isNotEmpty() && told.isNotEmpty()) {
                val (cause, outcome) = if (word.any(Cue.AFFECTED_BY, Cue.RELATION)) right to left else left to right
                return Parts(outcome, cause, there = !cause.has(Cue.NOT, Cue.WITHOUT), cause = true)
            }
            val side = if (told.isEmpty()) left else right
            val topics = Topics.of(side)
            // "O que afeta meu sono e minha VFC" asks for what does something, "qual o efeito do álcool no meu sono" says it.
            val doer = Cue.RELATION !in word && sayers.isEmpty() && asked.has(Cue.WHAT) && (topics.size < 2 || side.any { it.from > topics.first().from && it.from < topics.last().from && it.any(Cue.AND, Cue.OR) })
            if (topics.size > 1 && !doer) {
                val outcome = side.filter { it.from >= topics.last().from }
                return Parts(outcome, side - outcome.toSet(), there = !side.has(Cue.WITHOUT), cause = true)
            }
            if (topics.isEmpty()) return null
            val only = topics.first().about
            // "O que a bebida faz comigo".
            return if (only is About.Tag || only is About.Workouts && !doer) Parts(emptyList(), side, cause = true) else Parts(all, causes = true)
        }
        return null
    }

    private fun next(chunk: Chunk): Chunk? = content.firstOrNull { it.from >= chunk.to }

    /** Some days held against the others by what they had: "durmo pior quando bebo", "minha VFC nos dias sem treino". */
    private fun condition(): Parts? {
        val markers = content.filter { chunk -> chunk.any(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER) && !(chunk.the<Sense.Side>() != null && next(chunk)?.the<Sense.Clock>() != null) }
        val later = markers.firstOrNull { marker ->
            val said = content.filter { it.to <= marker.from }
            val rest = content.filter { it.from >= marker.to && it !in times }
            subjects(said).isNotEmpty() && rest.any { it.names || it in kinds || it.the<Sense.Value>() != null || it.the<Sense.Clock>() != null } && !(content.has(Cue.COMPARE) && rest.none { it.names || it in kinds })
        }
        if (later != null) {
            val rest = all.filter { it.from >= later.to }
            val own = rest.filter { it !in times && !it.any(Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN, Cue.HISTORY) && it.the<Sense.Per>() == null }
            later.used = true
            return Parts(all.filter { it.to <= later.from } + (rest - own.toSet()), own, there = Cue.WITHOUT !in later && !own.has(Cue.NOT))
        }
        // "Quando durmo menos meu estresse aumenta?" has two subjects, "quando durmo menos?" asks for the days.
        val first = markers.firstOrNull()?.takeIf { it == content.first() } ?: return null
        if (content.has(Cue.LAST_TIME, Cue.FIRST_TIME)) return null
        val rest = all.filter { it.from >= first.to }
        val topics = Topics.of(rest)
        if (topics.size < 2) return null
        val main = rest.filter { it.from >= topics.last().from }
        val own = (rest - main.toSet()).filter { it !in times }
        first.used = true
        return Parts(main, own, there = Cue.WITHOUT !in first && !own.has(Cue.NOT))
    }

    /** What the circumstances are: days of a kind, or another number that goes along. */
    private class Beside(val which: Which?, val other: About?)

    private fun beside(parts: Parts): Beside? {
        val (part, there) = parts.other to parts.there
        val topic = Topics.of(part).firstOrNull()
        part.filter { it.any(Cue.NOT, Cue.WITHOUT) }.forEach { it.used = true }
        val about = topic?.use()?.about ?: guess(part) ?: return part.firstOrNull { it in kinds }?.let { chunk ->
            chunk.used = true
            Beside(chunk.the<Sense.Days>()!!.which, null)
        }
        part.filter { chunk -> chunk.the<Sense.Of>()?.let { Topics.fits(about, it.unit) } == true }.forEach { it.used = true }
        return when (about) {
            is About.Tag -> Beside(Which.Tag(about.key, there), null)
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
        if (limit != null) return Beside(Which.Number(about.key, if (there) limit else Limits.not(limit) ?: limit), null)
        part.filter { it.any(*COMPARATIVES) }.forEach { it.used = true }
        return Beside(null, about)
    }

    // What is asked.

    private fun read(): Question? {
        val parts = split()
        val beside = if (parts.other.isEmpty()) null else beside(parts)
        val main = Main(if (beside == null && !parts.causes) all else parts.main)
        return when {
            parts.causes -> main.causes()
            beside != null -> main.compared(beside)
            else -> main.plain()
        }
    }

    /** What a number is, where only its unit was said: "quantos dias passei de 10 mil passos". */
    private fun guess(part: List<Chunk>): About? {
        val units = part.flatMap { chunk -> listOfNotNull(chunk.the<Sense.Of>()?.unit, chunk.the<Sense.Value>()?.unit) }.toSet()
        val key = when {
            Measure.STEPS in units -> "steps"
            Measure.FLOORS in units -> "floors"
            Measure.KCAL in units -> "active_kcal"
            Measure.BPM in units -> "heart_rate"
            Measure.KG in units -> "weight"
            units.any { it in setOf(Measure.LITERS, Measure.GLASSES, Measure.MILLILITERS) } -> "water"
            units.any { it in setOf(Measure.KM, Measure.METERS, Measure.MILES) } -> "distance"
            Measure.NIGHTS in units || part.any { it.the<Sense.Time>()?.period?.night == true } -> "sleep"
            else -> return null
        }
        return About.Number(key)
    }

    private inner class Main(private val part: List<Chunk>) {
        private val topics = Topics.of(part)
        private val tenses = part.flatMap { it.tenses }
        private val tense = listOf(Tense.PAST, Tense.PRESENT, Tense.IS).firstOrNull { it in tenses }
        private val own = part.filterNot { it.filler }
        private val about: About? = about()
        private val kind: AskNumbers.Kind? = (about as? About.Number)?.let { AskNumbers[it.key] }

        private fun has(vararg cues: Cue): Boolean = own.has(*cues)
        private fun use(vararg cues: Cue) = own.filter { it.any(*cues) }.forEach { it.used = true }

        private fun about(): About? {
            val first = topics.firstOrNull() ?: return guess(part) ?: whole() ?: before?.about
            first.use()
            val about = first.about
            return when {
                about is About.Workouts && about.sport == null && own.take(Cue.ENOUGH) != null -> About.Number("active")
                first.number in setOf("sleep", "bedtime", "wake") && own.take(Cue.REGULAR) != null -> About.Number("bedtime_off")
                about is About.Tag && has(Cue.WITHOUT, Cue.NOT) && !has(Cue.HOW_LONG_AGO) -> about.copy(there = false).also { use(Cue.WITHOUT, Cue.NOT) }
                else -> about
            }
        }

        /** What speaks of no number in particular. */
        private fun whole(): About? = when {
            own.take(Cue.GOAL) != null -> About.Goals
            own.take(Cue.ALL_OF_IT) != null -> About.Everything
            // "Como foi o jogo?" is about something that nobody knows here.
            before == null && cover.unknown.isEmpty() && own.take(Cue.HOW, Cue.CHANGES) != null -> About.Everything
            else -> null
        }

        private fun ask(want: Want, by: Grain? = null, top: Int = 1, limit: Limit? = null, span: Span? = span(want), than: Span? = null): Question {
            about!!
            val used = own.filter { chunk -> chunk.the<Sense.Of>()?.let { Topics.fits(about, it.unit) } == true }
            used.forEach { it.used = true }
            return Question(about, want, by, top, span, than, only(), limit = limit)
        }

        // Which days.

        private val asAll: Boolean get() = tense == Tense.PRESENT || has(Cue.AVERAGE, Cue.USUALLY)

        /** Those of a kind that mean the last one of it, because the question speaks of what was: "quanto dormi no sábado". */
        private val lastOnes: List<Chunk> = if (asAll) emptyList() else kinds.filter { !it.used && it.the<Sense.Days>()!!.last != null }

        private fun only(): List<Which> = kinds.filter { !it.used && it !in lastOnes }.map { chunk ->
            chunk.used = true
            chunk.the<Sense.Days>()!!.which
        }.let { all ->
            // "Às segundas e terças" is one kind of days.
            val days = all.filterIsInstance<Which.Weekdays>()
            if (days.size < 2) all else all - days.toSet() + Which.Weekdays(days.flatMap { it.days }.toSet())
        }

        private fun span(want: Want): Span? {
            val periods = named().mapNotNull { chunk ->
                spend(chunk)
                period(chunk)
            }.filterNot { it.near && it.kind == Period.Kind.SPAN }
            if (periods.isEmpty()) return if (own.take(Cue.EVER) != null && want in SEARCHES) Span(null, now.today) else null
            use(Cue.EVER)
            val spans = periods.map { dated(it) }
            // "Em janeiro deste ano": the smaller within the larger one.
            return spans.reduce { one, other -> meeting(one, other) ?: other }
        }

        /** The times that no rule took yet, in their order. */
        private fun named(): List<Chunk> = (open + lastOnes.filter { it !in spent }).sortedBy { it.from }
        private fun period(chunk: Chunk): Period? = chunk.the<Sense.Time>()?.period ?: chunk.the<Sense.Days>()?.last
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
            fun one(day: LocalDate) = minOf(day, now.today).let { Span(it, it) }
            return when (period.kind) {
                Period.Kind.SPAN -> Span(period.first, period.last)
                Period.Kind.NIGHT -> one(if (days == AskNumbers.Days.DAY) period.last.minusDays(1) else period.last)
                Period.Kind.DAY -> one(if (days != AskNumbers.Days.NIGHT) period.last else if (period.near) now.today else period.last.plusDays(1))
            }
        }

        // What days have to be.

        private fun limit(words: Boolean, taken: Chunk? = null, flips: Boolean = true): Limit? {
            val about = about!!
            val not = own.firstOrNull { it.any(Cue.NOT, Cue.WITHOUT) && Cue.EVER !in it }?.also { it.used = true }
            if (about == About.Goals) {
                use(Cue.REACHES)
                return if (not != null) Limit.Word.NO_GOAL else null
            }
            val limits = Limits(own, about)
            val limit = limits.value(taken) ?: if (words || has(Cue.GOAL)) limits.word() else null
            if (not == null) return limit
            if (!flips) return limit
            // "Dias sem treino", "não meditei".
            return if (limit != null) Limits.not(limit) ?: limit else if (about is About.Workouts || kind?.adds == true) Limit.Value(Than.AT_MOST, 0.0) else null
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

        fun compared(beside: Beside): Question? {
            // "Quantos dias dormi com o cpap" counts the days of the cpap.
            val counted = has(Cue.HOW_MUCH, Cue.SHARE) && own.any { it.the<Sense.Of>()?.unit?.let { unit -> unit.ofDays || unit == Measure.TIMES } == true }
            val alone = own.none { it.any(*COMPARATIVES, *CHANGING, *JUDGING) || it.the<Sense.Value>() != null }
            if (counted && alone && (about as? About.Number)?.key == "sleep") {
                val which = beside.which
                val what = if (which is Which.Tag) About.Tag(which.key, which.there) else if (which is Which.Workouts && which.there) About.Workouts(which.sport) else null
                if (what != null) return ask(Want.DAYS).copy(about = what)
            }
            val about = about ?: About.Everything
            use(Cue.HOW_MUCH, Cue.HOW, Cue.AVERAGE, Cue.USUALLY, Cue.COMPARE, Cue.AT_NIGHT, Cue.GREATEST, Cue.SMALLEST, *COMPARATIVES, *CHANGING, *JUDGING)
            val span = if (this.about == null) null else span(Want.GROUPS)
            val question = Question(about, if (beside.which != null) Want.GROUPS else Want.TOGETHER, only = if (this.about == null) emptyList() else only(), beside = beside.which, other = beside.other)
            // One night can't be held against itself: "o cochilo piora minha noite?".
            return if (span == null || span.first == span.last) question else question.copy(span = span)
        }

        fun plain(): Question? {
            if (about == null) return null
            if (about == About.Everything) return ask(Want.HOW).also { use(Cue.CHANGES, Cue.HOW, *JUDGING) }
            return inARow() ?: longAgo() ?: time() ?: against() ?: lastOne() ?: kindsOfDays() ?: each() ?: superlative() ?: days() ?: change() ?: trend() ?: usual() ?: need() ?: figures() ?: how() ?: bare()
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
            val night = open.firstOrNull { it.the<Sense.Time>()!!.period.lastOne }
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
            use(Cue.LAST_ONE, Cue.WHEN)
            val count = count() ?: return ask(Want.LAST, limit = limit(words = false))
            count.used = true
            return ask(Want.EACH, Grain.WORKOUT, count.the<Sense.Value>()!!.value.toInt(), limit(words = false, taken = count))
        }

        /** Two times side by side. */
        private fun against(): Question? {
            val named = named()
            val periods = named.map { period(it)!! }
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
            val ends = periods.singleOrNull()?.ends
            val (one, other) = when {
                ends != null && (compared || or) -> ends
                periods.size > 1 && (than != null || compared || or) -> periods[0] to periods[1]
                periods.size == 1 && own.take(Cue.THE_ONE_BEFORE) != null -> periods[0] to (calendar.before(periods[0]) ?: return null)
                periods.size == 1 && than != null && than.from < named[0].from -> current(periods[0]) to periods[0]
                periods.size == 1 && compared -> periods[0] to (calendar.before(periods[0]) ?: return null)
                else -> return null
            }
            named.take(2).forEach(::spend)
            than?.used = true
            use(Cue.COMPARE, Cue.THAN, Cue.OR, Cue.WITH, Cue.HOW_MUCH, *COMPARATIVES, *CHANGING)
            val span = dated(one)
            // "Mais hoje do que ontem" are two nights, though either word alone means the last one.
            val against = dated(other).let { if (it == span && it.first != null) Span(it.first.minusDays(1), it.last.minusDays(1)) else it }
            return ask(Want.AGAINST, span = span, than = against)
        }

        /** The time that somebody stands in who says "mais do que" [other]. */
        private fun current(other: Period): Period = when {
            other.kind != Period.Kind.SPAN -> calendar.day(now.today, near = true)!!
            other.grain != null && other.first == calendar.one(other.grain, 1).first -> calendar.one(other.grain)
            else -> calendar.last(4, Grain.WEEK)!!
        }

        /** Days of one kind against the others: "durmo mais no fim de semana?". */
        private fun kindsOfDays(): Question? {
            val named = kinds.filter { !it.used && it !in lastOnes }
            if (named.isEmpty() || has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.WHAT_TIME, Cue.SHARE)) return null
            val or = named.size > 1 && own.any { Cue.OR in it }
            if (!or && !has(*COMPARATIVES, *CHANGING)) return null
            use(Cue.OR, Cue.THAN, Cue.GREATEST, Cue.SMALLEST, *COMPARATIVES, *CHANGING)
            val which = named.map { it.the<Sense.Days>()!!.which }
            if (or && which.all { it is Which.Weekdays && it.days.size == 1 }) return ask(Want.EACH, Grain.WEEKDAY)
            named.forEach { it.used = true }
            return ask(if (about is About.Tag) Want.GROUPS else Want.GROUPS).copy(beside = which.first())
        }

        private fun each(): Question? {
            val per = own.firstOrNull { it.the<Sense.Per>() != null }
            val (grain, each) = per?.the<Sense.Per>() ?: Sense.Per(Grain.DAY)
            val history = own.take(Cue.HISTORY) != null
            if (per == null && !history || !history && !each && grain == Grain.DAY || has(*SUPERLATIVES)) return null
            per?.used = true
            use(Cue.HOW_MUCH, Cue.AVERAGE, Cue.HOW_OFTEN, Cue.USUALLY, Cue.TOTAL)
            // "Quantas vezes treino por semana" asks for what is usual, "treinos por semana" for each of them.
            val usual = !each && !history && grain != Grain.WEEKDAY && (tense == Tense.PRESENT || grain == Grain.WORKOUT)
            return ask(if (usual) Want.AVERAGE else Want.EACH, grain.takeIf { per != null })
        }

        private fun superlative(): Question? {
            val strong = own.firstOrNull { it.any(*SUPERLATIVES) }
            val noun = own.firstOrNull { it.the<Sense.Of>()?.unit?.grain != null && !counted(it) }
            val top = count()
            val named = noun?.the<Sense.Of>()?.unit?.grain ?: top?.the<Sense.Value>()?.unit?.grain
            // "Estou dormindo mais" compares with before, "em que dia dormi mais" with the other days.
            val asked = has(Cue.WHEN) || named != null || about is About.Workouts && has(Cue.WHAT) && has(Cue.BETTER, Cue.WORSE)
            val word = strong ?: own.firstOrNull { it.any(*COMPARATIVES) }?.takeIf { asked } ?: return pulse()
            val grain = named ?: when {
                about is About.Workouts -> Grain.WORKOUT
                has(Cue.WHEN) && tense != Tense.PAST && tense != null -> Grain.WEEKDAY
                else -> Grain.DAY
            }
            val want = when {
                word.any(Cue.BETTER, Cue.FASTEST) || Cue.RECORD in word && (about as? About.Workouts)?.figure == Figure.PACE -> Want.BEST
                word.any(Cue.WORSE, Cue.SLOWEST) -> Want.WORST
                word.any(Cue.LESS, Cue.SMALLEST, Cue.SHORTEST, Cue.EARLIER) -> Want.LEAST
                else -> Want.MOST
            }
            listOfNotNull(word, noun, top).forEach { it.used = true }
            use(Cue.WHEN, Cue.WITH)
            val question = ask(want, grain, top?.the<Sense.Value>()?.value?.toInt() ?: 1)
            // The least beat of one night is a number of that night.
            return if ((about as? About.Number)?.key in PEAKS && question.span?.let { it.first == it.last } == true) question.copy(want = Want.AMOUNT, by = null) else question
        }

        /** Whether [chunk] says of what there are how many: "quantos dias". */
        private fun counted(chunk: Chunk): Boolean = own.lastOrNull { it.to <= chunk.from }?.any(Cue.HOW_MUCH, Cue.SHARE) == true || Cue.IF in chunk && has(Cue.HOW_MUCH)

        /** "A frequência máxima" of many days is the greatest of them. */
        private fun pulse(): Question? {
            val key = (about as? About.Number)?.key ?: return null
            if (key !in PEAKS || has(*COMPARATIVES, *CHANGING, *JUDGING, Cue.HOW, Cue.AVERAGE, Cue.NORMAL) || limit(words = false) != null) return null
            if (!has(Cue.EVER) && open.none { it.the<Sense.Time>()!!.period.let { period -> period.first != period.last } }) return null
            return ask(if (key == "hr_max") Want.MOST else Want.LEAST, Grain.DAY)
        }

        private fun days(): Question? {
            val unit = own.firstOrNull { it.the<Sense.Of>()?.unit?.ofDays == true && counted(it) }
            val timesOf = own.firstOrNull { it.the<Sense.Of>()?.unit == Measure.TIMES && counted(it) }
            val share = own.take(Cue.SHARE)
            val often = own.take(Cue.HOW_OFTEN)
            val counts = unit != null || timesOf != null || share != null || often != null
            val limit = limit(words = counts || has(Cue.EVER))
            if (!counts && limit == null) return null
            val grain = unit?.the<Sense.Of>()?.unit?.grain?.takeIf { it != Grain.DAY }
            use(Cue.HOW_MUCH, Cue.REACHES, Cue.WITH, Cue.IF, Cue.AT_NIGHT)
            return when {
                // A workout is counted by itself: "quantas corridas de mais de 5 km".
                about is About.Workouts && unit == null -> ask(if (often != null) Want.AVERAGE else Want.AMOUNT, Grain.WEEK.takeIf { often != null }, limit = limit)
                limit == null && timesOf != null && kind?.unit == Measure.TIMES -> ask(Want.AMOUNT)
                else -> ask(Want.DAYS, grain, limit = limit)
            }
        }

        private fun change(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            if (!lost && !has(*CHANGING) || !has(Cue.HOW_MUCH) && !(lost && open.isNotEmpty() && tense != Tense.PRESENT)) return null
            use(Cue.HOW_MUCH, *CHANGING)
            return ask(Want.CHANGE)
        }

        private fun trend(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            if (!lost && !has(Cue.TREND, Cue.THAN_BEFORE, *CHANGING, *COMPARATIVES) || has(Cue.NEED)) return null
            use(Cue.TREND, Cue.THAN_BEFORE, Cue.THAN, Cue.MUCH, Cue.LITTLE, Cue.HOW, *CHANGING, *COMPARATIVES)
            val question = ask(Want.TREND)
            // A day or two say nothing of a trend, but they stand somewhere.
            val span = question.span ?: return question
            return if (span.first != null && ChronoUnit.DAYS.between(span.first, span.last) < 3) question.copy(want = Want.HOW) else question
        }

        private fun usual(): Question? {
            if (!has(Cue.NORMAL) || !has(Cue.WHAT, Cue.HOW_MUCH, Cue.WHAT_TIME)) return null
            use(Cue.NORMAL)
            return ask(Want.USUAL)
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
            return ask(want)
        }

        private fun how(): Question? {
            if (!has(Cue.HOW, Cue.NORMAL, Cue.REGULAR, *JUDGING)) return null
            use(Cue.HOW, Cue.NORMAL, Cue.THAN, Cue.NOT, Cue.WHAT, Cue.CHANGES, *JUDGING)
            return ask(Want.HOW)
        }

        /** Where the words say no more than what it is about. */
        private fun bare(): Question {
            val asked = has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHAT_TIME)
            val want = when {
                about is About.Tag || about == About.Goals -> Want.DAYS
                asked && tense == Tense.PRESENT && (about is About.Workouts || kind?.habit == true) -> Want.AVERAGE
                asked || tense == Tense.PAST || has(Cue.LAST_ONE) || named().isNotEmpty() -> Want.AMOUNT
                else -> Want.HOW
            }
            use(Cue.LAST_ONE, Cue.WHAT_TIME, Cue.REACHES, Cue.EVER)
            return ask(want, Grain.WEEK.takeIf { want == Want.AVERAGE && about is About.Workouts })
        }
    }

    // What no rule took.

    private fun leftOut(question: Question?): List<String> {
        val asleep = (question?.about as? About.Number)?.let { AskNumbers[it.key].days != AskNumbers.Days.DAY } == true
        val places = cover.unknown.map { it to it + 1 } + all.filter { chunk ->
            question != null && !chunk.filler && !chunk.used && !(asleep && Cue.AT_NIGHT in chunk) && chunk.senses.any { it !in HARMLESS }
        }.map { it.from to it.to }
        return places.sortedBy { it.first }.map { (from, to) -> words.subList(from, to).joinToString(" ") { it.raw } }
    }

    private companion object {
        const val HABIT_CPAP = "auto_cpap"
        const val HABIT_LATE_BED = "auto_late_bed"

        val COMPARATIVES = arrayOf(Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.LATER, Cue.EARLIER)
        val CHANGING = arrayOf(Cue.UP, Cue.DOWN, Cue.IMPROVES, Cue.WORSENS, Cue.CHANGES)
        val JUDGING = arrayOf(Cue.GOOD, Cue.BAD, Cue.HIGH, Cue.LOW, Cue.ENOUGH, Cue.LITTLE, Cue.MUCH, Cue.LATE, Cue.EARLY)
        val SUPERLATIVES = arrayOf(Cue.GREATEST, Cue.SMALLEST, Cue.RECORD, Cue.LONGEST, Cue.SHORTEST, Cue.FASTEST, Cue.SLOWEST)

        /** Wants that look through all days there are where somebody says "já" or "alguma vez". */
        val SEARCHES = setOf(Want.DAYS, Want.LAST, Want.FIRST, Want.RUN, Want.MOST, Want.LEAST, Want.BEST, Want.WORST, Want.AMOUNT)

        /** Numbers that are the most or the least of something already. */
        val PEAKS = setOf("hr_max", "hr_min", "night_low")

        /** Words that lose nothing by not being used. */
        val HARMLESS: Set<Sense> = setOf(Cue.WHAT, Cue.WHAT_DOES, Cue.HOW_MUCH, Cue.HOW, Cue.AND, Cue.MUCH, Cue.HAVE, Cue.WITH, Cue.IF, Cue.WHAT_TIME, Cue.REACHES)
    }
}
