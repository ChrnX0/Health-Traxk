package club.touchtech.openmemeband.protocol.ask

/** What a word does in a question. */
internal enum class Role {
    /** What it is about. */
    SUBJECT,

    /** What is asked of that: "quanto", "em que dia", "a média". */
    FRAME,

    /** What it has to be, or is held to be: "mais", "mal", "menos de 6 horas". */
    JUDGE,

    /** Which days, together with the word that holds them against others: "do que ontem". */
    TIME,
    KIND,

    /** Under what circumstances, "quando", and what they are, "bebo". */
    BESIDE,
    GIVEN,
    JOIN,
    NOTHING,
}

/** Tells the [Role] of each of the words in [main]. All others are circumstances. */
internal class Roles(private val main: List<Chunk>) {
    private val subject = Topics.of(main).flatMapTo(HashSet()) { it.chunks }
    private val content = main.filterNot { it.filler }

    fun of(chunk: Chunk): Role = when {
        chunk !in main -> Role.BESIDE
        chunk in subject -> Role.SUBJECT
        chunk.dates || chunk.any(Cue.THAN, Cue.COMPARE, Cue.WITH) && content.firstOrNull { it.from >= chunk.to }?.dates == true && content.none { it.from < chunk.from && Cue.COMPARE in it && Cue.COMPARE in chunk } -> Role.TIME
        chunk.kind -> Role.KIND
        chunk.any(Cue.AND, Cue.OR) -> Role.JOIN
        chunk.filler -> Role.NOTHING
        chunk.any(*FRAMES) || chunk.unit != null || chunk.the<Sense.Per>() != null -> Role.FRAME
        else -> Role.JUDGE
    }

    fun all(role: Role): List<Chunk> = main.filter { of(it) == role }

    /** Words that name days, near or far. */
    private val Chunk.dates: Boolean get() = time || the<Sense.Within>() != null || the<Sense.SameTime>() != null || Cue.THE_ONE_BEFORE in this || Cue.THAN_BEFORE in this

    private companion object {
        val FRAMES = arrayOf(
            Cue.HOW_MUCH, Cue.WHAT, Cue.WHAT_DOES, Cue.WHEN, Cue.WHAT_TIME, Cue.HOW, Cue.WHY, Cue.HOW_LONG_AGO, Cue.HOW_OFTEN, Cue.WHAT_AFFECTS, Cue.AFFECTS, Cue.MAKES, Cue.SHARE, Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN,
            Cue.SPREAD, Cue.COMPARE, Cue.HISTORY, Cue.TREND, Cue.USUALLY, Cue.LAST_TIME, Cue.FIRST_TIME, Cue.IN_A_ROW, Cue.LAST_ONE, Cue.NEED, Cue.IF, Cue.EVER, Cue.THAN,
        )
    }
}

/** The words of one question. The days it counts must have been like those of [also] too: "quantas noites dormi mal e bebi". */
internal class Phrase(val parts: Parts, val also: List<Parts> = emptyList())

/** Cuts what was asked in one breath into one [Phrase] for each question, and gives each what it left for the others to say: "passos e calorias de hoje". */
internal class Clauses(private val parts: Parts) {
    private class Clause(val own: List<Chunk>) {
        val topics = Topics.of(own)
        val roles = Roles(own)
        fun has(vararg cues: Cue): Boolean = own.any { !it.filler && it.any(*cues) }
        fun all(role: Role): List<Chunk> = roles.all(role)
    }

    fun phrases(): List<Phrase> {
        val clauses = cut().map(::Clause)
        val others = others()
        if (clauses.size < 2) return others.map { Phrase(parts.with(parts.main.map { chunk -> chunk.again() }, it)) }
        val filled = clauses.indices.map { filled(it, clauses) }
        if (clauses[0].countsDays) {
            val also = clauses.indices.drop(1).filter { !clauses[it].has(Cue.HOW_MUCH, Cue.WHAT, Cue.HOW, Cue.WHY, Cue.WHEN, Cue.WHAT_TIME, *FIGURES) }
            if (also.isNotEmpty()) {
                val rest = filled.filterIndexed { i, _ -> i !in also }
                return rest.mapIndexed { i, words -> Phrase(parts.with(words), if (i == 0) also.map { Parts(emptyList(), clauses[it].conditions(), there = !clauses[it].has(Cue.NOT, Cue.WITHOUT)) } else emptyList()) }
            }
        }
        return filled.flatMap { words -> others.map { Phrase(parts.with(words.map { chunk -> chunk.again(chunk.taken) }, it.map { chunk -> chunk.again() })) } }
    }

    // Where one ends and the other begins.

    private fun cut(): List<List<Chunk>> {
        val segments = ArrayList<ArrayList<Chunk>>()
        for (chunk in parts.main) {
            if (segments.isEmpty() || chunk.pause || Cue.AND in chunk) segments += ArrayList<Chunk>()
            segments.last() += chunk
        }
        val workouts = Topics.of(parts.main).any { it.about is About.Workouts }
        val clauses = ArrayList<ArrayList<Chunk>>()
        // What came before the first one that says what it is about.
        val waiting = ArrayList<Chunk>()
        for ((i, segment) in segments.withIndex()) {
            val joined = Cue.AND in segment.first()
            when {
                names(segment, workouts, joined) -> {
                    // "A melhor e a pior noite".
                    if (joined && waiting.has(*FIGURES) && segment.has(*FIGURES)) {
                        clauses += ArrayList(waiting)
                        clauses += segment
                    } else {
                        clauses += ArrayList(waiting + segment)
                    }
                    waiting.clear()
                }
                clauses.isEmpty() -> waiting += segment
                joined && elliptic(segment, clauses.last()) -> clauses += segment
                // "Quantos dias dormi mal, e por quê?"
                segment.has(Cue.WHY) && clauses.last().has(Cue.HOW_MUCH, Cue.WHAT, Cue.WHEN) && i > 0 -> clauses += segment
                else -> clauses.last() += segment
            }
        }
        // "A melhor e a pior noite de novembro".
        if (clauses.isEmpty() && segments.size > 1 && segments.all { it.has(*FIGURES) } && segments.drop(1).all { Cue.AND in it.first() }) return segments
        if (clauses.isEmpty()) return listOf(parts.main)
        return clauses
    }

    /** Whether [segment] says by itself what it asks for. */
    private fun names(segment: List<Chunk>, workouts: Boolean, joined: Boolean): Boolean {
        if (Topics.of(segment).isNotEmpty()) return true
        val content = segment.filter { !it.filler && Cue.AND !in it }
        val unit = content.firstOrNull { it.unit?.let { unit -> !unit.ofDays && unit != Measure.TIMES } == true } ?: return false
        if (!segment.has(Cue.HOW_MUCH) && !(joined && content.first() == unit)) return false
        return workouts || Topics.guess(segment) != null
    }

    /** Whether [segment] asks something else of what [last] is about: "quantos passos dei hoje e a média da semana". */
    private fun elliptic(segment: List<Chunk>, last: List<Chunk>): Boolean {
        // "Em outubro e novembro ao todo" goes on with the days.
        val own = segment.filter { !it.filler && Cue.AND !in it }.takeWhile { !it.time && !it.kind }
        return own.has(*FIGURES) && last.has(Cue.HOW_MUCH, Cue.WHAT, Cue.HOW, *FIGURES) && !segment.has(Cue.IF)
    }

    // What each leaves for the others to say.

    private fun filled(at: Int, clauses: List<Clause>): List<Chunk> {
        val one = clauses[at]
        val earlier = (at - 1 downTo 0).map(clauses::get)
        val later = clauses.drop(at + 1)
        val taken = ArrayList<Chunk>()
        fun take(from: List<Clause>, vararg roles: Role) {
            from.firstOrNull { clause -> roles.any { clause.all(it).isNotEmpty() } }?.let { clause -> roles.forEach { taken += clause.all(it) } }
        }
        val asks = one.has(Cue.HOW_MUCH) && one.topics.isEmpty()
        if (one.topics.isEmpty()) {
            val from = (earlier + later).filter { clause -> !asks || clause.topics.any { it.about is About.Workouts } }.firstOrNull { it.topics.isNotEmpty() }
            val topic = from?.topics?.first()
            // "Minha pior pressão e minha melhor noite": a pressure has no nights, and the best of them is that of the sleep.
            val asleep = one.has(*FIGURES) && one.own.any { it.unit == Measure.NIGHTS } && (topic?.about is About.Workouts || topic?.number?.let { AskNumbers[it].days == AskNumbers.Days.DAY } == true)
            if (!asleep) topic?.chunks?.let { taken += it }
            if (from == null && one.own.none { it.unit?.ofDays == true }) (earlier + later).firstNotNullOfOrNull { clause -> clause.own.firstOrNull { it.unit?.ofDays == true } }?.let { taken += it }
        }
        if (one.all(Role.TIME).isEmpty()) take(later + earlier, Role.TIME)
        if (one.all(Role.KIND).isEmpty()) take(later + earlier, Role.KIND)
        val frame = one.all(Role.FRAME).isNotEmpty()
        val judge = one.all(Role.JUDGE).isNotEmpty()
        when {
            frame -> {}
            !judge && one.topics.isNotEmpty() -> take(earlier + later, Role.FRAME, Role.JUDGE)
            // "Em que dia dormi mais e andei menos", but not "quanto dormi e minha VFC caiu?".
            else -> earlier.firstOrNull { it.all(Role.FRAME).isNotEmpty() }?.let { clause ->
                val asked = clause.all(Role.FRAME)
                if (asked.has(Cue.WHEN, Cue.COMPARE, Cue.WHAT) || asked.any { it.unit?.ofDays == true } && !asked.has(Cue.HOW_MUCH)) taken += asked
            }
        }
        val fillers = if (one.own.any { it.tenses.isNotEmpty() }) emptyList() else (later + earlier).flatMap { it.own }.filter { it.filler && it.tenses.isNotEmpty() }.take(1)
        return (one.own.filterNot { Cue.AND in it } + (taken + fillers).distinct().map { it.again(taken = true) }).sortedBy { it.from }
    }

    private val Clause.countsDays: Boolean
        get() = (has(Cue.HOW_MUCH, Cue.SHARE) || has(Cue.WHAT) && !has(Cue.MORE, Cue.LESS)) && own.any { it.unit?.ofDays == true || it.unit == Measure.TIMES && topics.firstOrNull()?.about is About.Number } && !has(*FIGURES)

    /** What the days have to have had. When it was belongs to all of the question. */
    private fun Clause.conditions(): List<Chunk> = own.filter { chunk -> Cue.AND !in chunk && !chunk.time }.map { it.again() }

    // More than one circumstance.

    /** "Café e álcool atrapalham meu sono?" asks after each of them. */
    private fun others(): List<List<Chunk>> {
        val other = parts.other
        val each = parts.cause || other.has(Cue.OR)
        // "Depois de correr ou de nadar" are two, though both are workouts.
        if (!each || Topics.of(other).size < 2 && other.mapNotNull(Topics::sport).distinct().size < 2) return listOf(other)
        val segments = ArrayList<ArrayList<Chunk>>()
        for (chunk in other) {
            if (segments.isEmpty() || chunk.pause || chunk.any(Cue.AND, Cue.OR)) segments += ArrayList<Chunk>()
            segments.last() += chunk
        }
        val named = segments.filter { Topics.of(it).isNotEmpty() }
        if (named.size < 2) return listOf(other)
        // "Quando treino ou quando descanso?" names the same days twice.
        val rest = named.drop(1).filter { segment -> Topics.of(segment).first().number == "readiness" && Topics.of(named.first()).first().about is About.Workouts }
        (rest.flatten() + other.filter { Cue.OR in it }).forEach { it.used = true }
        return (named - rest.toSet()).map { segment -> segment.filterNot { it.any(Cue.AND, Cue.OR, Cue.IF) } }
    }

    private companion object {
        /** Words that ask something else each. */
        val FIGURES = arrayOf(
            Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN, Cue.SPREAD, Cue.RECORD, Cue.GREATEST, Cue.SMALLEST, Cue.BETTER, Cue.WORSE, Cue.LONGEST, Cue.SHORTEST, Cue.FASTEST, Cue.SLOWEST, Cue.TREND, Cue.HISTORY, Cue.LAST_TIME, Cue.FIRST_TIME,
        )
    }
}
