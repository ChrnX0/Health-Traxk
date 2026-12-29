package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Limit.Than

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
                    number(if ((part.counts(Measure.TIMES) || part.has(Cue.MUCH, Cue.LITTLE, Cue.MORE, Cue.LESS)) && !byClock(part)) "wakeups" else "wake", listOf(chunk))
                }
                Verb.DOZE_OFF -> number("until_asleep", listOf(chunk))
                Verb.STAY_AWAKE -> number("awake", listOf(chunk))
                Verb.WALK -> {
                    val distance = things("distance")
                    when {
                        things("steps").isNotEmpty() -> number("steps", things("steps") + chunk)
                        distance.isNotEmpty() || part.any { it.units.any(LENGTHS::contains) } -> number("distance", distance + chunk)
                        part.counts(Measure.TIMES) && part.none { it.the<Sense.Value>() != null } -> topic(About.Workouts(Sports.WALK), listOf(chunk))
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
    fun byClock(part: List<Chunk>): Boolean = part.has(Cue.WHAT_TIME, Cue.HOUR_OF_DAY, Cue.LATER, Cue.EARLIER, Cue.LATE, Cue.EARLY) || part.any { it.the<Sense.Side>() != null } && part.any { it.the<Sense.Clock>() != null } ||
        part.any { chunk -> chunk.senses.any { it is Sense.Between && it.from is Sense.Clock } && chunk.senses.none { it is Sense.Between && it.from is Sense.Value } }

    /** What is asked of the workouts. */
    private fun figure(part: List<Chunk>, with: List<Chunk>): Figure? = with.firstNotNullOfOrNull { it.the<Sense.Fig>()?.figure ?: FIGURES[it.key] ?: if (it.verb == Verb.BURN) Figure.ENERGY else null } ?: when {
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
            Figure.TIME, Figure.PACE -> unit.into(Measure.MINUTES) != null || about.figure == Figure.PACE && unit.into(Measure.METERS) != null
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

/** Finds the amount that a question holds the days against. */
internal class Limits(private val part: List<Chunk>, private val about: About) {
    private val key: String? get() = (about as? About.Number)?.key
    private val clock: Boolean get() = key?.let { AskNumbers[it].clock } == true

    /** The limit in numbers, if there is one. [taken] is a number that was already used for something else. */
    fun value(taken: Chunk? = null): Limit.Value? {
        part.firstOrNull { it.the<Sense.Between>() != null }?.let { chunk ->
            for (between in chunk.senses.filterIsInstance<Sense.Between>()) {
                val (from, to) = between
                val limit = if (from is Sense.Clock && to is Sense.Clock) {
                    if (clock) Limit.Value(Than.BETWEEN, hour(from), hour(to)) else null
                } else if (from is Sense.Value && to is Sense.Value) {
                    // "Entre 6 e 7 horas" says the unit once.
                    val unit = to.unit ?: from.unit
                    amount(from.copy(unit = from.unit ?: unit))?.let { low -> amount(to.copy(unit = unit))?.let { high -> low.copy(than = Than.BETWEEN, to = high.value) } }
                } else {
                    null
                }
                if (limit != null) return limit.also { chunk.used = true }
            }
        }
        // "Meia maratona" says what it is about, and how far it was.
        val at = part.indexOfFirst { chunk -> chunk != taken && (!chunk.used || chunk.the<Sense.Sport>() != null) && if (clock) chunk.the<Sense.Clock>() != null else chunk.values.any { it.unit?.ofDays != true } }
        if (at < 0) return null
        val chunk = part[at]
        val said = part.take(at + 1).lastOrNull { it.the<Sense.Side>() != null || it.the<Sense.Compare>() != null }
        val after = part.drop(at + 1).firstOrNull()
        val limit = if (clock) {
            val than = said?.the<Sense.Side>()?.let { if (it.after) Than.MORE else Than.LESS } ?: said?.the<Sense.Compare>()?.than ?: Than.AT_LEAST
            Limit.Value(than, hour(chunk.the<Sense.Clock>()!!))
        } else {
            // "10 mil passos" among days that are counted: those that had them, or more.
            chunk.values.sortedByDescending { it.unit != null }.firstNotNullOfOrNull(::amount)?.copy(than = said?.the<Sense.Compare>()?.than ?: Than.AT_LEAST)
        } ?: return null
        chunk.used = true
        said?.used = true
        val reaches = part.filter { it.any(Cue.REACHES) }.onEach { it.used = true }.isNotEmpty()
        val more = after?.takeIf { it.any(Cue.OR_MORE, Cue.OR_LESS) }?.also { it.used = true }
        return when {
            more == null -> if (said == null && !reaches && chunk.values.none { it.orMore } && key?.let { AskNumbers[it].exact } == true) limit.around() else limit
            Cue.OR_MORE in more -> limit.copy(than = Than.AT_LEAST)
            else -> limit.copy(than = Than.AT_MOST)
        }
    }

    /** As near as the number was said: 80 kilos are from 79.5 to 80.5, and 80.4 from 80.3 to 80.5. */
    private fun Limit.Value.around(): Limit.Value = (if (value % 1 == 0.0) 0.5 else 0.1).let { copy(than = Than.BETWEEN, value = value - it, to = value + it) }

    /** In minutes after midnight. Going to bed at 11 is done in the evening. */
    private fun hour(clock: Sense.Clock): Double = when {
        clock.sure || key != "bedtime" -> clock.minute
        clock.minute / 60 in 6..11 -> clock.minute + 12 * 60
        clock.minute / 60 == 12 -> clock.minute - 12 * 60
        else -> clock.minute
    }.toDouble()

    private fun amount(said: Sense.Value): Limit.Value? = when (about) {
        is About.Workouts -> workout(said)
        is About.Number -> when {
            said.lower != null -> Limit.Value(Than.AT_LEAST, said.value, lower = said.lower).takeIf { key == "pressure" }
            else -> AskNumbers.own(about.key, said.value, said.unit)?.let { Limit.Value(Than.AT_LEAST, it) }
        }
        else -> null
    }

    private fun workout(said: Sense.Value): Limit.Value? {
        val unit = said.unit ?: if (said.value <= 200) Measure.KM else Measure.METERS
        val (figure, own) = when {
            unit.into(Measure.METERS) != null -> Figure.DISTANCE to Measure.METERS
            unit.into(Measure.MINUTES) != null -> Figure.TIME to Measure.MINUTES
            unit == Measure.KCAL -> Figure.ENERGY to Measure.KCAL
            unit == Measure.BPM -> Figure.HEART to Measure.BPM
            else -> return null
        }
        return Limit.Value(Than.AT_LEAST, said.value * unit.into(own)!!, figure = figure)
    }

    /** What only the user's own days can turn into a number: "mal", "pouco", "a meta". */
    fun word(): Limit.Word? {
        part.take(Cue.GOAL)?.let {
            val below = part.firstOrNull { chunk -> chunk.the<Sense.Compare>()?.than in setOf(Than.LESS, Than.AT_MOST) }
            part.filter { chunk -> chunk.the<Sense.Compare>() != null || Cue.REACHES in chunk }.forEach { chunk -> chunk.used = true }
            return if (below != null) Limit.Word.NO_GOAL else Limit.Word.GOAL
        }
        val chunk = part.take(Cue.HIGH, Cue.LOW, Cue.BAD, Cue.LITTLE, Cue.GOOD, Cue.LATE, Cue.EARLY, Cue.MUCH, Cue.ENOUGH) ?: return null
        // "Muito pouco" is little.
        part.filter { Cue.MUCH in it }.forEach { it.used = true }
        val said = part.firstOrNull { it != chunk && it.any(Cue.HIGH, Cue.LOW, Cue.BAD, Cue.LITTLE, Cue.GOOD, Cue.LATE, Cue.EARLY) }?.takeIf { Cue.MUCH in chunk }?.also { it.used = true } ?: chunk
        return when {
            said.any(Cue.HIGH, Cue.LATE) -> Limit.Word.HIGH
            said.any(Cue.LOW, Cue.LITTLE, Cue.EARLY) -> Limit.Word.LOW
            Cue.BAD in said -> Limit.Word.BAD
            said.any(Cue.GOOD, Cue.ENOUGH) -> Limit.Word.GOOD
            else -> Limit.Word.HIGH
        }
    }

    companion object {
        /** The other side of [limit]. */
        fun not(limit: Limit): Limit? = when (limit) {
            is Limit.Value -> when (limit.than) {
                Than.MORE -> limit.copy(than = Than.AT_MOST)
                Than.AT_LEAST -> limit.copy(than = Than.LESS)
                Than.LESS -> limit.copy(than = Than.AT_LEAST)
                Than.AT_MOST -> limit.copy(than = Than.MORE)
                Than.BETWEEN -> null
            }
            Limit.Word.GOAL -> Limit.Word.NO_GOAL
            Limit.Word.NO_GOAL -> Limit.Word.GOAL
            Limit.Word.GOOD -> Limit.Word.BAD
            Limit.Word.BAD -> Limit.Word.GOOD
            else -> null
        }
    }
}
