package club.touchtech.openmemeband.protocol.ask

/** Something a question speaks of, and the words that said so. */
internal class Topic(val about: About, val chunks: List<Chunk>) {
    val from: Int get() = chunks.minOf { it.from }
    val number: String? get() = (about as? About.Number)?.key

    fun use(): Topic = apply { chunks.forEach { it.used = true } }
}

internal fun List<Chunk>.has(vararg cues: Cue): Boolean = any { it.any(*cues) }

/** The first of them that says one of [cues], which has then found its use. */
internal fun List<Chunk>.take(vararg cues: Cue): Chunk? = firstOrNull { it.any(*cues) }?.also { it.used = true }

internal fun List<Chunk>.verb(vararg verbs: Verb): Chunk? = firstOrNull { it.the<Sense.Act>()?.verb in verbs }
internal fun List<Chunk>.counts(vararg units: Measure): Boolean = any { it.unit in units }

/** Finds what some words of a question speak of. */
internal object Topics {
    private val WORKOUT_VERBS = mapOf(Verb.RUN to Sports.RUN, Verb.RIDE to Sports.RIDE, Verb.SWIM to Sports.SWIM, Verb.LIFT to Sports.STRENGTH, Verb.TRAIN to null)
    private val SLEEP_VERBS = setOf(Verb.SLEEP, Verb.GO_TO_BED, Verb.FALL_ASLEEP)

    /** What a workout has as well as a day. */
    private val FIGURES = mapOf(
        "active_kcal" to Figure.ENERGY, "total_kcal" to Figure.ENERGY, "distance" to Figure.DISTANCE, "heart_rate" to Figure.HEART, "hr_max" to Figure.PEAK, "climb" to Figure.CLIMB,
        "effort" to Figure.LOAD,
    )

    /** What is another number while one sleeps. */
    private val OF_THE_NIGHT = mapOf("heart_rate" to "sleep_hr", "hr_min" to "night_low", "body_temp" to "skin_temp")
    private val BODY = setOf("body_fat", "visceral", "muscle", "lean_mass", "bmi", "body_water", "bone_mass")
    private val FOOD = setOf("food", "protein", "carbs")
    private val LIQUID = setOf(Measure.LITERS, Measure.GLASSES, Measure.MILLILITERS, Measure.OUNCES)
    private val LENGTHS = setOf(Measure.KM, Measure.METERS, Measure.MILES)

    /** What a workout can be measured in. */
    val OF_A_WORKOUT: Set<Measure> = LENGTHS + setOf(Measure.HOURS, Measure.MINUTES, Measure.KCAL, Measure.BPM, Measure.KMH, Measure.MPH, Measure.PACE, Measure.MILE_PACE)

    val Chunk.key: String? get() = the<Sense.Thing>()?.key
    private val Chunk.verb: Verb? get() = the<Sense.Act>()?.verb
    val Chunk.workout: Boolean get() = the<Sense.Sport>() != null || verb in WORKOUT_VERBS
    private val Chunk.units: Set<Measure> get() = setOfNotNull(unit, the<Sense.Value>()?.unit)

    /** Whether it speaks of something by itself. */
    val Chunk.names: Boolean get() = !filler && (key != null || workout || the<Sense.Tag>() != null || verb.let { it != null && it != Verb.MEASURE && it != Verb.USE })

    /** Whether it speaks of the night by itself: "minha noite". The last one of a kind doesn't: "a última noite com menos de 5 horas". */
    val Chunk.night: Boolean get() = the<Sense.Time>()?.period?.let { it.night && !it.lastOne } == true

    /** All that [part] speaks of, in its order. Words that say one thing together are one. */
    fun of(part: List<Chunk>): List<Topic> = Search(part).run()

    /** Whether [topic] can also be asked of the workouts. */
    fun ofWorkouts(topic: Topic): Boolean = topic.number in FIGURES

    /** The one sport that [chunk] speaks of. */
    fun sport(chunk: Chunk): String? = if (chunk.filler) null else chunk.the<Sense.Sport>()?.name ?: WORKOUT_VERBS[chunk.verb] ?: Sports.WALK.takeIf { chunk.verb == Verb.WALK }

    /** What a number is, where only its unit was said, or not even that: "quantos dias passei de 10 mil passos", "13 por 8 é normal?". */
    fun guess(part: List<Chunk>): About? {
        val units = part.flatMapTo(HashSet()) { it.units }
        val values = part.filter { !it.time }.flatMap { it.values }
        val key = when {
            // "Meu recorde nos 10 km".
            part.has(Cue.RECORD, Cue.BETTER, Cue.FASTEST) && values.any { it.unit in LENGTHS } -> return About.Workouts(Sports.RUN, Figure.PACE)
            // "Fiz 5 km em menos de 30 minutos?"
            values.any { it.unit in LENGTHS } && values.any { it.unit?.into(Measure.MINUTES) != null } -> return About.Workouts(Sports.RUN, Figure.PACE)
            Measure.STEPS in units -> "steps"
            Measure.FLOORS in units -> "floors"
            Measure.KCAL in units -> "active_kcal"
            Measure.BPM in units -> "heart_rate"
            Measure.KG in units -> "weight"
            units.any(LIQUID::contains) -> "water"
            units.any(LENGTHS::contains) -> "distance"
            values.any { it.lower != null } -> "pressure"
            // Nothing else that people have a round number of thousands for.
            values.any { it.unit == null && it.value >= 1_000 } -> "steps"
            Measure.NIGHTS in units || part.any { it.period?.night == true || Cue.AT_NIGHT in it } -> "sleep"
            else -> return null
        }
        return About.Number(key)
    }

    /** The words of one [part] on their way to what they speak of. */
    private class Search(private val part: List<Chunk>) {
        private val left = part.filterTo(ArrayList()) { !it.filler }
        private val found = ArrayList<Pair<About, MutableList<Chunk>>>()

        /** What says nothing that something else doesn't say better. */
        private val beside = ArrayList<Chunk>()

        fun run(): List<Topic> {
            val workouts = left.filter { it.workout }
            if (workouts.isNotEmpty()) {
                val sport = sport(workouts.mapNotNull { it.the<Sense.Sport>()?.name ?: WORKOUT_VERBS[it.verb] })
                val with = left.filter { it.key in FIGURES || it.the<Sense.Fig>() != null || it.verb == Verb.BURN }
                topic(About.Workouts(sport, figure(part, with)), workouts + with)
            }
            left.filter { it.the<Sense.Tag>() != null }.groupBy { it.the<Sense.Tag>()!!.key }.forEach { (key, chunks) ->
                // "Tomei café", "bebi vinho": the verb says nothing more.
                topic(About.Tag(key, chunks.first().the<Sense.Tag>()!!.there), chunks + left.filter { it.verb == Verb.DRINK || it.verb == Verb.USE })
            }
            for (chunk in left.toList()) if (chunk in left) verb(chunk)
            // "Quantas horas dormi de sono profundo" is about one of the two.
            val sleep = left.filter { it.key == "sleep" }
            val nightly = left.filter { it.key != "sleep" && it.asleep }
            if (sleep.isNotEmpty() && nightly.isNotEmpty() && !apart(sleep.first(), nightly.first())) aside(sleep)
            val asleep = part.any { Cue.AT_NIGHT in it || it.night }
            left.filter { it.key != null }.groupBy { it.key!! }.forEach { (key, chunks) -> number(OF_THE_NIGHT[key]?.takeIf { asleep } ?: key, chunks) }
            left.firstOrNull { it.the<Sense.Fig>() != null }?.let { topic(About.Workouts(Sports.RUN, it.the<Sense.Fig>()!!.figure), listOf(it)) }
            for (chunk in beside) found.minByOrNull { (_, chunks) -> chunks.minOf { kotlin.math.abs(it.from - chunk.from) } }?.second?.add(chunk)
            return found.map { (about, chunks) -> Topic(about, chunks) }.sortedBy { it.from }
        }

        /** "Corri na esteira" and "corri na trilha" say more than that one ran. */
        private fun sport(said: List<String>): String? = when {
            Sports.RUN in said && Sports.HIKE in said -> Sports.TRAIL_RUN
            else -> said.firstOrNull { it != Sports.RUN && it != Sports.RIDE } ?: said.firstOrNull()
        }

        private fun topic(about: About, chunks: List<Chunk>) {
            found += about to chunks.toMutableList()
            left -= chunks.toSet()
        }

        private fun number(key: String, chunks: List<Chunk>) = topic(About.Number(key), chunks)
        private fun things(vararg keys: String) = left.filter { it.key in keys }
        private fun aside(chunks: List<Chunk>) {
            beside += chunks
            left -= chunks.toSet()
        }

        /** Whether it is said or asked how many times it was. */
        private val List<Chunk>.often: Boolean get() = counts(Measure.TIMES) || any { chunk -> chunk.values.any { it.unit == Measure.TIMES } }
        private val Chunk.asleep: Boolean get() = key.let { it != null && AskNumbers[it].days != AskNumbers.Days.DAY }

        /** Whether a word holds the two apart: "e", "ou", "afeta". */
        private fun apart(one: Chunk, other: Chunk): Boolean =
            part.any { it.from > minOf(one.from, other.from) && it.from < maxOf(one.from, other.from) && it.any(Cue.AND, Cue.OR, Cue.AFFECTS, Cue.AFFECTED_BY, Cue.RELATION, Cue.MAKES) }

        private fun verb(chunk: Chunk) {
            when (chunk.verb) {
                Verb.SLEEP, Verb.GO_TO_BED, Verb.FALL_ASLEEP -> {
                    val all = left.filter { it.verb in SLEEP_VERBS }
                    when {
                        // "Quantas respirações por minuto dormindo", "quantas horas de sono dormi".
                        left.any { it.asleep && !apart(chunk, it) } -> aside(all)
                        Cue.AT_NIGHT in chunk && left.any { it != chunk && it.names } -> aside(listOf(chunk))
                        chunk.verb != Verb.SLEEP || byClock(part) -> number("bedtime", all)
                        else -> number("sleep", all)
                    }
                }
                // "Acordei muito essa noite?", but "acordei cansado" is about how rested one is.
                Verb.WAKE -> if (left.any { it.key == "energy" || it.key == "readiness" || it.verb == Verb.REST }) {
                    aside(listOf(chunk))
                } else {
                    number(if ((part.often || part.has(Cue.MUCH, Cue.LITTLE, Cue.MORE, Cue.LESS)) && !byClock(part)) "wakeups" else "wake", listOf(chunk))
                }
                Verb.DOZE_OFF -> number("until_asleep", listOf(chunk))
                Verb.STAY_AWAKE -> number("awake", listOf(chunk))
                Verb.WALK -> {
                    val distance = things("distance")
                    when {
                        things("steps").isNotEmpty() -> number("steps", things("steps") + chunk)
                        distance.isNotEmpty() || part.any { it.units.any(LENGTHS::contains) } -> number("distance", distance + chunk)
                        // "Caminhei 3 vezes", "caminho todos os dias?", but "ando 8 mil passos todo dia".
                        (part.often || part.any { it.values.any { value -> value.unit?.ofDays == true } } || part.has(Cue.EACH) && !part.has(Cue.HOW_MUCH)) &&
                            part.none { chunk -> chunk.values.any { it.unit != Measure.TIMES && it.unit?.ofDays != true } } -> topic(About.Workouts(Sports.WALK), listOf(chunk))
                        else -> number("steps", listOf(chunk))
                    }
                }
                Verb.WEIGH -> number("weight", things("weight") + chunk)
                Verb.LOSE, Verb.GAIN -> {
                    val body = left.filter { it.key in BODY }
                    number(body.firstNotNullOfOrNull { it.key } ?: "weight", body + things("weight") + chunk)
                }
                Verb.DRINK -> when {
                    things("water").isNotEmpty() || part.any { it.units.any(LIQUID::contains) } -> number("water", things("water") + chunk)
                    left.any { it.key in FOOD } || things("active_kcal", "total_kcal").isNotEmpty() -> eaten(chunk)
                    else -> topic(About.Tag("alcohol"), listOf(chunk))
                }
                Verb.EAT -> eaten(chunk)
                Verb.BURN -> things("total_kcal").ifEmpty { things("active_kcal") }.let { number(it.firstOrNull()?.key ?: "active_kcal", it + chunk) }
                // "Meu peso subiu" is about no stairs.
                Verb.CLIMB -> if (things("floors", "climb").isNotEmpty() || left.none { it != chunk && it.names }) things("climb").ifEmpty { things("floors") }.let { number(it.firstOrNull()?.key ?: "floors", it + chunk) }
                Verb.STAND -> number("standing", things("standing") + chunk)
                Verb.BREATHE -> number("breathing", things("breathing") + chunk)
                Verb.STRESS -> number("stress", things("stress") + chunk)
                Verb.MEDITATE -> number("mindfulness", things("mindfulness") + chunk)
                Verb.REST -> number("readiness", things("readiness") + chunk)
                Verb.MOVE -> number(if (part.has(Cue.AT_NIGHT) || left.verb(*SLEEP_VERBS.toTypedArray()) != null || part.any { it.night }) "moves" else "active", listOf(chunk))
                Verb.MEASURE, Verb.USE -> if (left.any { it != chunk && it.names }) aside(listOf(chunk))
                else -> {}
            }
        }

        /** The calories one eats go by the same words as those one burns. */
        private fun eaten(verb: Chunk) {
            val named = left.filter { it.key in FOOD }.ifEmpty { things("active_kcal", "total_kcal") }
            number(named.firstOrNull()?.key?.takeIf { it in FOOD } ?: "food", named + verb)
        }
    }

    /** Whether the hour is meant of something that also has a length. */
    fun byClock(part: List<Chunk>): Boolean = part.has(Cue.O_CLOCK, Cue.WHAT_TIME, Cue.HOUR_OF_DAY, Cue.LATER, Cue.EARLIER, Cue.LATE, Cue.EARLY) || part.any { it.the<Sense.Side>() != null } && part.any { it.the<Sense.Clock>() != null } ||
        part.any { chunk -> chunk.senses.any { it is Sense.Between && it.from is Sense.Clock } && chunk.senses.none { it is Sense.Between && it.from is Sense.Value } }

    /** What of a workout [chunk] names by itself: "batimento", "ritmo", "queimei". */
    fun figure(chunk: Chunk): Figure? = chunk.the<Sense.Fig>()?.figure ?: FIGURES[chunk.key] ?: if (chunk.verb == Verb.BURN) Figure.ENERGY else null

    /** What is asked of the workouts. */
    private fun figure(part: List<Chunk>, with: List<Chunk>): Figure? = with.firstNotNullOfOrNull { figure(it) } ?: when {
        part.has(Cue.HARD) -> Figure.LOAD
        // "Em quanto tempo corri 5 km", "minha melhor corrida de 5 km".
        part.any { chunk -> chunk.values.any { it.unit in LENGTHS } } && (part.counts(Measure.HOURS, Measure.MINUTES) || part.has(Cue.BETTER, Cue.WORSE, Cue.RECORD)) -> Figure.PACE
        part.counts(Measure.KM, Measure.METERS, Measure.MILES) -> Figure.DISTANCE
        part.counts(Measure.KCAL) -> Figure.ENERGY
        part.has(Cue.FASTEST, Cue.SLOWEST) -> Figure.PACE
        part.has(Cue.LONGEST, Cue.SHORTEST) || part.has(Cue.GREATEST, Cue.SMALLEST) && !part.has(Cue.IN_A_ROW) -> Figure.LENGTH
        part.counts(Measure.HOURS, Measure.MINUTES) -> Figure.TIME
        else -> null
    }

    /** The units that only say what the number of [about] is counted in. */
    fun fits(about: About, unit: Measure): Boolean = unit.ofDays || unit == Measure.TIMES || unit == Measure.SPORTS || when (about) {
        is About.Number -> AskNumbers[about.key].let { kind -> kind.unit?.let { unit.into(it) } != null || kind.clock && unit == Measure.HOURS } || unit == Measure.POINTS
        is About.Workouts -> when (about.figure) {
            Figure.TIME -> unit.into(Measure.MINUTES) != null
            Figure.PACE -> listOf(Measure.MINUTES, Measure.METERS, Measure.KMH, Measure.PACE).any { unit.into(it) != null }
            Figure.DISTANCE, Figure.CLIMB -> unit.into(Measure.METERS) != null
            Figure.LENGTH -> unit.into(Measure.MINUTES) != null || unit.into(Measure.METERS) != null
            Figure.ENERGY -> unit == Measure.KCAL
            Figure.HEART, Figure.PEAK -> unit == Measure.BPM
            Figure.LOAD -> unit == Measure.POINTS
            null -> false
        }
        else -> false
    }
}
