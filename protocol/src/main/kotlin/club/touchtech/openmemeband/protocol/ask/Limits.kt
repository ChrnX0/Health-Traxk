package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Limit.Than

/** Finds the amount that a question holds the days against, and of how many of them it speaks. */
internal class Limits(private val part: List<Chunk>, private val about: About) {
    private val key: String? = (about as? About.Number)?.key
    private val kind: AskNumbers.Kind? = key?.let { AskNumbers[it] }
    private val clock: Boolean = kind?.clock == true

    /** Whether it is asked by how much something changed, and which way: "perdi 3 quilos", "meu peso caiu 3 quilos". */
    private val moved: Boolean = about is About.Number && !clock && part.any { it.lost || it.gained }

    /** Where the amount was said, once [value] found it. */
    private var at: Chunk? = null

    /** So many of them, or by how much, and the words that say it. */
    class Count(val limit: Limit.Value, val chunks: List<Chunk>) {
        val free: Boolean get() = chunks.none { it.used }
        fun take(): Limit.Value? = if (!free) null else limit.also { chunks.forEach { chunk -> chunk.used = true } }
    }

    /** "swimming 2026" is a year, and nobody counts that many workouts. */
    private val YEARS = 1990.0..2099.0

    /** "3 vezes", "mais de 10 treinos". What is told by how often it was has that for its amount: "acordei 3 vezes". */
    private val often: Count? = if (kind?.unit == Measure.TIMES) null else part.firstNotNullOfOrNull { chunk ->
        when {
            chunk.values.any { it.unit == Measure.TIMES } -> count(chunk)
            (about is About.Workouts || about is About.Tag) && chunk.values.isNotEmpty() && chunk.values.all { it.unit == null && it.lower == null && it.value % 1 == 0.0 && it.value !in YEARS } ->
                behind(chunk)?.takeIf { it.the<Sense.Sport>() != null || it.the<Sense.Tag>() != null }?.let { count(chunk, it) }
            else -> null
        }
    }

    /** "3 dias", "5 noites", but neither "a day" nor "meia-noite". */
    private val onDays: Count? = part.firstOrNull { chunk -> chunk.the<Sense.Per>() == null && chunk.values.any { (it.unit == Measure.DAYS || it.unit == Measure.NIGHTS) && it.value % 1 == 0.0 } }?.let { count(it) }

    /** Whether somebody says how many of them there were: "treinei 3 vezes", "dormi mal 3 noites". */
    val counts: Boolean get() = often?.free == true || onDays?.free == true

    /** Whether the days are what is counted, and not the times. */
    val byDays: Boolean get() = often?.free != true && onDays?.free == true
    fun times(): Limit.Value? = often?.take()
    fun count(): Limit.Value? = often?.take() ?: onDays?.take()

    /** "4 semanas" in a row. */
    fun many(grain: Grain): Limit.Value? = part.firstOrNull { chunk -> chunk.period == null && chunk.values.any { it.unit?.grain == grain && it.value % 1 == 0.0 } }?.let { count(it) }?.take()

    private fun count(chunk: Chunk, noun: Chunk? = null): Count {
        val value = chunk.values.first { (it.unit == null) == (noun != null) }
        // "Passei 3 vezes de 10 mil passos": the verb belongs to the steps.
        val compare = chunk.takeIf { it.the<Sense.Compare>() != null } ?: part.lastOrNull { it.to <= chunk.from }?.takeIf { it.the<Sense.Compare>() != null && (noun != null || Cue.REACHES !in it) }
        val more = part.firstOrNull { it.from >= (noun ?: chunk).to }?.takeIf { it.any(Cue.OR_MORE, Cue.OR_LESS) }
        val than = if (more != null) (if (Cue.OR_MORE in more) Than.AT_LEAST else Than.AT_MOST) else compare?.the<Sense.Compare>()?.than ?: Than.AT_LEAST
        return Count(Limit.Value(than, value.value), listOfNotNull(chunk, compare, more).distinct())
    }

    /** What stands right behind [chunk], with no more than a judgement between: "3 boas corridas". */
    private fun behind(chunk: Chunk): Chunk? {
        var end = chunk.to
        for (next in part.filter { it.from >= chunk.to }) {
            if (next.from != end) return null
            if (!next.any(*Cue.JUDGING)) return next
            end = next.to
        }
        return null
    }

    /** The limit in numbers, if there is one. [taken] is a number that was already used for something else. */
    fun value(taken: Chunk? = null): Limit.Value? {
        part.firstOrNull { it.the<Sense.Between>() != null }?.let { chunk ->
            chunk.senses.filterIsInstance<Sense.Between>().firstNotNullOfOrNull(::between)?.let { limit ->
                chunk.used = true
                at = chunk
                return limit
            }
        }
        val counted = listOfNotNull(often, onDays).flatMap { it.chunks }
        val free = part.filter { it != taken && it !in counted }
        // "Meia maratona" says what it is about, and how far it was.
        val chunk = free.firstOrNull { chunk -> (!chunk.used || chunk.the<Sense.Sport>() != null) && if (clock) chunk.the<Sense.Clock>() != null else chunk.values.any { it.unit?.ofDays != true } } ?: return null
        val said = free.lastOrNull { it.from <= chunk.from && (it == chunk || !it.used) && (it.the<Sense.Side>() != null || it.the<Sense.Compare>() != null) }
        val than = said?.the<Sense.Side>()?.takeIf { clock }?.let { if (it.after) Than.MORE else Than.LESS } ?: said?.the<Sense.Compare>()?.than
        // "10 mil passos" among days that are counted: those that had them, or more.
        val limit = (if (clock) Limit.Value(than ?: Than.AT_LEAST, hour(chunk.the<Sense.Clock>()!!)) else chunk.values.filterNot { about is About.Workouts && it.unit == null && it.value in YEARS }.sortedByDescending { it.unit != null }.firstNotNullOfOrNull { amount(it, than) }) ?: return null
        at = chunk
        chunk.used = true
        said?.used = true
        val reaches = part.filter { Cue.REACHES in it }.onEach { it.used = true }.isNotEmpty()
        val more = free.firstOrNull { it.from >= chunk.to }?.takeIf { it.any(Cue.OR_MORE, Cue.OR_LESS) }?.also { it.used = true }
        val came = if (levelled(chunk, said)) part.filter { it.lost || it.gained }.onEach { it.used = true } else emptyList()
        return when {
            // What fell to 80 is no more than that.
            more == null && said == null && came.isNotEmpty() -> limit.copy(than = if (came.any { it.lost }) Than.AT_MOST else Than.AT_LEAST)
            more == null -> if (said == null && !reaches && (Cue.O_CLOCK in chunk || kind?.exact == true && chunk.values.none { it.orMore })) limit.around() else limit
            Cue.OR_MORE in more -> limit.copy(than = Than.AT_LEAST)
            else -> limit.copy(than = Than.AT_MOST)
        }
    }

    private fun between(sense: Sense.Between): Limit.Value? {
        val (from, to) = sense
        if (from is Sense.Clock && to is Sense.Clock) return if (clock) Limit.Value(Than.BETWEEN, hour(from), hour(to)) else null
        val (one, other) = sense.ends() ?: return null
        val low = amount(one, Than.BETWEEN) ?: return null
        val high = amount(other, Than.BETWEEN) ?: return null
        // The faster of two speeds is the shorter time.
        return if (low.value <= high.value) low.copy(to = high.value, lowerTo = high.lower) else high.copy(to = low.value, lowerTo = low.lower)
    }

    /** Both ends of it. "Entre 6 e 7 horas" says the unit once. */
    private fun Sense.Between.ends(): Pair<Sense.Value, Sense.Value>? {
        val one = from as? Sense.Value ?: return null
        val other = to as? Sense.Value ?: return null
        return one.copy(unit = one.unit ?: other.unit) to other.copy(unit = other.unit ?: one.unit)
    }

    /** As near as the number was said: 80 kilos are from 79.5 to 80.5, 80.4 from 80.3 to 80.5, and seven o'clock is a quarter of an hour before it or after it. */
    private fun Limit.Value.around(): Limit.Value {
        val by = if (clock) QUARTER else if (value % 1 == 0.0) 0.5 else 0.1
        fun at(value: Double) = if (clock) value.mod(Track.DAY_MINUTES) else value
        return copy(than = Than.BETWEEN, value = at(value - by), to = at(value + by))
    }

    private val Chunk.lost: Boolean get() = Cue.DOWN in this || the<Sense.Act>()?.verb == Verb.LOSE
    private val Chunk.gained: Boolean get() = Cue.UP in this || the<Sense.Act>()?.verb == Verb.GAIN

    /** By how much it changed, "perdi mais de 3 quilos", where somebody says so. What was lost is less than nothing. */
    val change: Count? = key?.takeIf { moved }?.let(::change)

    private fun change(key: String): Count? {
        fun by(said: Sense.Value): Double? = if (said.unit?.ofDays == true || said.lower != null) null else AskNumbers.change(key, said.value, said.unit)
        fun Limit.Value.told(vararg chunks: Chunk?) = Count(if (part.any { it.lost }) copy(than = than.turned(), value = -(to ?: value), to = to?.let { -value }) else this, listOfNotNull(*chunks))
        for (chunk in part) chunk.senses.filterIsInstance<Sense.Between>().firstNotNullOfOrNull { it.ends() }?.let { (one, other) ->
            val low = by(one)
            val high = by(other)
            if (low != null && high != null && low <= high) return Limit.Value(Than.BETWEEN, low, high).told(chunk)
        }
        val chunk = part.firstOrNull { it.period == null && it.values.any { value -> by(value) != null } } ?: return null
        val said = part.lastOrNull { it.to <= chunk.from && it.the<Sense.Compare>() != null }
        if (levelled(chunk, said)) return null
        val by = chunk.values.sortedByDescending { it.unit != null }.firstNotNullOf(::by)
        return Limit.Value(said?.the<Sense.Compare>()?.than ?: Than.AT_LEAST, by).told(chunk, said)
    }

    /** Whether it is said how much there was, and not by how much it changed: "caiu para 80", "subiu acima de 160", "passou de 160". */
    private fun levelled(chunk: Chunk, said: Chunk?): Boolean =
        moved && part.verb(Verb.LOSE, Verb.GAIN) == null && (Cue.LEVEL in chunk || said?.any(Cue.LEVEL, Cue.REACHES) == true)

    /** In how much time the way that [value] found was done: "5 km em menos de 30 minutos". */
    fun within(): Limit.Value? {
        val way = at?.takeIf { it.values.any { value -> value.unit?.into(Measure.METERS) != null } } ?: return null
        val chunk = part.firstOrNull { it.from >= way.to && !it.used && it.values.any { value -> value.unit?.into(Measure.MINUTES) != null } } ?: return null
        val said = part.lastOrNull { it.from >= way.to && it.to <= chunk.from && it.the<Sense.Compare>() != null }
        val time = chunk.values.first { it.unit?.into(Measure.MINUTES) != null }
        val metres = way.values.firstNotNullOf { value -> value.unit?.into(Measure.METERS)?.let { it * value.value } }
        // "28:30" for 5 km are no hours.
        val minutes = (time.value * time.unit!!.into(Measure.MINUTES)!!).let { if (':' in chunk.said && it / metres > SLOWEST) it / 60 else it }
        listOfNotNull(chunk, said).forEach { it.used = true }
        return Limit.Value(said?.the<Sense.Compare>()?.than ?: Than.AT_MOST, minutes, figure = Figure.TIME)
    }

    /** In minutes after midnight. Going to bed at 11 is done in the evening. */
    private fun hour(clock: Sense.Clock): Double = when {
        clock.sure || key != "bedtime" -> clock.minute
        clock.minute / 60 in 6..11 -> clock.minute + 12 * 60
        clock.minute / 60 == 12 -> clock.minute - 12 * 60
        else -> clock.minute
    }.toDouble()

    private fun amount(said: Sense.Value, than: Than?): Limit.Value? = when (about) {
        is About.Workouts -> workout(said, than, about.figure)
        is About.Number -> when {
            said.lower != null -> Limit.Value(than ?: Than.AT_LEAST, said.value, lower = said.lower).takeIf { key == "pressure" }
            else -> AskNumbers.own(about.key, said.value, said.unit)?.let { Limit.Value(than ?: Than.AT_LEAST, it) }
        }
        else -> null
    }

    private fun workout(said: Sense.Value, than: Than?, figure: Figure?): Limit.Value? {
        val paced = part.any { it.the<Sense.Fig>()?.figure == Figure.PACE }
        val unit = said.unit ?: when {
            paced && than != null -> if (part.counts(Measure.KMH)) Measure.KMH else Measure.PACE
            figure == Figure.HEART || figure == Figure.PEAK -> Measure.BPM
            figure == Figure.ENERGY -> Measure.KCAL
            figure == Figure.TIME -> Measure.MINUTES
            figure == Figure.LOAD -> Measure.POINTS
            figure == Figure.CLIMB -> Measure.METERS
            said.value <= 200 -> Measure.KM
            else -> Measure.METERS
        }
        fun limit(figure: Figure, own: Measure): Limit.Value = Limit.Value(than ?: Than.AT_LEAST, said.value * unit.into(own)!!, figure = figure)
        val average = part.firstOrNull { Cue.AVERAGE in it }
        return when {
            // The faster, the less time for each kilometre.
            unit.into(Measure.KMH) != null -> Limit.Value((than ?: Than.AT_LEAST).turned(), 3_600 / (said.value * unit.into(Measure.KMH)!!), figure = Figure.PACE).also { average?.used = true }
            // "Pace abaixo de 5:30", where the clock could also be hours.
            unit.into(Measure.PACE) != null -> Limit.Value(than ?: Than.AT_MOST, said.value * unit.into(Measure.PACE)!! * 60, figure = Figure.PACE).also { average?.used = true }
            paced && than != null && unit.into(Measure.MINUTES) != null -> Limit.Value(than, said.value * 60, figure = Figure.PACE).also { average?.used = true }
            unit == Measure.METERS && figure == Figure.CLIMB -> limit(Figure.CLIMB, Measure.METERS)
            unit.into(Measure.METERS) != null -> limit(Figure.DISTANCE, Measure.METERS)
            unit.into(Measure.MINUTES) != null -> limit(Figure.TIME, Measure.MINUTES)
            unit == Measure.KCAL -> limit(Figure.ENERGY, Measure.KCAL)
            unit == Measure.POINTS && figure == Figure.LOAD -> limit(Figure.LOAD, Measure.POINTS)
            // "O batimento passou de 180" speaks of its highest, "o batimento médio" says so.
            unit == Measure.BPM -> if (figure == Figure.PEAK || average == null && than in setOf(null, Than.MORE, Than.AT_LEAST)) limit(Figure.PEAK, Measure.BPM) else limit(Figure.HEART, Measure.BPM).also { average?.used = true }
            else -> null
        }
    }

    private fun Than.turned(): Than = when (this) {
        Than.MORE -> Than.LESS
        Than.AT_LEAST -> Than.AT_MOST
        Than.LESS -> Than.MORE
        Than.AT_MOST -> Than.AT_LEAST
        Than.BETWEEN -> Than.BETWEEN
    }

    /** Whether the amount is one that a single workout has, "corridas de 10 km", and not all of them together: "corri 50 km este mês". */
    val ofEach: Boolean get() = at?.let { at -> part.any { it.from <= at.from && it.the<Sense.Sport>() != null } || behind(at)?.the<Sense.Sport>() != null } == true

    /** Whether the words right before the amount name nothing but what [limit] is of: "treinos com o batimento acima de 150". */
    fun owns(limit: Limit?): Boolean {
        val own = (limit as? Limit.Value)?.figure ?: return false
        val noun = part.lastOrNull { chunk -> at?.let { chunk.to <= it.from } == true && chunk.the<Sense.Compare>() == null && chunk.the<Sense.Side>() == null && Cue.AVERAGE !in chunk } ?: return false
        return Topics.figure(noun).let { it == own || it == Figure.HEART && own == Figure.PEAK }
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
        /** So many minutes before the hour or after it somebody still says that it was "às 7". */
        private const val QUARTER = 15.0

        /** Minutes for each metre that nobody needs: 20 for each kilometre. */
        private const val SLOWEST = 0.02

        /** The day's average pulse says nothing of whether it ever was "acima de 160". */
        fun peak(key: String, limit: Limit?): String = when ((limit as? Limit.Value)?.than.takeIf { key == "heart_rate" }) {
            Than.MORE, Than.AT_LEAST -> "hr_max"
            Than.LESS, Than.AT_MOST -> "hr_min"
            Than.BETWEEN, null -> key
        }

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
