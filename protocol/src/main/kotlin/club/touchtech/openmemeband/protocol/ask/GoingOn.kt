package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Topics.workout

/** Takes what a question leaves out from the one [before] it: "e no mês passado?", "por quê?", "e quando bebo?". */
internal class GoingOn(before: List<Chunk>, said: List<Chunk>, private val calendar: Calendar) {
    private val old = before.map { it.at(it.from, old = true) }
    private val parts = Circumstances(old).parts()
    private val roles = Roles(parts.main)
    private val subject: Topic? = Topics.of(parts.main).firstOrNull()

    /** What the circumstances of before were: the "bebo" of "quando bebo". */
    private val given = Topics.of(parts.other).flatMapTo(HashSet()) { it.chunks }

    private val joined = said.firstOrNull()?.let { Cue.AND in it } == true
    private val new = if (joined) said.drop(1) else said
    private val content = new.filter { !it.filler && Cue.AND !in it }
    private val past = new.any { Tense.PAST in it.tenses }

    /** What begins the circumstances: "e quando bebo?", but not "e quando dormi mais?" nor "e quando acordei?". */
    private val marker = content.firstOrNull()?.takeIf { first ->
        val rest = content.drop(1)
        val asked = Cue.WHEN in first && (rest.has(Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.LAST_TIME, Cue.FIRST_TIME) || past && given.isEmpty())
        first.any(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER) && rest.any { !it.time } && !asked
    }
    private val beside = marker?.let { first -> new.filter { it.from >= first.from && !it.time } }.orEmpty()
    private val main = new - beside.toSet()
    private val topics = Topics.of(main)

    /** Whether only a unit tells that it is about something else: "e quantos km?" after the steps, but not "e à noite?". */
    private val guessed: Boolean = if (topics.isNotEmpty() || main.any { it.the<Sense.At>() != null && it.unit == null }) false else (Topics.guess(main) as? About.Number)?.let { guess ->
        when (val about = subject?.about) {
            is About.Number -> guess != about && (guess.key != "sleep" || AskNumbers[about.key].days == AskNumbers.Days.DAY)
            is About.Workouts -> guess.key == "sleep"
            else -> true
        }
    } == true

    /** All the words that make the question. Null where it stands by itself. */
    fun words(): List<Chunk>? {
        if (content.isEmpty() || old.isEmpty()) return null
        // "O que devo fazer hoje?" after the sleep asks for no night: it stands by itself unless it names what it is about.
        if (topics.isEmpty() && new.any { Cue.GUIDE in it }) return null
        (nth() ?: doing())?.let { return it }
        val named = topics.isNotEmpty() || main.has(Cue.GOALS, Cue.ALL_OF_IT)
        return if (joined || !named && marker == null) Merge().words() else sameTime()
    }

    /** "E a segunda?" after the best night is no Monday. */
    private fun nth(): List<Chunk>? {
        val chunk = content.singleOrNull()?.takeIf { old.has(*Cue.RANKING) } ?: return null
        val place = chunk.the<Sense.Nth>()?.place ?: return null
        return old.filterNot { said -> said.the<Sense.Value>().let { it != null && it.unit == null } } + chunk.meaning(Sense.Value(place.toDouble()))
    }

    /** "Isso afeta meu sono?": what does it is what was spoken of before. */
    private fun doing(): List<Chunk>? {
        val word = content.firstOrNull { it.any(Cue.AFFECTS, Cue.MAKES, Cue.IMPROVES, Cue.WORSENS, Cue.UP, Cue.DOWN, Cue.CHANGES) } ?: return null
        val named = topics.firstOrNull() ?: return null
        if (named.from < word.from || content.has(Cue.WHAT, Cue.WHAT_DOES, Cue.WHY, Cue.WHAT_AFFECTS, Cue.HOW_MUCH)) return null
        if (!word.any(Cue.AFFECTS, Cue.MAKES) && new.none { Cue.THIS in it && it.from < word.from }) return null
        val doer = old.filter { it in given }.ifEmpty { subject?.takeIf { it.about != named.about }?.chunks ?: return null }
        return doer + new.filter { it.from >= word.from }
    }

    /** Who tells what was without saying when speaks of the time they spoke of last. */
    private fun sameTime(): List<Chunk>? {
        val elsewhere = arrayOf(Cue.RECORD, Cue.LAST_TIME, Cue.FIRST_TIME, Cue.LAST_ONE, Cue.HOW_LONG_AGO, Cue.IN_A_ROW, Cue.EVER, Cue.HISTORY, Cue.THAN, Cue.COMPARE)
        if (!past || content.has(*elsewhere) || content.any { it.time || it.kind || it.the<Sense.Within>() != null || it.the<Sense.SameTime>() != null }) return null
        val time = old.singleOrNull { it.time || it.the<Sense.Days>()?.last != null } ?: return null
        return new + time
    }

    /** Puts what is said anew in the place of what it changes. */
    private inner class Merge {
        private val said = LinkedHashMap<Role, List<Chunk>>()
        private val dropped = HashSet<Chunk>()

        /** "No sábado" is the last one where what was is asked for, and all of them where what is usual is. */
        private val was = (new.takeIf { all -> all.any { it.tenses.isNotEmpty() } } ?: old).let { all -> all.none { Tense.PRESENT in it.tenses } && !all.has(Cue.AVERAGE, Cue.USUALLY) }

        private fun role(chunk: Chunk): Role = if (chunk in given) Role.GIVEN else roles.of(chunk)
        private fun olds(vararg which: Role): List<Chunk> = old.filter { role(it) in which }
        private fun named(chunk: Chunk): Boolean = chunk.time || was && chunk.the<Sense.Days>()?.last != null

        fun words(): List<Chunk> {
            sort()
            times()
            subject()
            asked()
            val out = ArrayList<Chunk>()
            val placed = HashSet<Role>()
            for (chunk in old) {
                val role = role(chunk)
                val place = if (role == Role.GIVEN && Role.GIVEN !in said) Role.BESIDE else role
                if (place in said) {
                    if (placed.add(place)) out += said.getValue(place)
                } else if (chunk !in dropped && !(role == Role.JOIN && Role.SUBJECT in said)) {
                    out += chunk
                }
            }
            val front = listOf(Role.NOTHING, Role.FRAME, Role.JUDGE, Role.SUBJECT).filter { it in said && it !in placed }
            val back = said.keys.filter { it !in placed && it !in front }.sortedBy { it == Role.BESIDE }
            return front.flatMap { said.getValue(it) } + out + back.flatMap { said.getValue(it) }
        }

        /** Finds what each new word is there for. One that holds two together goes with the second: "e calorias e distância?". */
        private fun sort() {
            val roles = Roles(main)
            val all = LinkedHashMap<Role, ArrayList<Chunk>>()
            for ((i, chunk) in main.withIndex()) {
                val role = roles.of(chunk)
                all.getOrPut(if (role == Role.JOIN) main.drop(i + 1).firstOrNull { !it.filler }?.let(roles::of) ?: role else role, ::ArrayList) += chunk
            }
            if (beside.isNotEmpty()) all[Role.BESIDE] = ArrayList(beside)
            said += all
        }

        private fun times() {
            val days = said[Role.KIND].orEmpty()
            // "Durmo pior quando bebo?", "e nos fins de semana?".
            if (days.isNotEmpty() && beside.isEmpty()) dropped += olds(Role.BESIDE, Role.GIVEN)
            val new = said[Role.TIME] ?: days.filter(::named).ifEmpty {
                // "E nos fins de semana?" after a single day.
                if (days.isNotEmpty()) dropped += olds(Role.TIME).filter { chunk -> chunk.period?.let { it.first == it.last } == true }
                return
            }
            val old = old.filter { role(it) == Role.TIME || role(it) == Role.KIND && named(it) }
            val first = old.firstOrNull(::named)
            // "Comparado com ontem?" holds what was asked about against another time.
            val held = first?.takeIf { new.firstOrNull { !it.filler }?.any(Cue.THAN, Cue.COMPARE, Cue.WITH) == true }
            said -= Role.TIME
            if (new === days) said -= Role.KIND
            dropped += old
            if (held == null && old.count(::named) > 1) dropped += this@GoingOn.old.filter { it.any(Cue.COMPARE, Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.OR) && it !in given }
            said[Role.TIME] = listOfNotNull(held) + new.map { chunk -> seen(chunk, first?.let { it.period ?: it.the<Sense.Days>()?.last }) }
        }

        /** "E na passada?", "e no mesmo período do ano passado?" tell a time by the one [before] it. */
        private fun seen(chunk: Chunk, before: Period?): Chunk {
            if (before == null) return chunk
            val same = chunk.the<Sense.SameTime>()
            val period = when {
                // "Quanto dormi hoje?", "e ontem?" are two nights.
                chunk.period?.near == true && calendar.lastNight(before) -> chunk.period!!.copy(apart = true)
                // "E no mês anterior?" after one night is the month before this one.
                Cue.THE_ONE_BEFORE in chunk -> if (chunk.period?.grain.let { it == null || it == before.grain }) calendar.before(before) else null
                same != null -> calendar.earlier(before, same)
                else -> null
            }
            return if (period != null) chunk.meaning(Sense.Time(period)) else chunk
        }

        private fun subject() {
            if (guessed) dropped += olds(Role.SUBJECT)
            val named = topics.firstOrNull()
            if (named != null && this@GoingOn.subject?.about is About.Workouts && Topics.ofWorkouts(named)) {
                // "Quantas vezes corri este mês?", "e calorias?" are those of the runs.
                said[Role.SUBJECT] = this@GoingOn.subject.chunks.filter { it.workout } + said.getValue(Role.SUBJECT)
            }
            // "Durmo pior quando bebo?", "e café?": what changes is the circumstance.
            if (named != null && beside.isEmpty() && named.number == null && given.isNotEmpty() && Topics.of(parts.other).first().number == null && this@GoingOn.subject?.number != null) {
                said[Role.GIVEN] = said.remove(Role.SUBJECT)!!
                return
            }
            if (named == null && !guessed) return
            // How often one ran is counted, but not how often one had steps.
            if (this@GoingOn.subject?.number == null && (guessed || named?.number != null)) dropped += olds(Role.FRAME).filter { chunk -> chunk.unit?.let { it.ofDays || it == Measure.TIMES } == true }
            if (Role.JUDGE in said) return
            // Six hours of sleep are no six of anything else.
            val amounts = olds(Role.JUDGE).filter { chunk -> chunk.senses.any { it is Sense.Value || it is Sense.Compare || it is Sense.Clock || it is Sense.Side || it is Sense.Between } }
            dropped += amounts
            if (amounts.isNotEmpty() && (guessed || named?.number != null)) dropped += olds(Role.FRAME)
        }

        /** What of the old goes with what is asked anew. */
        private fun asked() {
            val frame = said[Role.FRAME]
            val judged = olds(Role.JUDGE)
            if (frame != null && Role.JUDGE !in said) {
                val days = frame.has(Cue.WHEN, Cue.LAST_TIME, Cue.FIRST_TIME) || frame.any { it.unit?.ofDays == true || it.unit == Measure.TIMES }
                dropped += if (days) emptyList() else if (frame.has(Cue.HOW_MUCH)) judged.filterNot { it.any(Cue.UP, Cue.DOWN, Cue.CHANGES, Cue.IMPROVES, Cue.WORSENS) } else judged
                // "Por quê?" asks for all there is.
                if (frame.has(Cue.WHY)) dropped += olds(Role.BESIDE, Role.GIVEN)
            }
            // The last time may have been before all those days.
            if (frame != null && frame.has(Cue.LAST_TIME, Cue.HOW_LONG_AGO) && Role.TIME !in said) dropped += olds(Role.TIME)
            // "Isso é normal?" asks something else, "e a pior?" the same the other way, and "e de manhã?" the same of a part of the day.
            if (frame == null && judged.isEmpty() && said[Role.JUDGE].orEmpty().any { it.the<Sense.At>() == null }) dropped += olds(Role.FRAME)
        }
    }
}
