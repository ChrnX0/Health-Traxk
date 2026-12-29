package club.touchtech.openmemeband.protocol.ask

/** Takes what a question leaves out from the one [before] it: "e no mês passado?", "por quê?", "e quando bebo?". */
internal class GoingOn(before: List<Chunk>, said: List<Chunk>, private val calendar: Calendar) {
    private val old = before.map { it.at(it.from, old = true) }
    private val joined = said.firstOrNull()?.let { Cue.AND in it } == true
    private val new = if (joined) said.drop(1) else said
    private val content = new.filter { !it.filler && Cue.AND !in it }

    /** What begins the circumstances: "e quando bebo?", but not "e quando dormi mais?". */
    private val marker = content.firstOrNull()?.takeIf { first ->
        val rest = content.drop(1)
        first.any(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER) && rest.any { !it.time } && !(Cue.WHEN in first && rest.any { it.any(Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.LAST_TIME, Cue.FIRST_TIME) })
    }
    private val beside = marker?.let { first -> new.filter { it.from >= first.from && !it.time } }.orEmpty()
    private val main = new - beside.toSet()
    private val topics = Topics.of(main)

    /** All the words that make the question. Null where it stands by itself. */
    fun words(): List<Chunk>? {
        if (content.isEmpty() || old.isEmpty()) return null
        val named = topics.isNotEmpty() || Topics.guess(main) != null || main.has(Cue.GOAL, Cue.ALL_OF_IT)
        return if (!joined && (named || marker != null)) null else Merge().words()
    }

    /** Puts what is said anew in the place of what it changes. */
    private inner class Merge {
        private val parts = Circumstances(old).parts()
        private val roles = Roles(parts.main)
        private val given = Topics.of(parts.other).flatMapTo(HashSet()) { it.chunks }
        private val said = LinkedHashMap<Role, List<Chunk>>()
        private val dropped = HashSet<Chunk>()

        /** "No sábado" is the last one where what was is asked for, and all of them where what is usual is. */
        private val past = (new.takeIf { all -> all.any { it.tenses.isNotEmpty() } } ?: old).let { all -> all.none { Tense.PRESENT in it.tenses } && !all.has(Cue.AVERAGE, Cue.USUALLY) }

        private fun role(chunk: Chunk): Role = if (chunk in given) Role.GIVEN else roles.of(chunk)
        private fun olds(role: Role): List<Chunk> = old.filter { role(it) == role }
        private fun named(chunk: Chunk): Boolean = chunk.time || past && chunk.the<Sense.Days>()?.last != null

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
            val new = said[Role.TIME] ?: days.filter(::named).ifEmpty {
                // "E nos fins de semana?" after a single day.
                if (days.isNotEmpty()) dropped += olds(Role.TIME).filter { chunk -> chunk.period?.let { it.first == it.last } == true }
                return
            }
            val old = old.filter { role(it) == Role.TIME || role(it) == Role.KIND && named(it) }
            val first = old.firstOrNull(::named)
            val holds = new.firstOrNull { !it.filler }?.any(Cue.THAN, Cue.COMPARE, Cue.WITH) == true && first != null
            said -= Role.TIME
            if (new === days) said -= Role.KIND
            // "Comparado com ontem?" holds what was asked about against another time.
            dropped += if (holds) old - first!! else old
            if (!holds && old.count(::named) > 1) dropped += this@GoingOn.old.filter { it.any(Cue.COMPARE, Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.OR) && it !in given }
            said[Role.TIME] = new.map { chunk -> seen(chunk, first?.let { it.period ?: it.the<Sense.Days>()?.last }) }
        }

        /** "E na passada?", "e no mesmo período do ano passado?" tell a time by the one [before] it. */
        private fun seen(chunk: Chunk, before: Period?): Chunk {
            if (before == null) return chunk
            val same = chunk.the<Sense.SameTime>()
            val period = if (Cue.THE_ONE_BEFORE in chunk) calendar.before(before) else if (same != null) calendar.earlier(before, same.grain) else null
            return if (period != null) chunk.meaning(Sense.Time(period)) else chunk
        }

        private fun subject() {
            val named = topics.firstOrNull() ?: return
            // "Durmo pior quando bebo?", "e café?": what changes is the circumstance.
            if (beside.isEmpty() && named.number == null && given.isNotEmpty() && Topics.of(parts.other).first().number == null && Topics.of(parts.main).firstOrNull()?.number != null) {
                said[Role.GIVEN] = said.remove(Role.SUBJECT)!!
                return
            }
            if (Role.JUDGE in said) return
            // Six hours of sleep are no six of anything else.
            val amounts = olds(Role.JUDGE).filter { chunk -> chunk.senses.any { it is Sense.Value || it is Sense.Compare || it is Sense.Clock || it is Sense.Side || it is Sense.Between } }
            dropped += amounts
            if (amounts.isNotEmpty() && named.number != null) dropped += olds(Role.FRAME)
        }

        /** What of the old goes with what is asked anew. */
        private fun asked() {
            val frame = said[Role.FRAME]
            val judged = olds(Role.JUDGE)
            if (frame != null && Role.JUDGE !in said) {
                val days = frame.has(Cue.WHEN) || frame.any { it.unit?.ofDays == true }
                dropped += if (days) emptyList() else if (frame.has(Cue.HOW_MUCH)) judged.filterNot { it.any(Cue.UP, Cue.DOWN, Cue.CHANGES, Cue.IMPROVES, Cue.WORSENS) } else judged
                // "Por quê?" asks for all there is.
                if (frame.has(Cue.WHY)) dropped += old.filter { role(it) == Role.BESIDE || role(it) == Role.GIVEN }
            }
            // "Isso é normal?" asks something else, and "e a pior?" the same the other way.
            if (frame == null && Role.JUDGE in said && judged.isEmpty()) dropped += olds(Role.FRAME)
        }
    }
}
