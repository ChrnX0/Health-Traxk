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

    fun questions(): List<Question> {
        val also = phrase.also.mapNotNull { Beside.of(it)?.which }
        val beside = if (parts.other.isEmpty()) null else Beside.of(parts)
        val main = Main(if (beside == null && !parts.causes) all else parts.main)
        val question = if (parts.causes) main.causes() else if (beside != null) main.compared(beside) else main.plain()
        return if (question == null) emptyList() else main.spoken.settled(question).map { it.copy(only = it.only + also) }
    }

    private val words: List<Chunk> get() = all + phrase.also.flatMap { it.all }

    /** What no rule took of what says something. */
    fun left(questions: List<Question>): List<Chunk> {
        // "Meu sono à noite" is all of it, and "meu peso de manhã" the only one of that day.
        val single = questions.any { (it.about as? About.Number)?.let { about -> !AskNumbers.ofWholeDays(about.key) && about.key !in PRESSURES } == true }
        return words.filter { chunk ->
            val part = single && chunk.any(Cue.AT_NIGHT, Cue.BY_DAY)
            chunk.missed || !chunk.filler && !chunk.used && !part && !(chunk.asksHour && byClock(questions)) && !(chunk.taken && chunk.unit != null) && chunk.senses.none { it in HARMLESS }
        }
    }

    /** Whether somebody asks at what hour, or for a part of the day, where only whole days are known. */
    fun byHour(questions: List<Question>): Boolean {
        val whole = questions.any { question -> listOf(question.about, question.other).any { it is About.Number && AskNumbers.ofWholeDays(it.key) } }
        return words.any { chunk ->
            when {
                chunk.asksHour -> !byClock(questions) && questions.none { it.beside is Which.Part }
                // "Às 7" of a workout, or of the pressure, is told back as what wasn't understood: those are told with their hour.
                Cue.O_CLOCK in chunk -> !chunk.used && questions.none { it.about is About.Workouts || (it.about as? About.Number)?.key in PRESSURES }
                else -> whole && !chunk.filler && !chunk.old && !chunk.taken && (chunk.period?.night == true || chunk.any(Cue.BY_DAY, Cue.AT_NIGHT))
            }
        }
    }

    private val Chunk.asksHour: Boolean get() = any(Cue.WHAT_TIME, Cue.HOUR_OF_DAY)

    /** Whether all that is asked is a time of the day, or began at one. */
    private fun byClock(questions: List<Question>): Boolean = questions.all { question ->
        when (val about = question.about) {
            is About.Number -> AskNumbers[about.key].clock || about.key == "bedtime_off"
            // Each of them is told with its hour.
            is About.Workouts -> question.want in setOf(Want.AMOUNT, Want.LAST, Want.FIRST, Want.EACH)
            else -> false
        }
    }

    /** What is asked, and all there is to say of it but the circumstances. */
    private inner class Main(private val part: List<Chunk>) {
        private val topics = Topics.of(part)
        private val tense = part.flatMap { it.tenses }.let { tenses -> listOf(Tense.PAST, Tense.PRESENT, Tense.IS).firstOrNull { it in tenses } }
        private val own = part.filterNot { it.filler }

        /** Where days are asked about themselves, "quantos dias de descanso", what they are. */
        private var themselves: Which.Workouts? = null
        private val about: About? = about()
        val spoken = SpokenDays(all, own, about, tense, now)
        private val kind: AskNumbers.Kind? = (about as? About.Number)?.let { AskNumbers[it.key] }

        /** Whether it is asked if somebody measured it, and not how much it was: "medi a pressão todos os dias?" */
        private val measured: Boolean = (about as? About.Number)?.key in AskNumbers.MEASURED && all.verb(Verb.MEASURE, Verb.WEIGH) != null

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
                // "Cochilos, quanto tempo": the diary tells on which days, and how long is what the band measured of them.
                about == About.Tag("nap") && own.any { (it.unit == Measure.HOURS || it.unit == Measure.MINUTES) && it.values.isEmpty() } -> About.Number("naps")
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
            all.singleOrNull { it.kind }?.the<Sense.Days>()?.which is Which.Workouts -> all.single { it.kind }.let { chunk ->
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
            has(Cue.COMPARE, Cue.THAN) && maxOf(all.count { it.time }, all.count { it.kind }) > 1 -> About.Everything
            else -> null
        }

        private val limits by lazy { Limits(own, about!!) }

        private fun ask(want: Want, by: Grain? = null, top: Int = 1, limit: Limit? = null, span: Span? = spoken.span(want), than: Span? = null, check: Limit.Value? = null, of: About = about!!): Question {
            own.filter { chunk -> chunk.unit?.let { Topics.fits(of, it) } == true }.forEach { it.used = true }
            // Whether the CPAP was worn at all is known of nights that have no hours of it.
            val worn = (of as? About.Number)?.key == "cpap_use" && want in COUNTED && (limit == null || limit == NONE)
            val asked = if (worn) About.Tag(Beside.CPAP, there = limit == null) else if (of is About.Number && want != Want.USUAL && !has(Cue.AVERAGE)) About.Number(Limits.peak(of.key, limit)) else of
            return Question(asked, want, by, top, span, than, spoken.only() + spoken.partly(), limit = limit.takeIf { !worn }, check = check)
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
            val limit = limits.value(taken) ?: (if (daily) limits.times() else null) ?: if (words || has(Cue.GOAL)) limits.word() else null
            if (not == null || !flips) return limit
            // "Dias sem treino", "não meditei", but "não treinei 3 vezes?" expects a yes.
            return if (limit != null) Limits.not(limit) ?: limit else if ((about is About.Workouts || kind?.adds == true || measured) && (!limits.counts || has(Cue.IN_A_ROW))) NONE else null
        }

        /** Whether "2 vezes" is how often it was on one day, or in one week, and not how many of those there were. */
        private val daily: Boolean = about is About.Workouts && !has(Cue.IN_A_ROW) && (has(Cue.LAST_TIME, Cue.FIRST_TIME, Cue.HOW_LONG_AGO, Cue.EACH) || own.any { it.unit?.ofDays == true })

        /** How many of the best: "as 5 melhores noites", "os 3 dias com mais passos". */
        private fun count(): Chunk? = own.firstOrNull { chunk ->
            val value = chunk.the<Sense.Value>()
            !chunk.used && value != null && value.lower == null && value.value % 1 == 0.0 && value.value in 1.0..100.0 && (value.unit == null || value.unit.ofDays)
        }

        // The ways to ask, from the plainest words to those that leave the most open.

        fun causes(): Question? {
            if (about == null) return null
            use(Cue.WHY, Cue.WHAT_AFFECTS, Cue.AFFECTS, Cue.MAKES, Cue.WITH, Cue.NOT, *Cue.COMPARATIVES, *Cue.CHANGING, *Cue.JUDGING)
            return ask(Want.CAUSES)
        }

        fun compared(beside: Beside): Question {
            // "Quantos dias dormi com o cpap" counts the days of the cpap.
            val counted = has(Cue.HOW_MUCH, Cue.SHARE) && own.any { it.unit?.let { unit -> unit.ofDays || unit == Measure.TIMES } == true }
            val alone = own.none { it.any(*Cue.COMPARATIVES, *Cue.CHANGING, *Cue.JUDGING) || it.the<Sense.Value>() != null }
            if (counted && alone && (about as? About.Number)?.key == "sleep") {
                val which = beside.which
                val what = if (which is Which.Tag) About.Tag(which.key, which.there) else if (which is Which.Workouts && which.there) About.Workouts(which.sport) else null
                if (what != null) return ask(Want.DAYS).copy(about = what)
            }
            val about = about ?: About.Everything
            use(Cue.HOW_MUCH, Cue.HOW, Cue.AVERAGE, Cue.USUALLY, Cue.COMPARE, Cue.GREATEST, Cue.SMALLEST, *Cue.COMPARATIVES, *Cue.CHANGING, *Cue.JUDGING)
            val span = if (this.about == null) null else spoken.span(Want.GROUPS)
            val question = Question(about, if (beside.which != null) Want.GROUPS else Want.TOGETHER, only = if (this.about == null) emptyList() else spoken.only() + spoken.partly(), beside = beside.which, other = beside.other)
            // One night can't be held against itself: "o cochilo piora minha noite?".
            return if (span == null || span.first == span.last) question else question.copy(span = span)
        }

        fun plain(): Question? {
            if (about == null) return null
            if (about == About.Everything) return against() ?: kindsOfDays() ?: overview()
            return missing() ?: inARow() ?: longAgo() ?: time() ?: against() ?: lastOne() ?: kindsOfDays() ?: partsOfTheDay() ?: moved() ?: always() ?: each() ?: lap() ?: superlative() ?: days() ?: change() ?: trend() ?: usual() ?: need() ?: figures() ?: how() ?: bare()
        }

        private fun overview(): Question {
            val question = ask(Want.HOW)
            use(Cue.CHANGES, Cue.HOW, Cue.BETTER, Cue.WORSE, Cue.IMPROVES, Cue.WORSENS, *Cue.JUDGING)
            // "Como foi meu dia?"
            val today = question.span == null && part.any { Cue.ALL_OF_IT in it && it.unit == Measure.DAYS && !it.many }
            return if (today) question.copy(span = Span(now.today, now.today)) else question
        }

        /** "Quantos passos faltam para a meta?", "how many steps until 10k?" */
        private fun missing(): Question? {
            val goal = about == About.Goals || has(Cue.GOAL)
            val until = own.firstOrNull { chunk -> chunk.the<Sense.Side>()?.after == false && next(chunk)?.let { it.values.isNotEmpty() && it.the<Sense.Clock>() == null } == true }
            val amount = own.any { it.values.isNotEmpty() }
            val asked = when {
                has(Cue.MISSING) -> goal || (about is About.Number || about is About.Workouts && own.none { it.unit?.ofDays == true }) && (has(Cue.HOW_MUCH) || amount)
                // "Quantos passos a mais preciso para bater a meta?"
                has(Cue.NEED) && has(Cue.REACHES) && has(Cue.HOW_MUCH) -> goal || amount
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
            // "Quantas semanas seguidas treinei 3 vezes?", "corri 4 semanas seguidas?"
            val grain = own.firstNotNullOfOrNull { chunk -> (listOf(chunk.unit) + chunk.values.map { it.unit }).firstNotNullOfOrNull { unit -> unit?.grain?.takeIf { it in OF_MANY } } }
                ?: return ask(Want.RUN, limit = limit(words = true), check = limits.count())
            own.filter { it.unit?.grain == grain || it.the<Sense.Per>()?.grain == grain }.forEach { it.used = true }
            val check = limits.many(grain)
            return ask(Want.RUN, grain, limit = limit(words = true) ?: limits.count(), check = check)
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
            val night = spoken.open.firstOrNull { it.period!!.lastOne }
            if (night != null) {
                val limit = limit(words = true) ?: return null
                spoken.spend(night)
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
            val named = spoken.named()
            val periods = named.map { spoken.period(it) }
            val compared = has(Cue.COMPARE)
            // "Que" holds two times apart only after "mais", and "mais que" takes it in where no number follows.
            val than = own.firstOrNull { chunk ->
                val after = next(chunk)
                val time = after != null && (after in named || Cue.THE_ONE_BEFORE in after)
                time && (Cue.THAN in chunk && Cue.WHAT !in chunk || chunk.the<Sense.Compare>() != null && Cue.REACHES !in chunk && chunk.values.isEmpty())
            } ?: all.firstOrNull { chunk ->
                val after = next(chunk)
                Cue.THAN in chunk && chunk.filler && after != null && (after in named || Cue.THE_ONE_BEFORE in after) && own.any { it.to <= chunk.from && it.any(*Cue.COMPARATIVES, *Cue.CHANGING) }
            }
            val or = own.any { Cue.OR in it && named.any { time -> time.to <= it.from } && named.any { time -> time.from >= it.to } }
            val same = own.firstOrNull { it.the<Sense.SameTime>() != null }
            val ends = periods.singleOrNull()?.ends
            // "Treinei 3 vezes essa semana e na passada?" is asked of both.
            if (periods.size == 1 && than == null && !compared && limits.counts && own.filterNot { it.time }.take(Cue.THE_ONE_BEFORE) != null) {
                calendar.before(periods[0])?.let { spoken.add(it) }
                return null
            }
            val (one, other) = when {
                // "Este mês e o mesmo período do ano passado".
                same != null -> same.the<Sense.SameTime>()!!.let { sense -> (periods.firstOrNull() ?: if (sense.whole) calendar.one(Grain.MONTH) else calendar.last(4, Grain.WEEK)!!).let { it to calendar.earlier(it, sense) } }
                ends != null && (compared || or) -> ends
                periods.size > 1 && (than != null || compared || or) -> periods[0] to periods[1]
                periods.size == 1 && own.filterNot { it.time }.take(Cue.THE_ONE_BEFORE) != null -> periods[0] to (calendar.before(periods[0]) ?: return null)
                periods.size == 1 && than != null && than.from < named[0].from -> spoken.current(periods[0]) to periods[0]
                periods.size == 1 && compared -> periods[0] to (calendar.before(periods[0]) ?: return null)
                else -> return null
            }
            named.take(2).forEach { spoken.spend(it) }
            than?.used = true
            same?.used = true
            use(Cue.COMPARE, Cue.THAN, Cue.OR, Cue.WITH, Cue.HOW_MUCH, Cue.AVERAGE, Cue.TOTAL, Cue.USUALLY, *Cue.COMPARATIVES, *Cue.CHANGING)
            val span = spoken.dated(one)
            // "Mais hoje do que ontem" are two nights, though either word alone means the last one.
            val against = spoken.dated(spoken.alike(one, other)).let { if (it == span && it.first != null) Span(it.first.minusDays(1), it.last.minusDays(1)) else it }
            return ask(Want.AGAINST, span = span, than = against)
        }

        /** Days of one kind against the others: "durmo mais no fim de semana?". */
        private fun kindsOfDays(): Question? {
            val named = spoken.kinds.filter { !it.used && it !in spoken.lastOnes }.ifEmpty { spoken.kinds.takeIf { it.size > 1 }.orEmpty() }
            if (named.isEmpty()) return null
            val which = named.map { it.the<Sense.Days>()!!.which }
            val single = which.all { it is Which.Weekdays && it.days.size == 1 }
            val or = which.size > 1 && has(Cue.OR)
            val both = which.size > 1 && !single && (or || has(Cue.COMPARE, Cue.THAN) || apart(which[0], which[1]))
            // "Como durmo em dias de treino?" is of no use without the other days beside it.
            val noted = which.all { it is Which.Workouts || it is Which.Tag } && !has(Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN)
            if (!both && (has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.WHAT_TIME, Cue.SHARE) || !or && !noted && !has(*Cue.COMPARATIVES, *Cue.CHANGING))) return null
            use(Cue.OR, Cue.THAN, Cue.COMPARE, Cue.HOW_MUCH, Cue.AVERAGE, Cue.GREATEST, Cue.SMALLEST, *Cue.COMPARATIVES, *Cue.CHANGING)
            if (or && single) return ask(Want.EACH, Grain.WEEKDAY)
            named.forEach { it.used = true }
            return ask(Want.GROUPS).copy(beside = which.first())
        }

        /** "Minha pressão é mais alta de manhã ou à noite?", "a que horas costumo treinar?" */
        private fun partsOfTheDay(): Question? {
            if (!parted) return null
            val named = own.mapNotNull { it.the<Sense.At>()?.part }.distinct()
            val compares = has(Cue.FASTEST, Cue.SLOWEST, *Cue.COMPARATIVES, *Cue.CHANGING)
            val asked = has(Cue.HOUR_OF_DAY) && (tense != null || compares) || has(Cue.WHAT_TIME) && (compares || tense != null && tense != Tense.PAST)
            if (!asked && (named.isEmpty() || named.size == 1 && (has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.OF_ALL) || !has(*Cue.COMPARATIVES, *Cue.CHANGING)))) return null
            // "O melhor horário para correr" is the one with the shortest kilometres. Of what has none nobody can tell.
            val workouts = about as? About.Workouts
            val better = workouts != null && workouts.figure == null && has(Cue.BETTER, Cue.WORSE, Cue.FASTEST, Cue.SLOWEST)
            if (better && workouts!!.sport !in Sports.PACED) return null
            use(Cue.HOUR_OF_DAY, Cue.WHAT_TIME, Cue.WHAT, Cue.WHEN, Cue.OF_ALL, Cue.FASTEST, Cue.SLOWEST)
            use(Cue.OR, Cue.THAN, Cue.COMPARE, Cue.WITH, Cue.HOW_MUCH, Cue.HOW, Cue.AVERAGE, Cue.USUALLY, Cue.GREATEST, Cue.SMALLEST, *Cue.COMPARATIVES, *Cue.CHANGING, *Cue.JUDGING)
            val question = ask(Want.GROUPS, of = if (better) workouts!!.copy(figure = Figure.PACE) else about!!)
            return question.copy(only = question.only.filter { it !is Which.Part }, beside = Which.Part(named.firstOrNull() ?: HomePressure.Part.MORNING))
        }

        /** Whether no day can be both. */
        private fun apart(one: Which, other: Which): Boolean = when (one) {
            is Which.Weekdays -> other is Which.Weekdays && (one.days intersect other.days).isEmpty() || other == Which.Holiday && one.week
            is Which.Kind -> other is Which.Kind && other.kind != one.kind || other == Which.Holiday && one.kind == DayKind.WORK
            else -> other != one
        }

        /** "Perdi 3 kg este mês?", "meu peso caiu mais de 3 kg?" */
        private fun moved(): Question? {
            val change = limits.change ?: return null
            // By how much for each week is nothing that is counted here: "perco 1 kg por semana?" is told whether it goes down, and what was left out.
            if (tense == Tense.PRESENT || own.any { it.the<Sense.Per>() != null }) return trend()
            // Neither is when it was, nor how often.
            own.filter { Cue.WHEN in it || it.unit == Measure.TIMES && counted(it) }.forEach { it.missed = true }
            use(Cue.UP, Cue.DOWN)
            return ask(Want.CHANGE, check = change.take())
        }

        /** "Treinei todos os dias essa semana?", "durmo 8 horas toda noite?" */
        private fun always(): Question? {
            // "Fiz um treino por dia?" is asked of every one of them, "ando 10 mil passos por dia?" of what is usual.
            val each = own.firstOrNull { Cue.EACH in it } ?: own.firstOrNull { it.the<Sense.Per>()?.grain == Grain.DAY && about is About.Workouts && limits.counts } ?: return null
            val held = own.any { !it.time && it.values.isNotEmpty() } || has(Cue.O_CLOCK, Cue.GOAL, *Cue.JUDGING)
            val cpap = !held && (about as? About.Number)?.key == "cpap_use"
            if (!held && (about is About.Workouts && about.figure != null || about is About.Number && !cpap && !measured && !kind!!.adds)) return null
            if (has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, Cue.WHAT_TIME, Cue.HOW, Cue.AVERAGE, Cue.TOTAL, *Cue.SUPERLATIVES, *Cue.COMPARATIVES, *Cue.CHANGING)) return null
            val grain = each.the<Sense.Per>()!!.grain.takeIf { it != Grain.DAY }
            each.used = true
            // "Treino 3 dias toda semana".
            val limit = limit(words = true) ?: (if (grain != null || Cue.EACH !in each) limits.count() else null)?.takeIf { it != SOME }
            use(Cue.REACHES, Cue.USUALLY)
            return ask(Want.DAYS, grain, limit = limit, of = (about as? About.Workouts)?.copy(figure = null) ?: about!!).copy(every = true)
        }

        private fun each(): Question? {
            val free = !has(*Cue.SUPERLATIVES)
            // "Quais esportes fiz", "quantos esportes diferentes", but "quanto esporte fiz" asks how much.
            val sports = own.firstOrNull { it.unit == Measure.SPORTS && (it.many || own.lastOrNull { before -> before.to <= it.from }?.any(Cue.WHAT) == true) }
            if (sports != null && free && !has(*Cue.COMPARATIVES)) {
                use(Cue.HOW_MUCH)
                return ask(Want.EACH, Grain.SPORT)
            }
            // "Quanto ando em uma semana" is said of every one of them.
            val within = own.firstOrNull { it.the<Sense.Within>() != null && tense == Tense.PRESENT && it.unit?.grain != null && !has(*Cue.COMPARATIVES, *Cue.CHANGING) }
            val per = own.firstOrNull { it.the<Sense.Per>() != null } ?: within
            val (grain, each) = per?.the<Sense.Per>() ?: Sense.Per(within?.unit?.grain ?: Grain.DAY)
            val history = has(Cue.HISTORY) && own.none { chunk -> judged(chunk) }
            if (per == null && !history || !history && !each && grain == Grain.DAY || !free) return null
            per?.used = true
            // "Quantas noites por semana durmo menos de 6 horas?"
            val asks = own.any { (it.unit?.ofDays == true || it.unit == Measure.TIMES) && counted(it) }
            // "Treino 3 vezes por semana?", "durmo mal 2 noites por semana?"
            val named = !asks && limits.counts
            val byDays = limits.byDays
            val limit = if (grain == Grain.SPORT) null else limit(words = asks || named)
            use(Cue.HISTORY, Cue.HOW_MUCH, Cue.AVERAGE, Cue.HOW_OFTEN, Cue.USUALLY, Cue.TOTAL, Cue.REACHES)
            if (named) return ask(Want.AVERAGE, grain, limit = limit ?: if (byDays && about is About.Workouts) SOME else null, check = limits.count())
            // "Corro mais de 20 km por semana?" is said of all that one runs in it.
            val whole = (limit as? Limit.Value)?.takeIf { !asks && !each && grain in OF_MANY && !has(Cue.HOW_MUCH, Cue.WHAT) && if (about is About.Workouts) it.figure in SUMS && !limits.ofEach else about is About.Number }
            if (whole != null) return ask(Want.AVERAGE, grain, check = whole, of = (about as? About.Workouts)?.copy(figure = whole.figure) ?: about!!)
            // "Quantas vezes treino por semana" asks for what is usual, "treinos por semana" for each of them.
            val usual = !each && !history && grain != Grain.WEEKDAY && (tense == Tense.PRESENT || grain == Grain.WORKOUT)
            return ask(if (usual) Want.AVERAGE else Want.EACH, grain.takeIf { per != null }, limit = limit)
        }

        /** "Em quanto tempo corri 5 km", "corri 5 km em menos de 30 minutos?" */
        private fun lap(): Question? {
            val sport = (about as? About.Workouts)?.sport
            if (sport in Sports.PACED && !has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN, *Cue.COMPARATIVES, *Cue.SUPERLATIVES)) {
                val way = own.indexOfFirst { it.values.any { value -> value.unit?.into(Measure.METERS) != null } }
                if (way >= 0 && own.drop(way + 1).any { it.values.any { value -> value.unit?.into(Measure.MINUTES) != null } }) {
                    val limit = limit(words = false)
                    val check = limits.within()
                    // The fastest there was tells whether any was as fast.
                    if (check != null) return ask(Want.BEST, Grain.WORKOUT, limit = limit, check = check, of = About.Workouts(sport, Figure.PACE))
                }
            }
            if ((about as? About.Workouts)?.figure != Figure.PACE || has(*Cue.COMPARATIVES, *Cue.SUPERLATIVES) || !part.counts(Measure.HOURS, Measure.MINUTES)) return null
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
            val strong = own.firstOrNull { it.any(*Cue.SUPERLATIVES) }?.takeUnless { chunk ->
                val faster = chunk.any(Cue.FASTEST, Cue.SLOWEST)
                named == null && !has(Cue.WHEN) && !chunk.any(Cue.WHAT, Cue.OF_ALL) &&
                    (!which && now(chunk) && (faster || chunk.any(*Cue.COMPARATIVES)) || faster && sport && own.none { it.the<Sense.Sport>() != null })
            }
            // "Estou dormindo mais" compares with before, "em que dia dormi mais" with the other days.
            val word = strong ?: own.firstOrNull { it.any(*Cue.COMPARATIVES) }?.takeIf { chunk ->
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

        /** Whether [chunk] says how something is, "minha corrida está mais rápida", and not which one it is. */
        private fun now(chunk: Chunk): Boolean = all.lastOrNull { it.to <= chunk.from && Cue.MUCH !in it }?.let { it.filler && it.tenses.isNotEmpty() } == true

        /** Whether [chunk] says of what there are how many, or which: "quantos dias", "quais noites", "os dias em que". */
        private fun counted(chunk: Chunk): Boolean {
            // "Quantas boas noites".
            val before = own.lastOrNull { it.to <= chunk.from && !it.any(*Cue.JUDGING) }
            if (before?.any(Cue.HOW_MUCH, Cue.SHARE) == true) return true
            // "Noite com mais despertares" is the first of them all.
            return Cue.IF in chunk && (has(Cue.HOW_MUCH) || (before == null || Cue.HISTORY in before) && next(chunk)?.any(*Cue.COMPARATIVES) != true)
        }

        /** "Noites ruins", "boas noites": a unit of days and right beside it how they have to be. */
        private fun judged(chunk: Chunk): Boolean =
            chunk.unit?.ofDays == true && (all.firstOrNull { it.from >= chunk.to }?.any(*Cue.JUDGING) == true || chunk.many && all.lastOrNull { it.to <= chunk.from }?.any(Cue.GOOD, Cue.BAD) == true)

        /** "A frequência máxima" of many days is the greatest of them. */
        private fun pulse(): Question? {
            val key = (about as? About.Number)?.key ?: return null
            if (key !in PEAKS || has(*Cue.COMPARATIVES, *Cue.CHANGING, *Cue.JUDGING, Cue.HOW, Cue.AVERAGE, Cue.NORMAL) || own.any { !it.used && it.values.isNotEmpty() }) return null
            if (!has(Cue.EVER) && spoken.open.none { it.period!!.let { period -> period.first != period.last } }) return null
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
            if (!counts && (has(Cue.NORMAL) || weighed)) return null
            // "Dormi mal 3 noites essa semana?", "treinei 3 vezes?", but "treinei 2 vezes no mesmo dia?" is asked of each.
            // Whether one day had two naps is nothing that the diary tells.
            val named = !counts && limits.counts && (limits.byDays || !daily) && !has(Cue.HOW_MUCH, Cue.WHAT, Cue.HOW) && !(about is About.Tag && spoken.single)
            val byDays = limits.byDays
            val limit = limit(words = counts || named || has(Cue.EVER))
            if (!counts && !named && limit == null) return null
            val plain = !counts && !named && limit is Limit.Value
            if (plain) stands(limit as Limit.Value)?.let { return it }
            val grain = unit?.unit?.grain?.takeIf { it != Grain.DAY }
            val check = if (named) limits.count() else null
            use(Cue.HOW_MUCH, Cue.REACHES, Cue.WITH, Cue.IF, Cue.HISTORY)
            if (limit == null && timesOf != null && kind?.unit == Measure.TIMES) return figures() ?: bare()
            // The words that say what the amount is of have said all they had to: "quantos treinos com o batimento acima de 150".
            val of = (about as? About.Workouts)?.takeIf { limits.owns(limit) }?.copy(figure = null) ?: about!!
            // A workout is counted by itself: "quantas corridas de mais de 5 km". On how many of them there were on one day only days are counted.
            val single = about is About.Workouts && unit == null && !(named && byDays) && (limit !is Limit.Value || limit.figure != null || limit == NONE)
            val question = when {
                single -> ask(if (often != null) Want.AVERAGE else Want.AMOUNT, Grain.WEEK.takeIf { often != null }, limit = limit, of = of)
                else -> ask(Want.DAYS, grain, limit = limit, of = of)
            }
            return if (plain) together(question, limit as Limit.Value) ?: question else question.copy(check = check)
        }

        /** Whether an amount is all that is judged: "13 por 8 é bom?", "10 mil passos é muito?" */
        private val weighed: Boolean get() {
            val amount = own.firstOrNull { !it.time && it.values.isNotEmpty() } ?: return false
            return tense == Tense.IS && own.none { it.the<Sense.Compare>() != null } && own.firstOrNull { it.from >= amount.to && it.key == null }?.any(*Cue.JUDGING) == true
        }

        /** "Durmo mais de 7 horas?", "meu peso está abaixo de 80?": how something is, held against [limit]. */
        private fun stands(limit: Limit.Value): Question? {
            val workouts = about as? About.Workouts
            if (workouts != null && limit.figure == null || has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN) || own.any { Cue.NOT in it && Cue.EVER in it } || has(Cue.EVER) && tense == Tense.PAST || spoken.single) return null
            val sport = own.firstOrNull { it.the<Sense.Sport>() != null }
            val average = own.any { Cue.AVERAGE in it && (sport == null || !limits.ofEach || it.from < sport.from) } || own.any { it.the<Sense.Per>()?.grain == Grain.DAY }
            val now = (tense == Tense.PRESENT || tense == Tense.IS) && !has(Cue.REACHES) && (workouts == null || !limits.ofEach)
            if (!average && !now) return null
            own.filter { it.the<Sense.Per>()?.grain == Grain.DAY }.forEach { it.used = true }
            use(Cue.AVERAGE, Cue.USUALLY, Cue.EVER, Cue.REACHES)
            val held = average || workouts != null || kind?.habit == true
            return ask(if (held) Want.AVERAGE else Want.HOW, check = limit, of = workouts?.copy(figure = limit.figure) ?: about!!)
        }

        /** "Corri 50 km este mês?" is asked of all that one ran, and "andei 50 mil passos essa semana?" of all days of it. */
        private fun together(question: Question, limit: Limit.Value): Question? {
            val span = question.span?.takeIf { it.first != null && !has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN) } ?: return null
            val workouts = about as? About.Workouts
            val want = when {
                workouts != null -> Want.AMOUNT.takeIf { limit.figure in SUMS && !limits.ofEach && (workouts.figure == null || workouts.figure == limit.figure) }
                kind == null || span.first == span.last -> null
                kind.adds && kind.days == AskNumbers.Days.DAY -> Want.AMOUNT
                // Nobody sleeps longer than a day in one night.
                kind.unit == Measure.MINUTES && limit.value > 1_440 -> Want.TOTAL
                else -> null
            } ?: return null
            return question.copy(about = workouts?.copy(figure = limit.figure) ?: about!!, want = want, by = null, limit = null, check = limit)
        }

        private fun change(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            val within = own.any { it.the<Sense.Within>() != null }
            if (!lost && !has(*Cue.CHANGING) || !has(Cue.HOW_MUCH) && !(lost && (spoken.open.isNotEmpty() || within) && tense != Tense.PRESENT)) return null
            use(Cue.HOW_MUCH, *Cue.CHANGING)
            return ask(Want.CHANGE)
        }

        private fun trend(): Question? {
            val lost = own.any { it.the<Sense.Act>()?.verb in setOf(Verb.LOSE, Verb.GAIN) }
            if (!lost && !has(Cue.TREND, Cue.THAN_BEFORE, Cue.FASTEST, Cue.SLOWEST, *Cue.CHANGING, *Cue.COMPARATIVES) || has(Cue.NEED)) return null
            use(Cue.TREND, Cue.THAN_BEFORE, Cue.THAN, Cue.MUCH, Cue.LITTLE, Cue.HOW, Cue.FASTEST, Cue.SLOWEST, *Cue.CHANGING, *Cue.COMPARATIVES)
            val question = ask(Want.TREND)
            // A day or two say nothing of a trend, but they stand somewhere.
            val span = question.span ?: return question
            return if (span.first != null && ChronoUnit.DAYS.between(span.first, span.last) < 3) question.copy(want = Want.HOW) else question
        }

        private fun usual(): Question? {
            val weighed = weighed
            if (!has(Cue.NORMAL) && !weighed) return null
            val limit = limit(words = false)
            if (limit == null && !has(Cue.WHAT, Cue.HOW_MUCH, Cue.WHAT_TIME)) return null
            use(Cue.NORMAL)
            if (weighed) use(*Cue.JUDGING)
            // It always is that of a day.
            own.filter { it.the<Sense.Per>()?.grain == Grain.DAY }.forEach { it.used = true }
            // The usual time to go to bed is the average one.
            return ask(if (kind?.clock == true && limit == null) Want.AVERAGE else Want.USUAL, limit = limit)
        }

        private fun need(): Question? {
            if (own.take(Cue.NEED) == null) return null
            use(Cue.HOW_MUCH, *Cue.COMPARATIVES)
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
            if (!has(Cue.HOW, Cue.NORMAL, Cue.REGULAR, *Cue.JUDGING)) return null
            use(Cue.HOW, Cue.NORMAL, Cue.THAN, Cue.NOT, Cue.WHAT, Cue.CHANGES, *Cue.JUDGING)
            return ask(Want.HOW)
        }

        /** Where the words say no more than what it is about. */
        private fun bare(): Question {
            val asked = has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHAT_TIME, Cue.SHARE) || kind?.clock == true && own.take(Cue.WHEN) != null
            // "Quantos passos tenho hoje?"
            val day = spoken.single
            val want = when {
                about is About.Tag || about == About.Goals -> Want.DAYS
                asked && !day && tense == Tense.PRESENT && (about is About.Workouts || kind?.habit == true) -> Want.AVERAGE
                asked || tense == Tense.PAST || has(Cue.LAST_ONE) || spoken.named().isNotEmpty() -> Want.AMOUNT
                else -> Want.HOW
            }
            use(Cue.LAST_ONE, Cue.WHAT_TIME, Cue.REACHES, Cue.EVER, Cue.SHARE)
            return ask(want, Grain.WEEK.takeIf { want == Want.AVERAGE && about is About.Workouts && about.figure in OF_A_WEEK })
        }
    }

    private companion object {
        /** Of what adds up, no more than nothing. */
        val NONE = Limit.Value(Than.AT_MOST, 0.0)
        val SOME = Limit.Value(Than.AT_LEAST, 1.0)

        /** What asks which days had it, or how many. */
        val COUNTED = setOf(Want.DAYS, Want.LAST, Want.FIRST, Want.RUN)

        /** What all workouts of a time have together. */
        val SUMS = setOf(Figure.DISTANCE, Figure.TIME, Figure.ENERGY, Figure.CLIMB)

        /** What has more than one day in it. */
        val OF_MANY = setOf(Grain.WEEK, Grain.MONTH, Grain.YEAR)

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
