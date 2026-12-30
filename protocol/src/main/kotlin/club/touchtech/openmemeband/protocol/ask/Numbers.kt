package club.touchtech.openmemeband.protocol.ask

/** How a language writes its numbers in words. */
internal class NumberWords(
    /** From none to 19, and what else is said by one word below a hundred, with each word's value. */
    val small: Map<String, Int>,
    val tens: Map<String, Int>,
    val hundreds: Map<String, Int> = emptyMap(),
    /** What makes hundreds of the number before it: "two hundred". */
    val hundred: Set<String> = emptySet(),
    val thousand: Set<String>,
    /** Words that are one only where something is counted: "uma hora", "an hour". */
    val one: Set<String>,
    val and: Set<String>,
    /** "Sete e meia", "seven and a half": what comes after "and". */
    val half: List<List<String>>,
    /** "Meia hora", "half an hour": what comes before the unit. */
    val halfOf: List<List<String>>,
    val units: Map<String, Measure>,
    /** Units that take more than one word: "km por hora". */
    val rows: List<Pair<List<String>, Measure>>,
    /** What makes of "5:30" the time that each kilometre took: "por km". */
    val paces: List<Pair<List<String>, Measure>>,
    /** What stands between the two numbers of a pressure. */
    val over: Set<String>,
    val percent: List<List<String>>,
    val midnight: List<List<String>>,
    val noon: List<List<String>>,
    val morning: List<List<String>>,
    /** What makes of one o'clock thirteen, and leaves noon where it is. */
    val afternoon: List<List<String>>,
    /** What makes of eleven twenty-three, and of twelve midnight. */
    val evening: List<List<String>>,
    /** What may come after the number of an hour: "h", "horas". */
    val oClock: List<List<String>>,
)

/** Reads the numbers of a question: amounts with their units, pressures and times of the day. */
internal class Numbers(private val say: NumberWords) {
    /** Every word that a number can be made of. */
    val words: Set<String> get() = say.small.keys + say.tens.keys + say.hundreds.keys + say.hundred + say.thousand + say.one + say.units.keys + say.over + (say.half + say.halfOf + say.midnight + say.noon + say.morning + say.afternoon + say.evening + (say.rows + say.paces).map { it.first }).flatten()

    private fun List<Token>.word(at: Int): String? = getOrNull(at)?.word
    private fun List<Token>.number(at: Int): Double? = (getOrNull(at)?.parts as? Token.Parts.Number)?.value

    /** Where one of the [ways] that begins at [at] ends, the longest first. */
    private fun List<Token>.after(at: Int, ways: List<List<String>>): Int? =
        ways.filter { way -> way.indices.all { word(at + it) == way[it] } }.maxOfOrNull { it.size }?.let { at + it }

    /** The unit that one of the [rows] beginning at [at] says, and where it ends. */
    private fun List<Token>.unit(at: Int, rows: List<Pair<List<String>, Measure>>): Pair<Int, Measure>? =
        rows.filter { (row, _) -> row.indices.all { word(at + it) == row[it] } }.maxByOrNull { it.first.size }?.let { (row, unit) -> at + row.size to unit }

    /** The number that begins at [at] and where it ends: 10, 10 mil, dez mil, vinte e cinco. */
    fun plain(words: List<Token>, at: Int, counted: Boolean = false): Pair<Int, Double>? {
        words.number(at)?.let { number -> return if (words.word(at + 1) in say.thousand) at + 2 to number * 1_000 else at + 1 to number }
        if (words.word(at) in say.thousand) return at + 1 to 1_000.0
        val (end, below) = belowThousand(words, at) ?: return if (counted && words.word(at) in say.one) at + 1 to 1.0 else null
        if (words.word(end) !in say.thousand) return end to below.toDouble()
        val rest = belowThousand(words, if (words.word(end + 1) in say.and) end + 2 else end + 1)
        return if (rest == null) end + 1 to below * 1_000.0 else rest.first to below * 1_000.0 + rest.second
    }

    private fun belowThousand(words: List<Token>, at: Int): Pair<Int, Int>? {
        var place = at
        var sum = 0
        var last = 0
        val count = if (words.word(at) in say.one) 1 else say.small[words.word(at)]
        if (count in 1..9 && words.word(at + 1) in say.hundred) {
            sum = count!! * 100
            place = at + 2
            last = 2
        }
        // Each part is of a smaller kind than the one before: cento e vinte e cinco, but not dois e três.
        for ((level, kind) in listOf(say.hundreds, say.tens, say.small).withIndex()) {
            val start = if (last > 0 && words.word(place) in say.and) place + 1 else place
            // "Vinte e um", where "um" alone would be no number yet.
            val value = kind[words.word(start)] ?: (if (level == 2 && start > place && words.word(start) in say.one) 1 else null) ?: continue
            if (level == 2 && last == 1 && value >= 10) continue
            sum += value
            place = start + 1
            last = if (level == 0) 2 else 1
        }
        return if (place == at) null else place to sum
    }

    /** All that the words from [at] on can be as an amount. */
    fun values(words: List<Token>, at: Int): List<Pair<Int, Sense.Value>> = buildList {
        when (val parts = words[at].parts) {
            is Token.Parts.Hours -> {
                val length = Sense.Value(parts.hours + parts.minutes / 60.0, Measure.HOURS)
                add(at + 1 to length)
                words.after(at + 1, say.oClock)?.let { add(it to length) }
                words.unit(at + 1, say.paces)?.let { (end, unit) -> add(end to length.copy(unit = unit)) }
                return@buildList
            }
            is Token.Parts.Slashed -> {
                if (parts.third == null) pressure(parts.first.toDouble(), parts.second.toDouble())?.let { add(at + 1 to it) }
                return@buildList
            }
            is Token.Parts.Date -> return@buildList
            else -> {}
        }
        // Meia hora, half an hour.
        words.after(at, say.halfOf)?.let { end -> unit(words, end)?.let { (stop, unit) -> add(stop to Sense.Value(0.5, unit)) } }
        val (end, number) = plain(words, at, counted = true) ?: return@buildList
        val one = words.word(at) in say.one
        if (!one) {
            add(end to Sense.Value(number))
            // "5k" are five thousand of whatever one counts, and to whoever runs five kilometres.
            words.number(at)?.takeIf { words.word(at + 1) == "k" }?.let { add(at + 2 to Sense.Value(it, Measure.KM)) }
            // "10k+ steps", "8+ hours".
            if (words.word(end) == MORE) {
                add(end + 1 to Sense.Value(number, orMore = true))
                unit(words, end + 1)?.let { (stop, unit) -> add(stop to Sense.Value(number, unit, orMore = true)) }
            }
            if (words.word(end) in say.over) plain(words, end + 1)?.let { (stop, lower) -> pressure(number, lower)?.let { add(stop to it) } }
            words.after(end, say.percent)?.let { add(it to Sense.Value(number, Measure.PERCENT)) }
        }
        // Sete e meia, com ou sem a unidade depois.
        val halved = words.after(end, say.half)
        if (halved != null && !one) {
            add(halved to Sense.Value(number + 0.5))
            unit(words, halved)?.let { (stop, unit) -> add(stop to Sense.Value(number + 0.5, unit)) }
        }
        val (stop, unit) = unit(words, end) ?: return@buildList
        add(stop to Sense.Value(number, unit))
        if (!one && words.word(stop) == MORE) add(stop + 1 to Sense.Value(number, unit, orMore = true))
        words.after(stop, say.half)?.let { add(it to Sense.Value(number + 0.5, unit)) }
        if (unit == Measure.HOURS) {
            // Sete horas e trinta, 7 h 30 min.
            val joined = words.word(stop) in say.and
            val more = plain(words, if (joined) stop + 1 else stop)
            if (more != null && more.second in 1.0..59.0) {
                val minutes = unit(words, more.first)
                if (minutes?.second == Measure.MINUTES) add(minutes.first to Sense.Value(number + more.second / 60, unit)) else if (joined && minutes == null) add(more.first to Sense.Value(number + more.second / 60, unit))
            }
        }
    }

    private fun unit(words: List<Token>, at: Int): Pair<Int, Measure>? = words.unit(at, say.rows) ?: say.units[words.word(at)]?.let { at + 1 to it }

    /** 14 por 9 is how people here say 140 by 90. */
    private fun pressure(upper: Double, lower: Double): Sense.Value? = when {
        upper in 7.0..26.0 && lower in 3.0..17.0 && lower < upper -> Sense.Value(upper * 10, lower = lower * 10)
        upper in 70.0..260.0 && lower in 30.0..170.0 && lower < upper -> Sense.Value(upper, lower = lower)
        else -> null
    }

    /** All that the words from [at] on can be as a time of the day. */
    fun clocks(words: List<Token>, at: Int): List<Pair<Int, Sense.Clock>> = buildList {
        for ((named, minute) in listOf(say.midnight to 0, say.noon to 12 * 60)) words.after(at, named)?.let { end ->
            add(end to Sense.Clock(minute, true))
            words.after(end, say.half)?.let { add(it to Sense.Clock(minute + 30, true)) }
        }
        val parts = words[at].parts
        if (parts is Token.Parts.Hours) {
            if (parts.hours <= 24 && parts.minutes < 60) for (stop in listOfNotNull(at + 1, words.after(at + 1, say.oClock))) addAll(ofDay(words, stop, parts.hours, parts.minutes))
            return@buildList
        }
        // "Uma da manhã" is a time, "uma" alone hardly ever.
        val one = words.word(at) in say.one
        val (end, number) = plain(words, at, counted = true) ?: return@buildList
        if (number !in 0.0..24.0 || number % 1 != 0.0) return@buildList
        val hour = number.toInt()
        addAll(ofDay(words, end, hour, 0))
        words.after(end, say.oClock)?.let { addAll(ofDay(words, it, hour, 0)) }
        val said = words.after(end, say.oClock) ?: end
        words.after(said, say.half)?.let { addAll(ofDay(words, it, hour, 30)) }
        if (words.word(said) in say.and) plain(words, said + 1)?.let { (stop, minutes) -> if (minutes in 1.0..59.0 && minutes % 1 == 0.0) addAll(ofDay(words, stop, hour, minutes.toInt())) }
        if (one) removeAll { (_, clock) -> !clock.sure }
    }

    /** With what may still follow: "da manhã", "pm". */
    private fun ofDay(words: List<Token>, at: Int, hour: Int, minute: Int): List<Pair<Int, Sense.Clock>> = buildList {
        add(at to Sense.Clock((hour % 24) * 60 + minute, hour > 12 || hour == 0))
        if (hour > 12) return@buildList
        words.after(at, say.morning)?.let { add(it to Sense.Clock((hour % 12) * 60 + minute, true)) }
        words.after(at, say.afternoon)?.let { add(it to Sense.Clock((hour % 12 + 12) * 60 + minute, true)) }
        // Twelve and the first hours "da noite" are after midnight: nobody has a night at noon.
        words.after(at, say.evening)?.let { add(it to Sense.Clock((if (hour == 12 || hour in 1..3) hour % 12 else hour % 12 + 12) * 60 + minute, true)) }
    }

    private companion object {
        const val MORE = "+"
    }
}
