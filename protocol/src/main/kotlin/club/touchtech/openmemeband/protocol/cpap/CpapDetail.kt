package club.touchtech.openmemeband.protocol.cpap

/** How a measure went over a night: half of the time it was at [median] or below, 95 % of the time at [most] or below, and it never passed [top]. */
public data class Spread(val median: Double?, val most: Double?, val top: Double?)

/** What of a night only the CPAP itself tells, and not the site of its maker. A null is what it didn't say. */
public data class CpapDetail(
    /** The pauses an hour by their kind. They are what the night's [CpapNight.apneas] is made of, to the tenth and never rounded up. */
    val obstructive: Double? = null,
    val central: Double? = null,
    /** Those whose kind it couldn't tell. */
    val unclassified: Double? = null,
    /** The efforts to breathe that ended in a short awakening, an hour. They aren't among the events that it counts. */
    val arousals: Double? = null,
    /** Minutes in which the breathing grew and shrank over and over. */
    val cheyneStokes: Double? = null,
    /** The air lost around the mask, litres a minute. */
    val leak: Spread? = null,
    /** The pressures, in cmH₂O: at the mask, and the ones it gave while the air went in and while it went out. */
    val mask: Spread? = null,
    val inspiratory: Spread? = null,
    val expiratory: Spread? = null,
    /** Breaths a minute. */
    val breaths: Spread? = null,
    /** Litres in one breath. */
    val volume: Spread? = null,
    /** The air breathed, litres a minute. */
    val ventilation: Spread? = null,
)

/** What the CPAP measured in the minute that begins at [time], Unix seconds by its clock. A null is what nobody knows. */
public data class CpapMinute(
    val time: Long,
    /** The pressure while the air goes in and while it goes out, cmH₂O. */
    val pressure: Double?,
    val expiratory: Double?,
    /** Litres a minute. */
    val leak: Double?,
    /** How many in that minute. */
    val breaths: Double?,
    /** The air breathed, litres. */
    val ventilation: Double?,
)

/** For how many minutes the leak was at the limit or over it, and the middle of the half hour that had most of them, when it had more than half. */
public data class LeakOver(val minutes: Int, val near: Long?)

private const val HALF_HOUR_S = 1_800L

/** The minutes with the leak at [limit] litres a minute or more. Null when nobody told the leak of any minute. */
public fun List<CpapMinute>.over(limit: Double): LeakOver? {
    if (none { it.leak != null }) return null
    val over = filter { (it.leak ?: -1.0) >= limit }.map { it.time }.sorted()
    var best = 0
    var from = 0
    var near: Long? = null
    for (to in over.indices) {
        while (over[to] - over[from] >= HALF_HOUR_S) from++
        if (to - from + 1 > best) {
            best = to - from + 1
            near = (over[from] + over[to]) / 2
        }
    }
    return LeakOver(over.size, near.takeIf { best * 2 > over.size })
}

/** How far above the middle of the night a pressure has to get for its moment to be worth telling, in cmH₂O. */
private const val PEAK_ABOVE = 1.0

/** The first minute with the highest pressure. Null when it barely left the middle of the night, or nobody told it. */
public fun List<CpapMinute>.highestPressure(): CpapMinute? {
    val top = filter { it.pressure != null }.maxByOrNull { it.pressure!! } ?: return null
    return top.takeIf { it.pressure!! - middle(mapNotNull { minute -> minute.pressure })!! >= PEAK_ABOVE }
}

/** The middle of each measure in each hour of the clock that is [ahead] seconds from UTC, oldest first. [CpapMinute.time] is when the hour begins. */
public fun List<CpapMinute>.byHour(ahead: Int): List<CpapMinute> = groupBy { Math.floorDiv(it.time + ahead, 3_600L) }.toSortedMap().map { (hour, minutes) ->
    CpapMinute(
        time = hour * 3_600L - ahead,
        pressure = middle(minutes.mapNotNull { it.pressure }),
        expiratory = middle(minutes.mapNotNull { it.expiratory }),
        leak = middle(minutes.mapNotNull { it.leak }),
        breaths = middle(minutes.mapNotNull { it.breaths }),
        ventilation = middle(minutes.mapNotNull { it.ventilation }),
    )
}

private fun middle(values: List<Double>): Double? = values.sorted().let { if (it.isEmpty()) null else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
