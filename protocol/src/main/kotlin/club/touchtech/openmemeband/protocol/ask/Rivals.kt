package club.touchtech.openmemeband.protocol.ask

/**
 * Two sports or more that are held against each other: "corrida ou natação, qual queima mais calorias?". The [rest] asks the same of the first of them alone, which any question can be
 * read from, and [held] then puts the others beside it.
 */
internal class Rivals private constructor(val rest: List<Chunk>, private val others: List<String>, private val least: Boolean) {
    /** Two stand side by side. Of more it is told which of all sports it is, theirs among them. */
    fun held(question: Question): Question {
        val about = question.about as? About.Workouts ?: return question
        return if (others.size == 1) {
            question.copy(want = Want.AGAINST, by = null, top = 1, than = null, other = About.Workouts(others.single(), about.figure))
        } else {
            question.copy(about = About.Workouts(null, about.figure), want = if (least) Want.LEAST else Want.MOST, by = Grain.SPORT, top = 1)
        }
    }

    /** For what goes on from here, "e no mês passado?", unless it speaks of a sport of its own. */
    fun after(said: List<Chunk>): Rivals? = takeIf { said.none { Topics.sport(it) != null } }

    /** With one more of them, where nothing but that was said: "e musculação?". */
    fun with(said: List<Chunk>): Rivals? {
        val content = said.filterNot { it.filler || Cue.AND in it }
        val names = content.mapNotNull(Topics::sport)
        return if (names.isEmpty() || names.size < content.size) null else Rivals(rest, others + names, least)
    }

    companion object {
        /** Null where there are none, or where they are only the circumstances of something else: "durmo melhor depois de correr ou de nadar?". */
        fun of(said: List<Chunk>): Rivals? {
            val sports = said.filter { Topics.sport(it) != null }
            val names = sports.map { Topics.sport(it)!! }.distinct()
            if (names.size < 2) return null
            val between = said.filter { it.from >= sports.first().to && it.to <= sports.last().from }
            if (!between.has(Cue.OR, Cue.THAN, Cue.COMPARE) && between.none { it.the<Sense.Compare>() != null } && !said.has(Cue.COMPARE)) return null
            if (said.has(Cue.WITHOUT, Cue.WHY, Cue.WHAT_AFFECTS, Cue.AFFECTS, Cue.RELATION) || Topics.of(said - sports.toSet()).any { it.about !is About.Workouts && !Topics.ofWorkouts(it) }) return null
            val first = Topics.sport(sports.first())
            val gone = between.filter { it.filler || it.any(Cue.OR, Cue.THAN, Cue.AND, Cue.WITH) || it.the<Sense.Compare>() != null } + sports.filter { Topics.sport(it) != first } + said.filter { it.any(Cue.COMPARE, Cue.IF) }
            // What was cut out leaves one sentence.
            val rest = (said - gone.toSet()).map { Chunk(it.from, it.to, it.senses, it.said) }
            return Rivals(rest, names.drop(1), least = said.has(Cue.LESS, Cue.SMALLEST) || between.any { it.the<Sense.Compare>()?.than == Limit.Than.LESS })
        }
    }
}
