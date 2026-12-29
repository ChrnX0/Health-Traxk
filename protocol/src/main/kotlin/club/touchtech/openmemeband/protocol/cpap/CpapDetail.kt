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
